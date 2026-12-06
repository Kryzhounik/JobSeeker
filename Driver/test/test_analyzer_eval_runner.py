from __future__ import annotations

import csv
from contextlib import closing
import configparser
import json
import os
from pathlib import Path
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile


DRIVER_ROOT = Path(__file__).resolve().parents[1]
PROJECT_ROOT = DRIVER_ROOT.parent
if str(DRIVER_ROOT) not in sys.path:
    sys.path.insert(0, str(DRIVER_ROOT))

from analyzer.evals import run


class AnalyzerEvalRunnerTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.project = self.root / "fixture-project"
        self.workspace = self.root / "evaluation" / "workspace"
        self.results = self.root / "evaluation" / "results"
        self.dataset = self.root / "inputs" / "dataset.sql"
        self.scores = self.root / "inputs" / "expected-scores.csv"
        self.expected_facts = self.root / "inputs" / "expected-facts" / "linkedin" / "test-job-1.json"
        self.profile = self.root / "inputs" / "Profile"
        self.settings = self.root / "inputs" / "settings"
        self.dataset.parent.mkdir(parents=True)
        self.expected_facts.parent.mkdir(parents=True)
        self.expected_facts.write_text(
            json.dumps({"location": "Test City", "remote_type": "remote", "languages": []}),
            encoding="utf-8",
        )
        self._make_fixture_project()
        self.dataset.write_text(
            """
            INSERT INTO collection_runs (run_id) VALUES ('fixture-run');
            INSERT INTO source_jobs (
                source, source_job_id, processing_status, collection_run_id
            ) VALUES ('linkedin', 'test-job-1', 'RELEVANT', 'fixture-run');
            INSERT INTO source_job_texts (source_job_ref, readable_text)
            VALUES (last_insert_rowid(), 'Synthetic backend vacancy.');
            """,
            encoding="utf-8",
        )

    def test_create_result_directory_avoids_same_second_name_collisions(self) -> None:
        run_name = "2026-11-30_10-11-12"
        (self.results / run_name).mkdir(parents=True)
        existing_file = self.results / run_name / "keep.txt"
        existing_file.write_text("preserve", encoding="utf-8")

        created = [run.create_result_directory(self.results, run_name) for _ in range(3)]

        self.assertEqual(
            [path.name for path in created],
            [f"{run_name}_2", f"{run_name}_3", f"{run_name}_4"],
        )
        self.assertTrue(all(path.is_dir() for path in created))
        self.assertEqual(existing_file.read_text(encoding="utf-8"), "preserve")

    def _make_fixture_project(self) -> None:
        driver = self.project / "Driver"
        for name in ("analyzer", "common", "contracts", "db", "codex_proxy"):
            self._copy_project_component(DRIVER_ROOT / name, driver / name)
        for name in ("config", "filtering"):
            self._copy_project_component(
                DRIVER_ROOT / "collector" / name,
                driver / "collector" / name,
            )
        self._copy_project_component(
            DRIVER_ROOT / "orchestrator", driver / "orchestrator"
        )
        libs = self.project / "libs"
        libs.mkdir(parents=True)
        with ZipFile(libs / "tools-1.0-SNAPSHOT.jar", "w") as jar:
            jar.writestr("com/seeker/logging/LoggingAspect.class", b"")

        tools = self.project / "Tools"
        tools.mkdir()
        self._copy_project_component(PROJECT_ROOT / "Tools" / "codex_proxy", tools / "codex_proxy")
        shutil.copy2(PROJECT_ROOT / "Tools" / "application_logging.py", tools)
        runtime = {
            "python.home": str(Path(sys.prefix).resolve()),
            "python.executable": str(Path(sys.executable).resolve()),
            "python.library": str(Path(sys.executable).resolve()),
            "jpy.library": str(Path(sys.executable).resolve()),
            "jdl.library": str(Path(sys.executable).resolve()),
            "database.path": "should-be-replaced.sqlite",
        }
        (tools / "runtime.properties").write_text(
            "".join(f"{key}={value}\n" for key, value in runtime.items()),
            encoding="utf-8",
        )
        proxy_config = driver / "codex_proxy" / "config.ini"
        proxy_config.write_text(
            "[proxy]\nmodel=fixture-model\nreasoning_effort=low\n",
            encoding="utf-8",
        )
        (driver / "analyzer" / "config" / "execution.ini").write_text(
            "[job_facts]\nworkers=1\n", encoding="utf-8"
        )

        profile = self.profile
        (profile / "Driver" / "analyzer").mkdir(parents=True)
        (profile / "resume.ini").write_text(
            "fixture_candidate=Candidate from isolated fixture\n", encoding="utf-8"
        )
        (profile / "candidate_context.txt").write_text("Confirmed fixture experience", encoding="utf-8")
        (profile / "Driver" / "analyzer" / "filter.ini").write_text(
            "[filters]\n"
            "languages=on\n"
            "programming_languages=on\n"
            "remote=on\n"
            "relocation=location\n"
            "remote_relocation_mode=any\n"
            "unrelated_setting=keep\n",
            encoding="utf-8",
        )
        (profile / "Driver" / "analyzer" / "interest.ini").write_text(
            "fixture_interest=isolated\n", encoding="utf-8"
        )

    @staticmethod
    def _copy_project_component(source: Path, target: Path) -> None:
        shutil.copytree(
            source,
            target,
            ignore=shutil.ignore_patterns(
                "__pycache__", "*.pyc", "target", "node_modules", "evals"
            ),
        )

    def test_prepare_seeds_fresh_database_and_resolves_only_fixture_paths(self) -> None:
        original_filter = self.profile / "Driver" / "analyzer" / "filter.ini"
        original_text = original_filter.read_text(encoding="utf-8")
        actual_run = run.subprocess.run
        with patch.object(run.subprocess, "run", wraps=actual_run) as subprocess_run:
            prepared = run.prepare(self.dataset, self.workspace, self.project)

        database = Path(prepared["database"])
        self.assertEqual(database, self.workspace / "Data" / "jobs.sqlite")
        self.assertEqual(prepared["run_id"], "fixture-run")
        self.assertEqual(prepared["source"], "linkedin")
        self.assertEqual(prepared["job_ids"], ["test-job-1"])
        self.assertFalse((self.workspace / "libs").exists())
        self.assertFalse((self.workspace / "Driver" / "orchestrator" / "workflow-orchestrator.jar").exists())
        with closing(sqlite3.connect(database)) as connection:
            rows = connection.execute(
                """SELECT source_job_id, processing_status, collection_run_id
                   FROM source_jobs"""
            ).fetchall()
            text = connection.execute(
                "SELECT readable_text FROM source_job_texts"
            ).fetchone()[0]
        self.assertEqual(rows, [("test-job-1", "RELEVANT", "fixture-run")])
        self.assertEqual(text, "Synthetic backend vacancy.")

        copied_profile = self.workspace / "Data" / "Profile" / "resume.ini"
        self.assertIn("Candidate from isolated fixture", copied_profile.read_text())
        self.assertEqual(
            (self.workspace / "Data" / "Profile" / "candidate_context.txt").read_text(),
            "Confirmed fixture experience",
        )
        workspace_filter = self.workspace / "Data" / "Profile" / "Driver" / "analyzer" / "filter.ini"
        original_config = configparser.ConfigParser()
        original_config.read_string(original_text)
        workspace_config = configparser.ConfigParser()
        workspace_config.read(workspace_filter, encoding="utf-8")
        filtered_values = {
            key: workspace_config.get("filters", key)
            for key in ("languages", "programming_languages", "remote", "relocation")
        }
        self.assertEqual(filtered_values, {key: "off" for key in filtered_values})
        self.assertEqual(workspace_config.get("filters", "remote_relocation_mode"), "any")
        self.assertEqual(workspace_config.get("filters", "unrelated_setting"), "keep")
        self.assertEqual(original_filter.read_text(encoding="utf-8"), original_text)
        self.assertEqual(original_config.get("filters", "languages"), "on")
        self.assertNotIn("should-be-replaced", (self.workspace / "Tools" / "runtime.properties").read_text())

        self.assertEqual(subprocess_run.call_count, 1)
        args, kwargs = subprocess_run.call_args
        self.assertEqual(Path(args[0][0]).resolve(), Path(sys.executable).resolve())
        self.assertIn("-c", args[0])
        self.assertNotIn("java", os.path.basename(args[0][0]).lower())
        self.assertEqual(Path(kwargs["cwd"]).resolve(), self.workspace.resolve())
        self.assertEqual(
            kwargs["env"]["PYTHONPATH"],
            os.pathsep.join((str(self.workspace.resolve()), str((self.workspace / "Driver").resolve()))),
        )
        self.assertEqual(kwargs["env"]["PYTHONNOUSERSITE"], "1")
        self.assertNotIn("PYTHONHOME", kwargs["env"])

    def test_repeated_prepare_resets_workspace_and_preserves_sibling_results(self) -> None:
        self.results.mkdir(parents=True)
        prior_result = self.results / "previous-run.txt"
        prior_result.write_text("retain this prior result", encoding="utf-8")

        run.prepare(self.dataset, self.workspace, self.project)
        with closing(sqlite3.connect(self.workspace / "Data" / "jobs.sqlite")) as connection:
            connection.execute(
                "UPDATE source_jobs SET processing_status='ANALYZED'"
            )
            connection.commit()
        (self.workspace / "stale-workspace-file").write_text("stale")

        run.prepare(self.dataset, self.workspace, self.project)

        self.assertEqual(prior_result.read_text(encoding="utf-8"), "retain this prior result")
        self.assertFalse((self.workspace / "stale-workspace-file").exists())
        with closing(sqlite3.connect(self.workspace / "Data" / "jobs.sqlite")) as connection:
            status = connection.execute(
                "SELECT processing_status FROM source_jobs WHERE source_job_id='test-job-1'"
            ).fetchone()[0]
        self.assertEqual(status, "RELEVANT")

    def test_rejects_dataset_without_required_relevant_vacancy(self) -> None:
        invalid_dataset = self.dataset.parent / "invalid.sql"
        invalid_dataset.write_text(
            "INSERT INTO collection_runs (run_id) VALUES ('empty-run');",
            encoding="utf-8",
        )

        with self.assertRaisesRegex(ValueError, "readable RELEVANT vacancies"):
            run.prepare(invalid_dataset, self.workspace, self.project)

    def test_dataset_profile_is_used_even_when_production_profile_differs(self) -> None:
        production = self.project / "Data" / "Profile"
        production.mkdir(parents=True)
        (production / "resume.ini").write_text("production candidate", encoding="utf-8")
        (self.profile / "resume.pdf").write_bytes(b"unused profile file")

        run.prepare(self.dataset, self.workspace, self.project)

        copied = self.workspace / "Data" / "Profile"
        self.assertIn("Candidate from isolated fixture", (copied / "resume.ini").read_text())
        self.assertFalse((copied / "resume.pdf").exists())
        self.assertEqual((production / "resume.ini").read_text(), "production candidate")

    def test_missing_dataset_profile_fails_without_production_fallback_or_workspace_reset(self) -> None:
        (self.profile / "resume.ini").unlink()
        production = self.project / "Data" / "Profile"
        production.mkdir(parents=True)
        (production / "resume.ini").write_text("production candidate", encoding="utf-8")
        self.workspace.mkdir(parents=True)
        sentinel = self.workspace / "keep.txt"
        sentinel.write_text("previous workspace", encoding="utf-8")

        with self.assertRaisesRegex(ValueError, "Missing dataset profile input"):
            run.prepare(self.dataset, self.workspace, self.project)

        self.assertEqual(sentinel.read_text(), "previous workspace")

    def test_snapshot_preserves_nested_prompt_includes_and_schema_bytes(self) -> None:
        prompt = self.project / "Driver/analyzer/job_facts/extract.md"
        nested = self.project / "Driver/common/prompts/eval-nested.txt"
        nested.write_text("{{ shared policy => Driver/contracts/technology_levels.md }}", encoding="utf-8")
        prompt.write_text("{{ nested => Driver/common/prompts/eval-nested.txt }}", encoding="utf-8")
        inputs = self.results / "fixture-run" / "inputs"

        run.snapshot_model_inputs(self.project, inputs)

        self.assertEqual((inputs / "prompts/Driver/analyzer/job_facts/extract.md").read_bytes(),
                         prompt.read_bytes())
        self.assertEqual((inputs / "prompts/Driver/common/prompts/eval-nested.txt").read_bytes(),
                         nested.read_bytes())
        self.assertEqual((inputs / "prompts/Driver/contracts/technology_levels.md").read_bytes(),
                         (self.project / "Driver/contracts/technology_levels.md").read_bytes())
        self.assertEqual((inputs / "schemas/job_analysis.schema.json").read_bytes(),
                         (self.project / "Driver/contracts/job_analysis.schema.json").read_bytes())
        nested.write_text("subsequent change", encoding="utf-8")
        self.assertNotEqual((inputs / "prompts/Driver/common/prompts/eval-nested.txt").read_bytes(),
                            nested.read_bytes())

    def test_main_retains_failed_run_artifacts_and_separates_next_result(self) -> None:
        scores = self.scores
        scores.write_text("source,job_id,minimum_percent,maximum_percent\nlinkedin,test-job-1,80,80\n", encoding="utf-8")
        jar = self.project / "Driver" / "orchestrator" / "workflow-orchestrator.jar"
        jar.write_bytes(b"fixture jar")
        self.results.mkdir(parents=True)
        java_commands: list[list[str]] = []
        actual_run = run.subprocess.run

        def fake_subprocess(args, **kwargs):
            if Path(args[0]).resolve() == Path(sys.executable).resolve():
                return actual_run(args, **kwargs)
            if args[0] == "git":
                return subprocess.CompletedProcess(args, 0, "fixture-commit\n", "")
            if args[0] == "fake-java":
                java_commands.append(args)
                if len(java_commands) == 2:
                    raise subprocess.CalledProcessError(1, args)
                if args[3] == "job-facts":
                    analyzed = Path(kwargs["cwd"]) / "Data" / "analyzed" / "linkedin" / "test-job-1.json"
                    analyzed.parent.mkdir(parents=True, exist_ok=True)
                    analyzed.write_text(
                        json.dumps({"location": "Test City", "remote_type": "remote", "languages": []}),
                        encoding="utf-8",
                    )
                if args[3] == "finish-analysis":
                    database = Path(kwargs["cwd"]) / "Data" / "jobs.sqlite"
                    with closing(sqlite3.connect(database)) as connection, connection:
                        connection.execute("UPDATE source_jobs SET processing_status='SAVED'")
                        connection.execute("INSERT INTO jobs(source_job_ref, candidate_fit_percent) SELECT id, 70 FROM source_jobs")
                return subprocess.CompletedProcess(args, 0, "", "")
            self.fail(f"Unexpected subprocess: {args[0]}")

        original_root = run.ROOT
        original_eval_root = run.EVAL_ROOT
        run.ROOT = self.project
        run.EVAL_ROOT = self.root / "evaluation"
        self.addCleanup(setattr, run, "ROOT", original_root)
        self.addCleanup(setattr, run, "EVAL_ROOT", original_eval_root)

        with patch.object(run.subprocess, "run", side_effect=fake_subprocess), patch.object(
            sys, "argv", ["run.py", str(self.dataset), "--java", "fake-java"]
        ):
            with self.assertRaises(subprocess.CalledProcessError):
                run.main()

        result_directories = list(self.results.iterdir())
        self.assertEqual(len(result_directories), 1)
        failed_result = result_directories[0]
        self.assertFalse((failed_result / "report.json").exists())
        self.assertFalse((failed_result / "facts-report.json").exists())
        self.assertFalse((failed_result / "report.csv").exists())
        self.assertEqual((failed_result / "inputs" / "expected-scores.csv").read_bytes(), scores.read_bytes())
        self.assertEqual(
            (failed_result / "inputs" / "expected-facts" / "linkedin" / "test-job-1.json").read_bytes(),
            self.expected_facts.read_bytes(),
        )
        self.assertFalse((failed_result / "inputs" / "Driver").exists())
        self.assertTrue((failed_result / "inputs" / "settings" / "codex_proxy" / "config.ini").is_file())
        self.assertTrue((failed_result / "metadata.json").is_file())
        self.assertTrue((failed_result / "outputs" / "jobs.sqlite").is_file())
        self.assertTrue((failed_result / "inputs" / "Profile" / "resume.ini").is_file())
        saved_prompt = failed_result / "inputs/prompts/Driver/analyzer/job_facts/extract.md"
        original_prompt = saved_prompt.read_bytes()
        self.assertEqual(original_prompt, (self.project / "Driver/analyzer/job_facts/extract.md").read_bytes())
        self.assertTrue((failed_result / "inputs/prompts/Driver/contracts/technology_levels.md").is_file())
        self.assertTrue((failed_result / "inputs/prompts/Driver/common/prompts/untrusted_content.md").is_file())
        self.assertTrue((failed_result / "inputs/schemas/job_analysis.schema.json").is_file())
        self.assertTrue((failed_result / "outputs" / "logs" / "job-facts.stdout.log").is_file())
        self.assertTrue((failed_result / "outputs" / "logs" / "finish-analysis.stderr.log").is_file())

        next_prompt = original_prompt + b"\nChanged instruction for the next evaluation.\n"
        (self.project / "Driver/analyzer/job_facts/extract.md").write_bytes(next_prompt)
        with patch.object(run.subprocess, "run", side_effect=fake_subprocess), patch.object(
            sys, "argv", ["run.py", str(self.dataset), "--java", "fake-java"]
        ):
            run.main()

        all_results = list(self.results.iterdir())
        self.assertEqual(len(all_results), 2)
        successful_result = next(path for path in all_results if path != failed_result)
        report = json.loads((successful_result / "report.json").read_text(encoding="utf-8"))
        self.assertTrue(report["complete"])
        self.assertEqual(report["metrics"]["asymmetric_mse"], 300)
        facts_report = json.loads((successful_result / "facts-report.json").read_text(encoding="utf-8"))
        self.assertTrue(facts_report["complete"])
        self.assertEqual(facts_report["matched_fields"], 3)
        self.assertEqual(facts_report["total_fields"], 3)
        self.assertTrue(all(
            field["match"]
            for field in facts_report["vacancies"][0]["fields"].values()
        ))
        self.assertTrue((successful_result / "report.csv").is_file())
        with (successful_result / "report.csv").open(encoding="utf-8-sig", newline="") as file:
            rows = list(csv.reader(file))
        self.assertIn(["Fields compared", "3"], rows)
        self.assertIn(["Fields matching", "3"], rows)
        self.assertIn(["Fields differing", "0"], rows)
        saved_filter = successful_result / "inputs" / "Profile" / "Driver" / "analyzer" / "filter.ini"
        saved_filter_config = configparser.ConfigParser()
        saved_filter_config.read(saved_filter, encoding="utf-8")
        self.assertEqual(
            {key: saved_filter_config.get("filters", key)
             for key in ("languages", "programming_languages", "remote", "relocation")},
            {key: "off" for key in ("languages", "programming_languages", "remote", "relocation")},
        )
        self.assertTrue((failed_result / "outputs" / "jobs.sqlite").is_file())
        self.assertEqual(saved_prompt.read_bytes(), original_prompt)
        self.assertEqual((successful_result / "inputs/prompts/Driver/analyzer/job_facts/extract.md").read_bytes(),
                         next_prompt)
        self.assertEqual(
            [Path(args[2]).name for args in java_commands],
            ["workflow-orchestrator.jar"] * 4,
        )
        self.assertTrue(all(Path(args[2]) == jar.resolve() for args in java_commands))
        self.assertEqual(
            [args[3] for args in java_commands],
            ["job-facts", "finish-analysis", "job-facts", "finish-analysis"],
        )
        self.assertEqual(
            [args[4:] for args in java_commands],
            [
                ["fixture-run", "linkedin", "test-job-1"],
                ["fixture-run", "linkedin", "test-job-1"],
                ["fixture-run", "linkedin", "test-job-1"],
                ["fixture-run", "linkedin", "test-job-1"],
            ],
        )
        metadata = json.loads((failed_result / "metadata.json").read_text(encoding="utf-8"))
        self.assertEqual(metadata["model"], "fixture-model")
        self.assertEqual(metadata["job_ids"], ["test-job-1"])
        self.assertEqual(metadata["inputs_sha256"]["prompts/Driver/analyzer/job_facts/extract.md"],
                         run.digest(saved_prompt))


if __name__ == "__main__":
    unittest.main()
