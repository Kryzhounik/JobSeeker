from __future__ import annotations

from pathlib import Path
import json
from contextlib import closing
import sqlite3
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile


DRIVER_ROOT = Path(__file__).resolve().parents[1]
if str(DRIVER_ROOT) not in sys.path:
    sys.path.insert(0, str(DRIVER_ROOT))

from analyzer.evals import filter_report, run


class AnalyzerEvalFilterReportTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.resume = self.root / "resume.ini"
        self.config = self.root / "filter.ini"
        self.resume.write_text(
            "[languages]\nEnglish = C2\n\n"
            "[technology_levels]\nJava = 5\n\n"
            "[location]\ncountry = Moldova\n",
            encoding="utf-8",
        )
        self.config.write_text(
            "[filters]\n"
            "languages = on\n"
            "programming_languages = on\n"
            "remote = on\n"
            "relocation = location\n"
            "remote_relocation_mode = any\n",
            encoding="utf-8",
        )

    def test_returns_each_filter_result_with_standard_fields(self) -> None:
        record = {
            "languages": [{"language": "German", "level": "C1", "level_rank": 5}],
            "technologies": [{"name": "Rust", "requirement_type": "core", "level_rank": 4}],
            "location": "Berlin, Germany",
            "remote_type": "office",
            "remote_scope": "unknown",
            "relocation": "NO",
        }

        results = filter_report.evaluate_filters(record, self.resume, self.config)

        self.assertEqual(set(results), {"languages", "technologies", "remote", "relocation"})
        for result in results.values():
            with self.subTest(result=result):
                self.assertEqual(set(result), {"passed", "reason_code", "reason"})
                self.assertIsInstance(result["passed"], bool)
                self.assertIsInstance(result["reason_code"], str)
                self.assertIsInstance(result["reason"], str)

    def test_runs_all_four_filters_even_when_earlier_filter_rejects(self) -> None:
        record = {
            "languages": [{"language": "German", "level": "C1", "level_rank": 5}],
            "technologies": [{"name": "Rust", "requirement_type": "core", "level_rank": 4}],
            "location": "Berlin, Germany",
            "remote_type": "office",
            "remote_scope": "unknown",
            "relocation": "NO",
        }

        results = filter_report.evaluate_filters(record, self.resume, self.config)

        self.assertFalse(results["languages"]["passed"])
        self.assertEqual(set(results), {"languages", "technologies", "remote", "relocation"})
        self.assertTrue(all({"passed", "reason_code", "reason"} <= set(item) for item in results.values()))

    def test_filter_comparison_checks_rejection_code_and_limits_scope(self) -> None:
        workspace = self.root / "workspace"
        profile = workspace / "Data" / "Profile"
        analyzed = workspace / "Data" / "analyzed" / "linkedin"
        profile.mkdir(parents=True)
        analyzed.mkdir(parents=True)
        (profile / "resume.ini").write_text(self.resume.read_text(encoding="utf-8"), encoding="utf-8")
        filter_directory = profile / "Driver" / "analyzer"
        filter_directory.mkdir(parents=True)
        (filter_directory / "filter.ini").write_text(self.config.read_text(encoding="utf-8"), encoding="utf-8")
        record = {
            "languages": [{"language": "German", "level": "C1", "level_rank": 5}],
            "technologies": [{"name": "Rust", "requirement_type": "core", "level_rank": 4}],
            "location": "Berlin, Germany", "remote_type": "office",
            "remote_scope": "unknown", "relocation": "NO",
        }
        (analyzed / "selected.json").write_text(json.dumps(record), encoding="utf-8")
        (analyzed / "unselected.json").write_text("{}", encoding="utf-8")
        actual = filter_report.evaluate_filters(record, profile / "resume.ini", filter_directory / "filter.ini")
        expected = {
            "linkedin": {
                "selected": {
                    name: {"passed": result["passed"], "reason_code": result["reason_code"]}
                    for name, result in actual.items()
                }
            }
        }
        expected["linkedin"]["selected"]["languages"]["reason_code"] = "wrong-reason"
        expectations = self.root / "expected-filters.json"
        expectations.write_text(json.dumps(expected), encoding="utf-8")

        report = filter_report.compare_filters(workspace, "linkedin", ["selected"], expectations)

        self.assertEqual(len(report["results"]), 4)
        self.assertEqual({row["job_id"] for row in report["results"]}, {"selected"})
        language_row = next(row for row in report["results"] if row["filter"] == "languages")
        self.assertFalse(language_row["match"])
        self.assertTrue(report["complete"])

    def test_filter_comparison_marks_missing_expectation_incomplete(self) -> None:
        workspace = self.root / "workspace"
        profile = workspace / "Data" / "Profile"
        analyzed = workspace / "Data" / "analyzed" / "linkedin"
        profile.mkdir(parents=True)
        analyzed.mkdir(parents=True)
        (profile / "resume.ini").write_text(self.resume.read_text(encoding="utf-8"), encoding="utf-8")
        filter_directory = profile / "Driver" / "analyzer"
        filter_directory.mkdir(parents=True)
        (filter_directory / "filter.ini").write_text(self.config.read_text(encoding="utf-8"), encoding="utf-8")
        (analyzed / "selected.json").write_text(json.dumps({"languages": []}), encoding="utf-8")
        expectations = self.root / "missing-expectations.json"
        expectations.write_text("{}", encoding="utf-8")

        report = filter_report.compare_filters(workspace, "linkedin", ["selected"], expectations)

        self.assertFalse(report["complete"])
        self.assertEqual(len(report["results"]), 4)
        self.assertTrue(all(row["expected"] is None and row["match"] is None for row in report["results"]))


class AnalyzerEvalRunnerModesTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.project = self.root / "project"
        self.workspace = self.root / "evaluation" / "workspaces" / "existing"
        self.dataset_dir = self.root / "inputs"
        self.dataset_dir.mkdir()
        self.dataset = self.dataset_dir / "dataset.sql"
        self.dataset.write_text("-- isolated fixture\n", encoding="utf-8")
        self.project.mkdir()
        for name in ("analyzer", "common", "contracts", "db", "codex_proxy"):
            (self.project / "Driver" / name).mkdir(parents=True)
        (self.project / "Driver" / "orchestrator").mkdir(parents=True)
        (self.project / "Driver" / "orchestrator" / "workflow-orchestrator.jar").write_bytes(b"jar")
        (self.project / "libs").mkdir()
        with ZipFile(self.project / "libs" / "tools-1.0-SNAPSHOT.jar", "w") as jar:
            jar.writestr("com/seeker/logging/LoggingAspect.class", b"fixture")
        (self.workspace / "Driver" / "codex_proxy").mkdir(parents=True)
        (self.workspace / "Driver" / "analyzer" / "config").mkdir(parents=True)
        (self.workspace / "Driver" / "codex_proxy" / "config.ini").write_text(
            "[proxy]\nmodel=fixture\nreasoning_effort=low\n", encoding="utf-8"
        )
        (self.workspace / "Driver" / "analyzer" / "config" / "execution.ini").write_text(
            "[job_facts]\nworkers=1\n", encoding="utf-8"
        )
        self.analyzed = self.workspace / "Data" / "analyzed" / "linkedin"
        self.analyzed.mkdir(parents=True)
        for job_id in ("job-1", "job-2"):
            (self.analyzed / f"{job_id}.json").write_text("{}", encoding="utf-8")
        self.prepared = {
            "run_id": "prepared-run", "source": "linkedin", "job_ids": ["job-1", "job-2"],
            "dataset_sha256": "fixture-digest",
        }
        self.old_root, self.old_eval_root = run.ROOT, run.EVAL_ROOT
        run.ROOT = self.project
        run.EVAL_ROOT = self.root / "evaluation"
        self.addCleanup(setattr, run, "ROOT", self.old_root)
        self.addCleanup(setattr, run, "EVAL_ROOT", self.old_eval_root)

    def invoke(self, flags: list[str], events: list[str], *, seed_evaluation_inputs: bool = True,
               cwd: Path | None = None, result_complete: bool = True):
        completed = []
        self.filter_scopes = []
        self.filter_workspaces = []
        self.facts_scopes = []
        self.fit_scopes = []
        selected = {"-extract", "-filter", "-fit", "-full"} & set(flags)
        will_extract = "-extract" in flags or "-full" in flags or not selected
        if not will_extract:
            inputs = self.workspace / "eval-inputs"
            if inputs.exists():
                shutil.rmtree(inputs)
            inputs.mkdir()
            (inputs / "metadata.json").write_text(
                json.dumps({**self.prepared, "dataset": str(self.dataset)}), encoding="utf-8"
            )
            if seed_evaluation_inputs:
                profile = self.workspace / "Data" / "Profile" / "Driver" / "analyzer"
                profile.mkdir(parents=True, exist_ok=True)
                (self.workspace / "Data" / "jobs.sqlite").write_bytes(b"fixture database")
                (self.workspace / "Data" / "Profile" / "resume.ini").write_text("[languages]\nEnglish=C2\n")
                (profile / "filter.ini").write_text("[filters]\nlanguages=on\n")

        def fake_prepare(_dataset, workspace, _project_root):
            workspace.mkdir(parents=True, exist_ok=True)
            (workspace / "Driver" / "codex_proxy").mkdir(parents=True, exist_ok=True)
            (workspace / "Driver" / "analyzer" / "config").mkdir(parents=True, exist_ok=True)
            (workspace / "Driver" / "codex_proxy" / "config.ini").write_text(
                "[proxy]\nmodel=fixture\nreasoning_effort=low\n", encoding="utf-8")
            (workspace / "Driver" / "analyzer" / "config" / "execution.ini").write_text(
                "[job_facts]\nworkers=1\n", encoding="utf-8")
            (workspace / "Driver" / "analyzer" / "job_facts").mkdir(parents=True, exist_ok=True)
            (workspace / "Driver" / "analyzer" / "candidate_fit").mkdir(parents=True, exist_ok=True)
            (workspace / "Driver" / "analyzer" / "job_facts" / "extract.md").write_text(
                "default extract", encoding="utf-8"
            )
            (workspace / "Driver" / "analyzer" / "candidate_fit" / "evaluate.md").write_text(
                "default fit", encoding="utf-8"
            )
            (workspace / "Data" / "Profile" / "Driver" / "analyzer").mkdir(parents=True)
            (workspace / "Data" / "Profile" / "resume.ini").write_text("[languages]\nEnglish=C2\n")
            (workspace / "Data" / "Profile" / "Driver" / "analyzer" / "filter.ini").write_text(
                "[filters]\nlanguages=on\n")
            (workspace / "Data" / "Profile" / "Driver" / "analyzer" / "interest.ini").write_text(
                "fixture_interest=isolated\n")
            (workspace / "Data" / "jobs.sqlite").parent.mkdir(parents=True, exist_ok=True)
            (workspace / "Data" / "jobs.sqlite").write_bytes(b"fixture database")
            analyzed = workspace / "Data" / "analyzed" / "linkedin"
            analyzed.mkdir(parents=True, exist_ok=True)
            for job_id in self.prepared["job_ids"]:
                (analyzed / f"{job_id}.json").write_text("{}", encoding="utf-8")
            self.extracted_workspaces.append(workspace)
            return self.prepared.copy()

        def fake_subprocess(args, **kwargs):
            if args[0] == "git":
                return subprocess.CompletedProcess(args, 0, "fixture-commit\n", "")
            completed.append(args)
            self.command_cwds.append(Path(kwargs["cwd"]))
            events.append("extract" if args[3] == "job-facts" else "fit")
            return subprocess.CompletedProcess(args, 0, "", "")

        self.extracted_workspaces = []
        self.command_cwds = []
        with patch.object(run, "prepare", side_effect=fake_prepare), patch.object(
            run.subprocess, "run", side_effect=fake_subprocess
        ), patch.object(run, "compare_facts", side_effect=lambda _expected, _analyzed, scope: self.facts_scopes.append(scope) or {"complete": result_complete}), patch.object(
            run, "save_facts_report"
        ), patch.object(run, "compare_filters", side_effect=lambda workspace, _source, ids, _expected: events.append("filter") or self.filter_workspaces.append(workspace) or self.filter_scopes.append(ids) or {"complete": True, "results": []}), patch.object(
            run, "reset_fit", return_value="fresh-fit-run"
        ), patch.object(run, "build_report", side_effect=lambda manifest, *_args: self.fit_scopes.append(manifest["job_ids"]) or {"complete": result_complete}), patch.object(
            run, "save_report"
        ), patch.object(run.Path, "cwd", return_value=cwd or self.workspace), patch.object(
            sys, "argv", ["run.py", str(self.dataset), *flags]
        ):
            run.main()
        return completed

    def test_selected_stages_run_in_canonical_order(self) -> None:
        events: list[str] = []

        self.invoke(["-fit", "-filter", "-extract"], events)

        self.assertEqual(events, ["extract", "filter", "fit"])

    def test_id_limits_every_selected_comparison(self) -> None:
        events: list[str] = []

        self.invoke(["-full", "-id", "job-2"], events)

        self.assertEqual(events, ["extract", "filter", "fit"])
        self.assertEqual(self.facts_scopes, [[("linkedin", "job-2")]])
        self.assertEqual(self.filter_scopes, [["job-2"]])
        self.assertEqual(self.fit_scopes, [["job-2"]])

    def test_filter_only_runs_no_extractor_or_model(self) -> None:
        events: list[str] = []
        completed = self.invoke(["-filter", "-id", "job-2"], events)

        self.assertEqual(events, ["filter"])
        self.assertEqual(completed, [])
        self.assertEqual(self.filter_scopes, [["job-2"]])

    def test_each_extract_gets_a_distinct_workspace_and_preserves_prior_extract(self) -> None:
        events: list[str] = []
        self.invoke(["-extract"], events)
        first = self.extracted_workspaces[-1]
        marker = first / "preserve.txt"
        marker.write_text("prior extract", encoding="utf-8")

        self.invoke(["-extract"], events)
        second = self.extracted_workspaces[-1]

        self.assertNotEqual(first, second)
        self.assertTrue(marker.is_file())
        self.assertEqual(marker.read_text(encoding="utf-8"), "prior extract")
        self.assertTrue(first.is_relative_to(run.EVAL_ROOT / "workspaces"))
        self.assertTrue(second.is_relative_to(run.EVAL_ROOT / "workspaces"))

    def test_separate_stages_use_current_extract_as_their_working_directory(self) -> None:
        events: list[str] = []
        self.invoke(["-extract"], events)
        extracted = self.extracted_workspaces[-1]

        self.invoke(["-filter", "-id", "job-2"], events, cwd=extracted)
        self.assertEqual(self.filter_scopes[-1], ["job-2"])
        self.assertEqual(self.filter_workspaces[-1], extracted)
        self.assertEqual(self.command_cwds, [])

        self.invoke(["-fit", "-id", "job-2"], events, cwd=extracted)
        self.assertEqual(self.fit_scopes[-1], ["job-2"])
        self.assertEqual(self.command_cwds[-1], extracted)

    def test_separate_stage_without_current_extract_fails_without_extracting(self) -> None:
        events: list[str] = []
        with self.assertRaisesRegex((FileNotFoundError, ValueError), "(?i)(extract|workspace|inputs)"):
            self.invoke(["-filter"], events, seed_evaluation_inputs=False,
                        cwd=self.root / "missing-workspace")
        self.assertEqual(self.extracted_workspaces, [])
        self.assertEqual(events, [])

    def test_missing_filter_inputs_fail_before_any_model_command(self) -> None:
        events: list[str] = []

        with self.assertRaisesRegex(FileNotFoundError, "Missing eval inputs"):
            self.invoke(["-filter"], events, seed_evaluation_inputs=False)

        self.assertEqual(events, [])

    def test_partial_results_use_tmp_unless_result_is_requested(self) -> None:
        with patch.object(run, "compare_filters", return_value={"complete": True, "results": []}):
            events: list[str] = []
            self.invoke(["-filter", "-id", "job-1"], events)
            self.assertTrue(any((self.root / "evaluation" / "results").iterdir()))
        events = []
        self.invoke(["-filter", "-id", "job-1", "-result"], events)
        self.assertTrue(any((self.project / "Data" / "evals" / "analyzer" / "inputs").iterdir()))

    def test_default_full_dataset_is_persisted(self) -> None:
        events: list[str] = []

        self.invoke([], events)

        self.assertEqual(events, ["extract", "filter", "fit"])
        self.assertTrue(any((self.project / "Data" / "evals" / "analyzer" / "inputs").iterdir()))

    def _prompt(self, name: str, contents: str) -> Path:
        path = self.root / name
        path.write_text(contents, encoding="utf-8")
        return path

    def _data_results(self) -> list[Path]:
        results = self.project / "Data" / "evals" / "analyzer" / "inputs"
        return list(results.iterdir()) if results.exists() else []

    def test_prompt_options_are_optional(self) -> None:
        events: list[str] = []

        self.invoke(["-full"], events)

        self.assertEqual(events, ["extract", "filter", "fit"])
        results = self._data_results()
        self.assertEqual(len(results), 1)
        self.assertFalse((results[0] / "extract-prompt.md").exists())
        self.assertFalse((results[0] / "fit-prompt.md").exists())

    def test_prompt_options_replace_only_their_own_workspace_prompt(self) -> None:
        extract_prompt = self._prompt("custom-extract.md", "custom extraction instructions\n")
        fit_prompt = self._prompt("custom-fit.md", "custom fit instructions\n")
        events: list[str] = []

        self.invoke(["-extract", "--extract-prompt", str(extract_prompt)], events)
        workspace = self.extracted_workspaces[-1]
        self.assertEqual(
            (workspace / "Driver" / "analyzer" / "job_facts" / "extract.md").read_text(encoding="utf-8"),
            "custom extraction instructions\n",
        )
        self.assertEqual(
            (workspace / "Driver" / "analyzer" / "candidate_fit" / "evaluate.md").read_text(encoding="utf-8"),
            "default fit",
        )

        self.invoke(["-fit", "--fit-prompt", str(fit_prompt)], events, cwd=workspace)
        self.assertEqual(
            (workspace / "Driver" / "analyzer" / "candidate_fit" / "evaluate.md").read_text(encoding="utf-8"),
            "custom fit instructions\n",
        )

    def test_full_run_replaces_both_prompts_independent_of_option_order(self) -> None:
        extract_prompt = self._prompt("full-extract.md", "extract variant\n")
        fit_prompt = self._prompt("full-fit.md", "fit variant\n")
        for options in (
            ["--extract-prompt", str(extract_prompt), "--fit-prompt", str(fit_prompt)],
            ["--fit-prompt", str(fit_prompt), "--extract-prompt", str(extract_prompt)],
        ):
            with self.subTest(options=options):
                events: list[str] = []
                self.invoke(["-full", *options], events)
                self.assertEqual(events, ["extract", "filter", "fit"])
                result = self._data_results()[-1]
                self.assertEqual((result / "extract-prompt.md").read_text(encoding="utf-8"), "extract variant\n")
                self.assertEqual((result / "fit-prompt.md").read_text(encoding="utf-8"), "fit variant\n")

    def test_separate_fit_after_workspace_update_saves_the_fit_prompt_used(self) -> None:
        events: list[str] = []
        self.invoke(["-extract"], events)
        workspace = self.extracted_workspaces[-1]
        updated_prompt = self._prompt("updated-fit.md", "updated fit prompt\n")

        self.invoke(["-fit", "--fit-prompt", str(updated_prompt), "-result"], events, cwd=workspace)

        result = next((self.project / "Data" / "evals" / "analyzer" / "inputs").iterdir())
        self.assertEqual((result / "fit-prompt.md").read_text(encoding="utf-8"), "updated fit prompt\n")

    def test_incomplete_result_keeps_exact_prompt_copies(self) -> None:
        extract_prompt = self._prompt("incomplete-extract.md", "exact extract\r\ntext")
        fit_prompt = self._prompt("incomplete-fit.md", "exact fit\r\ntext")
        events: list[str] = []
        with self.assertRaises(SystemExit):
            self.invoke(
                ["-full", "--extract-prompt", str(extract_prompt), "--fit-prompt", str(fit_prompt)],
                events,
                result_complete=False,
            )

        results = self._data_results()
        self.assertEqual(len(results), 1)
        self.assertEqual((results[0] / "extract-prompt.md").read_bytes(), extract_prompt.read_bytes())
        self.assertEqual((results[0] / "fit-prompt.md").read_bytes(), fit_prompt.read_bytes())

    def test_unreadable_prompt_fails_before_model_command(self) -> None:
        events: list[str] = []
        missing_prompt = self.root / "missing-prompt.md"

        with self.assertRaises((FileNotFoundError, ValueError)):
            self.invoke(["-extract", "--extract-prompt", str(missing_prompt)], events)

        self.assertEqual(events, [])
        self.assertFalse(self._data_results())

    def test_repeated_fit_clears_old_score_and_uses_fresh_session(self) -> None:
        database = self.workspace / "Data" / "jobs.sqlite"
        database.parent.mkdir(parents=True, exist_ok=True)
        with closing(sqlite3.connect(database)) as connection, connection:
            connection.executescript(
                "CREATE TABLE collection_runs(run_id TEXT, status TEXT, collection_status TEXT);"
                "CREATE TABLE source_jobs(id INTEGER PRIMARY KEY, source TEXT, source_job_id TEXT, processing_status TEXT);"
                "CREATE TABLE jobs(source_job_ref INTEGER, candidate_fit_percent INTEGER);"
                "INSERT INTO collection_runs VALUES ('prepared-run', 'complete', 'complete');"
                "INSERT INTO source_jobs VALUES (1, 'linkedin', 'job-1', 'SAVED');"
                "INSERT INTO jobs VALUES (1, 87);"
            )

        fresh_run = run.reset_fit(self.workspace, "linkedin", ["job-1"])

        self.assertTrue(fresh_run.startswith("eval-fit-"))
        self.assertNotEqual(fresh_run, "prepared-run")
        with closing(sqlite3.connect(database)) as connection, connection:
            self.assertEqual(connection.execute("SELECT COUNT(*) FROM jobs").fetchone()[0], 0)
            self.assertEqual(connection.execute("SELECT processing_status FROM source_jobs").fetchone()[0], "ANALYZED")
            self.assertEqual(connection.execute("SELECT run_id FROM collection_runs ORDER BY rowid DESC LIMIT 1").fetchone()[0], fresh_run)


if __name__ == "__main__":
    unittest.main()
