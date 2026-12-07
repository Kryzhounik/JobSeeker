from contextlib import closing
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest.mock import patch

DRIVER_ROOT = Path(__file__).resolve().parents[1]
if str(DRIVER_ROOT) not in sys.path:
    sys.path.insert(0, str(DRIVER_ROOT))

from analyzer.job_interest import calculate
from db.job_mapper import save_job_json
from db.migrate import migrate_database
from db.semantic_duplicates import save_decision
from orchestrator import processing


class DuplicateScoringTest(unittest.TestCase):
    def test_duplicate_remote_scope_is_normalized_for_interest_and_database(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            database = root / "jobs.sqlite"
            profile = root / "Profile"
            config = profile / "Driver" / "analyzer" / "interest.ini"
            config.parent.mkdir(parents=True)
            config.write_text(
                "[locations]\nPoland = 1000\nGermany = 500\n"
                "[relocation]\nbase = 0\n"
                "[tech]\ndefault = 0\nmax = 99\n"
                "[tech.keywords]\nJava = 20\n",
                encoding="utf-8",
            )
            migrate_database(database)
            with closing(sqlite3.connect(database)) as connection:
                connection.execute("PRAGMA foreign_keys = ON")
                connection.execute("INSERT INTO collection_runs(run_id, config_json) VALUES ('run', '{}')")
                self._insert_publication(connection, 1, "original", "Poland", "remote", "original salary")
                self._insert_publication(connection, 2, "country", "Germany", "hybrid", "country salary")
                self._insert_publication(connection, 3, "empty", "", "remote", "empty salary")
                self._insert_publication(connection, 4, "unknown", "Germany", "unknown", "unknown salary")
                save_job_json(connection, self._original_analysis(), source="linkedin", source_job_id="original")
                for ident in (2, 3, 4):
                    save_decision(connection, "run", ident, 1)
                connection.commit()

            captured = []

            def capture_and_score(job_json, *args, **kwargs):
                captured.append((job_json["remote_type"], job_json["remote_scope"]))
                return calculate.score_job_json(job_json, *args, **kwargs)

            with patch.object(processing, "PROFILE_ROOT", profile), patch.object(
                calculate, "PROFILE_ROOT", profile
            ), patch.object(processing, "DATA_ROOT", root / "Data"), patch(
                "db.save.score_job_json", side_effect=capture_and_score
            ):
                processing.save_scored(
                    [{"source": "linkedin", "job_id": job_id}
                     for job_id in ("country", "empty", "unknown")],
                    database, inherit_fit=True,
                )

            with closing(sqlite3.connect(database)) as connection:
                stored = connection.execute(
                    "SELECT j.remote_type, j.remote_scope "
                    "FROM jobs j JOIN source_jobs source ON source.id=j.source_job_ref "
                    "WHERE source.source_job_id IN ('country','empty','unknown') ORDER BY source.id"
                ).fetchall()
            expected = [("hybrid", ""), ("remote", "unknown"), ("remote", "Germany")]
            self.assertEqual(expected, captured)
            self.assertEqual(expected, stored)

    def test_duplicate_inherits_fit_and_scores_its_own_publication(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            database = root / "jobs.sqlite"
            profile = root / "Profile"
            config = profile / "Driver" / "analyzer" / "interest.ini"
            config.parent.mkdir(parents=True)
            config.write_text(
                "[locations]\nPoland = 1000\nGermany = 500\n"
                "[relocation]\nbase = 0\n"
                "[tech]\ndefault = 0\nmax = 99\n"
                "[tech.keywords]\nJava = 20\n",
                encoding="utf-8",
            )
            migrate_database(database)
            with closing(sqlite3.connect(database)) as connection:
                connection.execute("PRAGMA foreign_keys = ON")
                connection.execute("INSERT INTO collection_runs(run_id, config_json) VALUES ('run', '{}')")
                self._insert_publication(connection, 1, "original", "Poland", "remote", "original salary")
                self._insert_publication(connection, 2, "remote", "Germany", "remote", "remote salary")
                self._insert_publication(connection, 3, "office", "Munich", "office", "office salary")
                save_job_json(connection, self._original_analysis(),
                              source="linkedin", source_job_id="original")
                save_decision(connection, "run", 2, 1)
                save_decision(connection, "run", 3, 1)
                connection.execute("UPDATE source_jobs SET dedup_checked=0 WHERE id=2")
                connection.commit()

            with patch.object(processing, "PROFILE_ROOT", profile), patch.object(
                calculate, "PROFILE_ROOT", profile
            ), patch.object(processing, "DATA_ROOT", root / "Data"):
                statuses = processing.load_statuses(
                    [{"source": "linkedin", "job_id": job_id} for job_id in ("original", "remote", "office")],
                    database,
                )
                self.assertEqual({"original": False, "remote": True, "office": True},
                                 {row["job_id"]: row["duplicate"] for row in statuses})
                self.assertEqual(2, processing.save_scored(
                    [{"source": "linkedin", "job_id": "remote"},
                     {"source": "linkedin", "job_id": "office"}], database, inherit_fit=True
                ))

            with closing(sqlite3.connect(database)) as connection:
                rows = {
                    job_id: connection.execute(
                        "SELECT j.location, j.remote_type, j.remote_scope, j.salary, "
                        "j.candidate_fit_percent, j.job_interest, j.candidate_fit_reason_code, "
                        "j.candidate_fit_reason, "
                        "j.summary, j.notes, text.title, text.source_url, coalesce(company.name, '') "
                        "FROM jobs j JOIN source_jobs source ON source.id=j.source_job_ref "
                        "JOIN source_job_texts text ON text.source_job_ref=source.id "
                        "LEFT JOIN companies company ON company.id=text.company_id "
                        "WHERE source.source_job_id=?", (job_id,),
                    ).fetchone()
                    for job_id in ("original", "remote", "office")
                }
                self.assertEqual(("Germany", "remote", "Germany", "remote salary", 80, 520,
                                  "undefined", "", "", "",
                                  "remote title", "https://jobs.test/remote", "remote company"), rows["remote"])
                self.assertEqual(("Munich", "office", "", "office salary", 80, 20,
                                  "undefined", "", "", "",
                                  "office title", "https://jobs.test/office", "office company"), rows["office"])
                self.assertEqual(("Poland", "remote", "Poland", "original salary", 80, 1020),
                                 rows["original"][:6])
                self.assertEqual([1, 1], [row[0] for row in connection.execute(
                    "SELECT source.semantic_duplicate_of FROM source_jobs source "
                    "WHERE source_job_id IN ('remote', 'office') ORDER BY source_job_id"
                ).fetchall()])
                self.assertEqual([(0,), (1,)], connection.execute(
                    "SELECT dedup_checked FROM source_jobs WHERE id IN (2, 3) ORDER BY id"
                ).fetchall())
                for job_id in ("remote", "office"):
                    database_id = connection.execute(
                        "SELECT id FROM jobs WHERE source_job_ref=(SELECT id FROM source_jobs WHERE source_job_id=?)",
                        (job_id,),
                    ).fetchone()[0]
                    self.assertEqual((0, 0), connection.execute(
                        "SELECT (SELECT count(*) FROM job_languages WHERE job_id=?), "
                        "(SELECT count(*) FROM job_technologies WHERE job_id=?)",
                        (database_id, database_id),
                    ).fetchone())
                scores = dict(connection.execute(
                    "SELECT title, score FROM job_list WHERE title IN ('original title','remote title','office title')"
                ).fetchall())
                self.assertEqual({"original title": "653", "remote title": "333", "office title": "13"}, scores)
            self.assertFalse((root / "Data").exists())

    @staticmethod
    def _insert_publication(connection, ident, job_id, location, workplace, salary):
        company_id = connection.execute(
            "INSERT INTO companies(name) VALUES (?) RETURNING id", (f"{job_id} company",)
        ).fetchone()[0]
        connection.execute(
            "INSERT INTO source_jobs(id, source, source_job_id, processing_status, collection_run_id) "
            "VALUES (?, 'linkedin', ?, 'CLEANED', 'run')", (ident, job_id),
        )
        connection.execute(
            "INSERT INTO source_job_texts(source_job_ref, readable_text, source_url, title, company_id, collected_location, "
            "collected_workplace, collected_salary) VALUES (?, 'description', ?, ?, ?, ?, ?, ?)",
            (ident, f"https://jobs.test/{job_id}", f"{job_id} title", company_id,
             location, workplace, salary),
        )

    @staticmethod
    def _original_analysis():
        return {
            "title": "original title", "source_url": "https://jobs.test/original", "status": "New",
            "company": "original company", "location": "Poland", "remote_type": "remote",
            "remote_scope": "Poland", "relocation": "NO", "job_interest": 1020,
            "candidate_fit_percent": 80, "candidate_fit_reason_code": "ok",
            "candidate_fit_reason": "fit details", "seniority": "senior", "role": "backend",
            "salary": "original salary", "summary": "analysis summary", "notes": "analysis notes",
            "languages": [{"name": "English", "level": "C1", "level_rank": 5, "raw_value": "C1"}],
            "technologies": [{"name": "Java", "requirement": "required", "level": "advanced",
                              "level_rank": 4, "raw_value": "Java"}],
        }


if __name__ == "__main__":
    unittest.main()
