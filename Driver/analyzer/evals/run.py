"""Run the production analyzer against an isolated SQL-seeded dataset."""

from __future__ import annotations

import argparse
import configparser
from contextlib import closing
from datetime import datetime
import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import sqlite3
import subprocess
import sys
from uuid import uuid4
from zipfile import ZipFile

if __package__:
    from .report import append_filter_report, build_report, save_report
    from .facts_report import compare_facts, save_facts_report
    from .filter_report import compare_filters
else:
    sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
    from report import append_filter_report, build_report, save_report
    from facts_report import compare_facts, save_facts_report
    from filter_report import compare_filters


ROOT = Path(__file__).resolve().parents[3]
EVAL_ROOT = ROOT / "tmp" / "analyzer-evals"
REQUIRED_PROFILE_FILES = (
    "resume.ini", "Driver/analyzer/filter.ini", "Driver/analyzer/interest.ini",
)
OPTIONAL_PROFILE_FILES = ("candidate_context.txt",)


def copy_tree(source: Path, target: Path) -> None:
    shutil.copytree(source, target, ignore=shutil.ignore_patterns(
        "__pycache__", "*.pyc", "target", "node_modules", "evals"
    ), dirs_exist_ok=True)


def property_file(path: Path) -> dict[str, str]:
    values = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith(("#", "!")) and "=" in line:
            key, value = line.split("=", 1)
            values[key.strip()] = value.strip()
    return values


def isolated_env(workspace: Path) -> dict[str, str]:
    env = os.environ.copy()
    env.pop("PYTHONHOME", None)
    env["PYTHONPATH"] = os.pathsep.join((str(workspace), str(workspace / "Driver")))
    env["PYTHONNOUSERSITE"] = "1"
    return env


def prepare(dataset_sql: Path, workspace: Path, project_root: Path) -> dict:
    """Reset and prepare a workspace without calling the model."""
    project_root = project_root.resolve()
    workspace = workspace.resolve()
    dataset_sql = dataset_sql.resolve(strict=True)
    profile = dataset_sql.parent / "Profile"
    for name in REQUIRED_PROFILE_FILES:
        if not (profile / name).is_file():
            raise ValueError(f"Missing dataset profile input: {profile / name}")
    if (workspace == project_root or workspace in project_root.parents
            or (project_root in workspace.parents and not workspace.is_relative_to(project_root / "tmp"))
            or dataset_sql.is_relative_to(workspace)):
        raise ValueError("Workspace must not contain the project or dataset or overlap project data")
    if workspace.exists():
        shutil.rmtree(workspace)
    workspace.mkdir(parents=True)

    for name in ("analyzer", "common", "contracts", "db", "codex_proxy"):
        copy_tree(project_root / "Driver" / name, workspace / "Driver" / name)
    for name in ("config", "filtering"):
        copy_tree(project_root / "Driver" / "collector" / name,
                  workspace / "Driver" / "collector" / name)
    orchestrator = workspace / "Driver" / "orchestrator"
    orchestrator.mkdir()
    for source in (project_root / "Driver" / "orchestrator").glob("*.py"):
        shutil.copy2(source, orchestrator / source.name)
    (workspace / "Tools").mkdir()
    copy_tree(project_root / "Tools" / "codex_proxy", workspace / "Tools" / "codex_proxy")
    shutil.copy2(project_root / "Tools" / "application_logging.py", workspace / "Tools")
    for name in (*REQUIRED_PROFILE_FILES, *OPTIONAL_PROFILE_FILES):
        source = profile / name
        if source.is_file():
            target = workspace / "Data" / "Profile" / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
    filter_path = workspace / "Data" / "Profile" / "Driver" / "analyzer" / "filter.ini"
    filter_config = configparser.ConfigParser()
    filter_config.read(filter_path, encoding="utf-8")
    if not filter_config.has_section("filters"):
        filter_config.add_section("filters")
    for name in ("languages", "programming_languages", "remote", "relocation"):
        filter_config.set("filters", name, "off")
    with filter_path.open("w", encoding="utf-8") as file:
        filter_config.write(file)

    runtime = property_file(project_root / "Tools" / "runtime.properties")
    for key in ("python.home", "python.executable", "python.library", "jpy.library", "jdl.library"):
        if not Path(runtime.get(key, "")).is_absolute() or not Path(runtime[key]).exists():
            raise ValueError(f"Runtime setting must point to an existing absolute path: {key}")
    runtime["database.path"] = "Data/jobs.sqlite"
    (workspace / "Tools" / "runtime.properties").write_text(
        "".join(f"{key}={value.replace(os.sep, '/')}\n" for key, value in runtime.items()), encoding="utf-8"
    )
    collector_config = workspace / "Driver" / "collector" / "config" / "collector.properties"
    lines = collector_config.read_text(encoding="utf-8").splitlines()
    collector_config.write_text("\n".join(
        "raw.directory=Data/raw" if line.strip().startswith("raw.directory=") else line for line in lines
    ) + "\n", encoding="utf-8")
    if property_file(collector_config).get("raw.directory") != "Data/raw":
        raise ValueError("Cannot isolate collector raw.directory")

    database = workspace / "Data" / "jobs.sqlite"
    probe = """
import json, sys
from pathlib import Path
from common.paths import PROJECT_ROOT, DATA_ROOT, PROFILE_ROOT
import orchestrator.processing as processing
from db.migrate import migrate_database
root = Path.cwd().resolve()
assert PROJECT_ROOT.resolve() == root and DATA_ROOT.resolve() == root / 'Data'
assert PROFILE_ROOT.resolve() == root / 'Data' / 'Profile'
assert Path(processing.__file__).resolve().is_relative_to(root / 'Driver')
assert processing.DATA_ROOT.resolve() == root / 'Data'
assert processing.PROFILE_ROOT.resolve() == root / 'Data' / 'Profile'
migrate_database(root / 'Data' / 'jobs.sqlite')
print(json.dumps({'project': str(PROJECT_ROOT), 'processing': processing.__file__, 'profile': str(PROFILE_ROOT)}))
"""
    checked = subprocess.run([runtime["python.executable"], "-c", probe], cwd=workspace,
                             env=isolated_env(workspace), capture_output=True, text=True)
    if checked.returncode:
        raise RuntimeError(f"Workspace Python initialization failed:\n{checked.stderr}")
    with closing(sqlite3.connect(database)) as connection:
        connection.execute("PRAGMA foreign_keys=ON")
        connection.executescript(dataset_sql.read_text(encoding="utf-8"))
        if connection.execute("PRAGMA foreign_key_check").fetchone():
            raise ValueError("Dataset contains foreign key violations")
        rows = connection.execute(
            "SELECT j.collection_run_id, j.source, j.source_job_id, j.processing_status, t.readable_text "
            "FROM source_jobs j LEFT JOIN source_job_texts t ON t.source_job_ref=j.id ORDER BY j.id"
        ).fetchall()
        if not rows or any(not run or status != "RELEVANT" or not text or not text.strip()
                           for run, source, job, status, text in rows):
            raise ValueError("Dataset must contain readable RELEVANT vacancies in a collection run")
        runs = {row[0] for row in rows}
        sources = {row[1] for row in rows}
        ids = [row[2] for row in rows]
        if len(runs) != 1 or len(sources) != 1 or any(not i or ',' in i for i in ids):
            raise ValueError("Dataset must use one run, one source, and comma-free job IDs")
    return {"run_id": rows[0][0], "source": rows[0][1], "job_ids": ids,
            "database": str(database), "profile": str(profile)}


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def create_result_directory(results_dir: Path, run_name: str) -> Path:
    results_dir.mkdir(parents=True, exist_ok=True)
    index = 1
    while True:
        name = run_name if index == 1 else f"{run_name}_{index}"
        result = results_dir / name
        try:
            result.mkdir()
            return result
        except FileExistsError:
            index += 1


def reset_fit(workspace: Path, source: str, job_ids: list[str]) -> str:
    run_id = 'eval-fit-' + uuid4().hex
    database = workspace / 'Data' / 'jobs.sqlite'
    with closing(sqlite3.connect(database)) as connection, connection:
        connection.execute('PRAGMA foreign_keys=ON')
        connection.execute("INSERT INTO collection_runs(run_id,status,collection_status) VALUES (?, 'pending', 'complete')", (run_id,))
        for job_id in job_ids:
            connection.execute('DELETE FROM jobs WHERE source_job_ref IN (SELECT id FROM source_jobs WHERE source=? AND source_job_id=?)', (source, job_id))
            connection.execute("UPDATE source_jobs SET processing_status='ANALYZED' WHERE source=? AND source_job_id=?", (source, job_id))
    return run_id


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dataset", nargs="?", type=Path, help="Path to dataset.sql")
    parser.add_argument("--prepare-only", action="store_true", help="Prepare and validate without model calls")
    parser.add_argument("--java", default="java", help="Java executable")
    parser.add_argument("--k", type=float, default=3.0, help="Underestimation penalty (default: 3)")
    parser.add_argument('-extract', action='store_true')
    parser.add_argument('-filter', action='store_true')
    parser.add_argument('-fit', action='store_true')
    parser.add_argument('-full', action='store_true')
    parser.add_argument('-id', dest='job_id')
    parser.add_argument('-result', action='store_true')
    parser.add_argument('--extract-prompt', type=Path)
    parser.add_argument('--fit-prompt', type=Path)
    args = parser.parse_args()
    if not math.isfinite(args.k) or args.k <= 0:
        parser.error("--k must be a positive finite number")
    prompts = {}
    for name, path in (('extract', args.extract_prompt), ('fit', args.fit_prompt)):
        if path is not None:
            content = path.read_bytes()
            content.decode('utf-8')
            prompts[name] = content
    default_full = not (args.extract or args.filter or args.fit or args.full)
    extract = args.extract or args.full or default_full or args.prepare_only
    filters = args.filter or args.full or default_full
    fit = args.fit or args.full or default_full
    if extract:
        run_name = datetime.now().astimezone().strftime("%Y-%m-%d_%H-%M-%S")
        workspace = create_result_directory(EVAL_ROOT / 'workspaces', run_name)
        print(f"Evaluation workspace: {workspace}", flush=True)
    else:
        workspace = Path.cwd().resolve()
        if workspace.parent != (EVAL_ROOT / 'workspaces').resolve():
            raise ValueError('Run this stage from the workspace created by -extract')
    inputs = workspace / 'eval-inputs'
    if extract:
        dataset = (args.dataset or ROOT / 'Driver/analyzer/evals/datasets/linkedin-27/dataset.sql').resolve()
        prepared = prepare(dataset, workspace, ROOT)
        inputs.mkdir()
        for name in ('expected-scores.csv', 'expected-facts', 'expected-filters.json'):
            source_path = dataset.parent / name
            if source_path.is_dir():
                shutil.copytree(source_path, inputs / name)
            elif source_path.is_file():
                shutil.copy2(source_path, inputs / name)
        prepared['dataset'] = str(dataset)
        prepared['dataset_sha256'] = digest(dataset)
    else:
        meta_path = inputs / 'metadata.json'
        if not meta_path.is_file():
            raise FileNotFoundError(f'No completed extract in workspace: {workspace}')
        prepared = json.loads(meta_path.read_text(encoding='utf-8'))
        dataset = Path(prepared['dataset'])
        if args.dataset and args.dataset.resolve() != dataset:
            raise ValueError('Dataset does not match the prepared workspace')
    all_ids = prepared['job_ids']
    if args.job_id and args.job_id not in all_ids:
        raise ValueError(f'Vacancy not in dataset: {args.job_id}')
    ids = [args.job_id] if args.job_id else all_ids
    source = prepared['source']
    if extract:
        prepared['job_ids'] = ids
        prepared['partial_scope'] = bool(args.job_id)
    else:
        required = [workspace / 'Data/jobs.sqlite', workspace / 'Data/Profile/resume.ini',
                    workspace / 'Data/Profile/Driver/analyzer/filter.ini']
        if fit:
            required.append(workspace / 'Data/Profile/Driver/analyzer/interest.ini')
        required += [workspace / 'Data/analyzed' / source / f'{job_id}.json' for job_id in ids]
        missing = [str(path) for path in required if not path.is_file()]
        if missing:
            raise FileNotFoundError('Missing eval inputs: ' + ', '.join(missing))
        if fit:
            for name in ('analyzer', 'common', 'contracts', 'db', 'codex_proxy'):
                copy_tree(ROOT / 'Driver' / name, workspace / 'Driver' / name)
            for path in (ROOT / 'Driver/orchestrator').glob('*.py'):
                shutil.copy2(path, workspace / 'Driver/orchestrator' / path.name)
    for name, relative in (('extract', 'Driver/analyzer/job_facts/extract.md'),
                           ('fit', 'Driver/analyzer/candidate_fit/evaluate.md')):
        if name in prompts:
            (workspace / relative).write_bytes(prompts[name])
    jar = (ROOT / "Driver" / "orchestrator" / "workflow-orchestrator.jar").resolve()
    if (extract or fit) and not jar.is_file():
        raise FileNotFoundError("Build the Orchestrator before running evaluations")
    if extract or fit:
        with ZipFile(ROOT / "libs" / "tools-1.0-SNAPSHOT.jar") as tools_jar:
            if "com/seeker/logging/LoggingAspect.class" not in tools_jar.namelist():
                raise ValueError("Tools JAR is incomplete; rebuild the Orchestrator reactor")
    if args.prepare_only:
        print(json.dumps(prepared, indent=2))
        return

    persist = args.result or ((args.full or default_full) and not args.job_id)
    destination = ROOT / 'Data/evals/analyzer' / dataset.parent.name if persist else EVAL_ROOT / 'results'
    run_name = datetime.now().astimezone().strftime("%Y-%m-%d_%H-%M-%S")
    result = create_result_directory(destination, run_name)
    print(f"Evaluation results: {result}", flush=True)
    if persist:
        for name, content in prompts.items():
            (result / f'{name}-prompt.md').write_bytes(content)
    logs = workspace / "Data" / "logs"
    logs.mkdir(parents=True, exist_ok=True)
    settings = configparser.ConfigParser()
    settings.read(workspace / "Driver" / "codex_proxy" / "config.ini", encoding="utf-8")
    execution = configparser.ConfigParser()
    execution.read(workspace / "Driver" / "analyzer" / "config" / "execution.ini", encoding="utf-8")
    git = subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, capture_output=True, text=True, check=True)
    status = subprocess.run(["git", "status", "--porcelain"], cwd=ROOT, capture_output=True, text=True, check=True)
    manifest = {"run_id": prepared["run_id"], "source": source, "job_ids": ids,
                "partial_scope": bool(args.job_id) or prepared.get('partial_scope', False), "dataset_sha256": prepared['dataset_sha256'], "git_commit": git.stdout.strip(),
                "git_status": status.stdout, "model": settings.get("proxy", "model"),
                "reasoning_effort": settings.get("proxy", "reasoning_effort"),
                "execution": dict(execution["job_facts"])}
    (result / "metadata.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    def execute(command: str, run_id: str) -> None:
        with (logs / f"{command}.stdout.log").open("w", encoding="utf-8") as stdout, \
             (logs / f"{command}.stderr.log").open("w", encoding="utf-8") as stderr:
            subprocess.run([args.java, "-jar", str(jar), command, run_id, source,
                            ",".join(ids)], cwd=workspace, env=isolated_env(workspace),
                           stdout=stdout, stderr=stderr, check=True)
    facts = None
    if extract:
        execute('job-facts', prepared['run_id'])
        (inputs / 'metadata.json').write_text(json.dumps(prepared, indent=2), encoding='utf-8')
        facts = compare_facts(inputs / 'expected-facts', workspace / 'Data/analyzed', [(source, job_id) for job_id in ids])
        save_facts_report(result, facts)
        if filters or fit:
            missing = [job_id for job_id in ids
                       if not (workspace / 'Data/analyzed' / source / f'{job_id}.json').is_file()]
            if missing:
                raise FileNotFoundError('Missing extracted facts: ' + ', '.join(missing))
    if filters:
        filter_results = compare_filters(workspace, source, ids, inputs / 'expected-filters.json')
        (result / 'filter-report.json').write_text(json.dumps(filter_results, ensure_ascii=False, indent=2), encoding='utf-8')
    if fit:
        fit_run_id = reset_fit(workspace, source, ids)
        manifest['fit_run_id'] = fit_run_id
        (result / 'metadata.json').write_text(json.dumps(manifest, indent=2), encoding='utf-8')
        execute('finish-analysis', fit_run_id)
        report = build_report(manifest, inputs / 'expected-scores.csv', workspace / 'Data' / 'jobs.sqlite', args.k)
        save_report(result, report, facts)
    if filters:
        append_filter_report(result, filter_results)
    print(f"Evaluation reports: {result}", flush=True)
    if (fit and not report['complete']) or (facts is not None and not facts['complete']):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
