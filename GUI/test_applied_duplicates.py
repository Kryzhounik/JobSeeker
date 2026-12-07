"""Applied status behavior for semantic duplicate groups."""

import json
import sqlite3
import tempfile
import unittest
from contextlib import closing
from pathlib import Path

from Driver.db.migrate import migrate_database
from GUI import client_data


class AppliedDuplicateTests(unittest.TestCase):
    def setUp(self):
        self.temporary_directory = tempfile.TemporaryDirectory()
        self.database = Path(self.temporary_directory.name) / "jobs.sqlite"
        migrate_database(self.database)
        with closing(sqlite3.connect(self.database)) as connection:
            connection.execute("PRAGMA foreign_keys = ON")
            connection.execute("INSERT INTO companies (id, name) VALUES (1, 'Fixture Company')")
            connection.commit()

    def tearDown(self):
        self.temporary_directory.cleanup()

    def add_job(self, job_id, duplicate_of=None, status="New"):
        with closing(sqlite3.connect(self.database)) as connection:
            connection.execute("PRAGMA foreign_keys = ON")
            connection.execute(
                "INSERT INTO source_jobs "
                "(id, source, source_job_id, processing_status, semantic_duplicate_of) "
                "VALUES (?, 'linkedin', ?, 'SAVED', ?)",
                (job_id, str(1000 + job_id), duplicate_of),
            )
            connection.execute(
                "INSERT INTO source_job_texts "
                "(source_job_ref, readable_text, source_url, title, company_id) "
                "VALUES (?, ?, ?, ?, 1)",
                (job_id, "Fixture vacancy description", "", f"Developer {job_id}"),
            )
            connection.execute(
                "INSERT INTO jobs "
                "(id, source_job_ref, status, candidate_fit_percent, job_interest, "
                "candidate_fit_reason_code, added_at) "
                "VALUES (?, ?, ?, 60, 400, 'ok', '2026-11-01')",
                (job_id, job_id, status),
            )
            connection.commit()

    def add_source_without_job(self, source_id, duplicate_of):
        with closing(sqlite3.connect(self.database)) as connection:
            connection.execute(
                "INSERT INTO source_jobs "
                "(id, source, source_job_id, processing_status, semantic_duplicate_of) "
                "VALUES (?, 'linkedin', ?, 'SAVED', ?)",
                (source_id, str(1000 + source_id), duplicate_of),
            )
            connection.commit()

    def set_status(self, job_ids, status="Applied"):
        return json.loads(client_data.set_job_status_by_ids(
            self.database, json.dumps(job_ids), status, "2026-12-07"
        ))

    def query(self, sql, parameters=()):
        with closing(sqlite3.connect(self.database)) as connection:
            return connection.execute(sql, parameters).fetchall()

    def assert_group_applied(self, job_ids):
        rows = self.query(
            "SELECT id, status FROM jobs WHERE id IN (" +
            ",".join("?" for _ in job_ids) + ") ORDER BY id", job_ids
        )
        self.assertEqual([(job_id, "Applied") for job_id in sorted(job_ids)], rows)

    def test_parent_selection_applies_group_and_records_selected_job(self):
        self.add_job(1)
        self.add_job(2, duplicate_of=1)
        self.add_job(3, duplicate_of=1)

        result = self.set_status([1])

        self.assertEqual({"updated_count": 3, "created_applications": 1}, result)
        self.assert_group_applied([1, 2, 3])
        self.assertEqual([(1, "2026-12-07", "Applied")], self.query(
            "SELECT job_id, applied_at, status FROM applications"
        ))

    def test_child_selection_records_selected_child(self):
        self.add_job(1)
        self.add_job(2, duplicate_of=1)
        self.add_job(3, duplicate_of=1)

        result = self.set_status([2])

        self.assertEqual({"updated_count": 3, "created_applications": 1}, result)
        self.assert_group_applied([1, 2, 3])
        self.assertEqual([(2,)], self.query("SELECT job_id FROM applications"))

    def test_repeating_another_child_creates_no_application(self):
        self.add_job(1)
        self.add_job(2, duplicate_of=1)
        self.add_job(3, duplicate_of=1)
        self.set_status([2])

        result = self.set_status([3])

        self.assertEqual({"updated_count": 3, "created_applications": 0}, result)
        self.assertEqual(1, self.query("SELECT count(*) FROM applications")[0][0])

    def test_unselected_and_filtered_duplicate_members_are_updated(self):
        self.add_job(1)
        self.add_job(2, duplicate_of=1)
        self.add_job(3, duplicate_of=1)

        result = self.set_status([2])

        self.assertEqual(3, result["updated_count"])
        self.assert_group_applied([1, 2, 3])

    def test_two_selected_members_of_group_create_one_application(self):
        self.add_job(1)
        self.add_job(2, duplicate_of=1)
        self.add_job(3, duplicate_of=1)

        result = self.set_status([2, 3])

        self.assertEqual({"updated_count": 3, "created_applications": 1}, result)
        self.assertEqual([(2,)], self.query("SELECT job_id FROM applications"))

    def test_group_and_independent_job_create_two_applications(self):
        self.add_job(1)
        self.add_job(2, duplicate_of=1)
        self.add_job(3)

        result = self.set_status([2, 3])

        self.assertEqual({"updated_count": 3, "created_applications": 2}, result)
        self.assertEqual([(2,), (3,)], self.query(
            "SELECT job_id FROM applications ORDER BY job_id"
        ))

    def test_single_job_without_duplicates_is_unchanged_behavior(self):
        self.add_job(1)

        result = self.set_status([1])

        self.assertEqual({"updated_count": 1, "created_applications": 1}, result)
        self.assertEqual([(1,)], self.query("SELECT job_id FROM applications"))

    def test_non_applied_status_updates_only_selected_job(self):
        self.add_job(1)
        self.add_job(2, duplicate_of=1)

        result = self.set_status([2], "Checked")

        self.assertEqual({"updated_count": 1, "created_applications": 0}, result)
        self.assertEqual([(1, "New"), (2, "Checked")], self.query(
            "SELECT id, status FROM jobs ORDER BY id"
        ))
        self.assertEqual([], self.query("SELECT * FROM applications"))

    def test_new_status_updates_only_selected_job(self):
        self.add_job(1, status="Checked")
        self.add_job(2, duplicate_of=1, status="Checked")

        result = self.set_status([2], "New")

        self.assertEqual({"updated_count": 1, "created_applications": 0}, result)
        self.assertEqual([(1, "Checked"), (2, "New")], self.query(
            "SELECT id, status FROM jobs ORDER BY id"
        ))
        self.assertEqual([], self.query("SELECT * FROM applications"))

    def test_existing_application_on_sibling_is_preserved(self):
        self.add_job(1)
        self.add_job(2, duplicate_of=1)
        self.add_job(3, duplicate_of=1)
        with closing(sqlite3.connect(self.database)) as connection:
            connection.execute(
                "INSERT INTO applications (job_id, status, applied_at) "
                "VALUES (3, 'Confirmed', '2026-10-05')"
            )
            connection.commit()

        result = self.set_status([1])

        self.assertEqual({"updated_count": 3, "created_applications": 0}, result)
        self.assertEqual([(3, "Confirmed", "2026-10-05")], self.query(
            "SELECT job_id, status, applied_at FROM applications"
        ))

    def test_parent_source_without_job_still_connects_sibling_jobs(self):
        self.add_source_without_job(1, None)
        self.add_job(2, duplicate_of=1)
        self.add_job(3, duplicate_of=1)

        result = self.set_status([2])

        self.assertEqual({"updated_count": 2, "created_applications": 1}, result)
        self.assert_group_applied([2, 3])
        self.assertEqual([(2,)], self.query("SELECT job_id FROM applications"))


if __name__ == "__main__":
    unittest.main()
