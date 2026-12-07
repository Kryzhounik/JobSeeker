from __future__ import annotations

from contextlib import closing
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest.mock import patch


DRIVER_ROOT = Path(__file__).resolve().parents[1]
if str(DRIVER_ROOT) not in sys.path:
    sys.path.insert(0, str(DRIVER_ROOT))

from codex_proxy.backend import Result
from db.job_registry import insert_source_job
from db.migrate import migrate_database
from db.readable_text import save_collected_job
from orchestrator import processing
from Driver.test.test_json_validation import valid_analysis


class WorkplaceFallbackTest(unittest.TestCase):
    def _database(self, root: Path, workplace: str, *, other_source: bool = False) -> Path:
        database = root / "jobs.sqlite"
        migrate_database(database)
        with closing(sqlite3.connect(database)) as connection:
            insert_source_job(connection, "linkedin", "123")
            save_collected_job(
                connection, "linkedin", "123", "Java role description",
                source_url="https://www.linkedin.com/jobs/view/123/",
                title="Java Developer", workplace=workplace,
            )
            if other_source:
                insert_source_job(connection, "justjoin", "123")
                save_collected_job(
                    connection, "justjoin", "123", "Other source description",
                    source_url="https://justjoin.it/offers/123",
                    title="Other Developer", workplace="office",
                )
            connection.commit()
        return database

    def _analysis(self, remote_type: str | None, remote_scope: str | None = "Moldova") -> dict:
        analysis = valid_analysis()
        analysis["remote_type"] = remote_type
        analysis["remote_scope"] = remote_scope
        return analysis

    def _run_facts(self, root: Path, database: Path, analysis: dict) -> dict:
        result = Result(["codex", "exec"], 0, "facts-thread", json.dumps(analysis), {}, [])
        with patch.object(processing, "DATA_ROOT", root), \
                patch.object(processing, "run", return_value=result):
            processing.run_job_facts(
                "run-1", "linkedin", "123", "facts", None, database,
            )
        return json.loads((root / "analyzed/linkedin/123.json").read_text(encoding="utf-8"))

    def test_missing_remote_type_uses_collected_workplace_before_persistence(self) -> None:
        for missing in (None, "", "unknown"):
            for workplace in ("hybrid", "remote", "office"):
                with self.subTest(missing=missing, workplace=workplace), tempfile.TemporaryDirectory() as directory:
                    root = Path(directory)
                    database = self._database(root, workplace)
                    saved = self._run_facts(root, database, self._analysis(missing))
                    self.assertEqual(workplace, saved["remote_type"])

    def test_explicit_agent_remote_type_is_preserved_despite_collector_conflict(self) -> None:
        for agent_type in ("remote", "hybrid", "office"):
            with self.subTest(agent_type=agent_type), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                database = self._database(root, "office" if agent_type != "office" else "remote")
                saved = self._run_facts(root, database, self._analysis(agent_type))
                self.assertEqual(agent_type, saved["remote_type"])

    def test_unknown_collector_keeps_missing_type_unknown(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            database = self._database(root, "unknown")
            saved = self._run_facts(root, database, self._analysis(None))
            self.assertEqual("unknown", saved["remote_type"])

    def test_hybrid_fallback_clears_remote_scope(self) -> None:
        for remote_scope in ("", "unknown"):
            with self.subTest(remote_scope=remote_scope), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                database = self._database(root, "hybrid")
                analysis = self._analysis(None, remote_scope)
                saved = self._run_facts(root, database, analysis)
                self.assertEqual("hybrid", saved["remote_type"])
                self.assertEqual("", saved["remote_scope"])

    def test_other_source_with_same_external_id_does_not_supply_workplace(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            database = self._database(root, "unknown", other_source=True)
            saved = self._run_facts(root, database, self._analysis(None))
            self.assertEqual("unknown", saved["remote_type"])

    @patch("orchestrator.processing.add_fit_score")
    @patch("orchestrator.processing.filter_json_file")
    def test_candidate_fit_filter_reads_corrected_analysis(self, filter_json_file, add_fit_score) -> None:
        observed = {}

        def read_and_reject(analyzed_path: Path, scored_path: Path):
            observed.update(json.loads(analyzed_path.read_text(encoding="utf-8")))
            return type("FilterResult", (), {"passed": False})()

        filter_json_file.side_effect = read_and_reject
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            database = self._database(root, "hybrid")
            self._run_facts(root, database, self._analysis("unknown"))
            with patch.object(processing, "DATA_ROOT", root):
                processing.run_candidate_fit("run-1", "linkedin", "123", "fit", None, database)
        self.assertEqual("hybrid", observed["remote_type"])
        add_fit_score.assert_not_called()

    def test_remote_without_scope_becomes_unknown(self) -> None:
        for scope in (None, ""):
            with self.subTest(scope=scope), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                database = self._database(root, "office")
                analysis = self._analysis("remote", scope)
                saved = self._run_facts(root, database, analysis)
                self.assertEqual("unknown", saved["remote_scope"])

    def test_remote_geography_is_preserved(self) -> None:
        for scope in ("Germany", "EU", "worldwide"):
            with self.subTest(scope=scope), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                database = self._database(root, "office")
                saved = self._run_facts(root, database, self._analysis("remote", scope))
                self.assertEqual(scope, saved["remote_scope"])

    def test_office_and_hybrid_clear_remote_scope(self) -> None:
        for remote_type, scope in (
            ("office", "Germany"),
            ("office", None),
            ("hybrid", "Germany"),
            ("hybrid", None),
        ):
            with self.subTest(remote_type=remote_type, scope=scope), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                database = self._database(root, "remote")
                saved = self._run_facts(root, database, self._analysis(remote_type, scope))
                self.assertEqual("", saved["remote_scope"])

    def test_candidate_fit_reads_normalized_remote_scope(self) -> None:
        observed = {}

        def read_and_reject(analyzed_path: Path, scored_path: Path):
            observed.update(json.loads(analyzed_path.read_text(encoding="utf-8")))
            return type("FilterResult", (), {"passed": False})()

        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            database = self._database(root, "office")
            self._run_facts(root, database, self._analysis("remote", ""))
            with patch.object(processing, "DATA_ROOT", root), patch.object(
                processing, "filter_json_file", side_effect=read_and_reject
            ), patch.object(processing, "add_fit_score"):
                processing.run_candidate_fit("run-1", "linkedin", "123", "fit", None, database)
        self.assertEqual("unknown", observed["remote_scope"])


if __name__ == "__main__":
    unittest.main()
