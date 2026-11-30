"""Thin metered transport for Codex CLI operation targets.

This module may only adapt an explicit agent-operation request to ``codex
exec`` or resume its persisted target, return the final agent response, and
store transport usage metrics. It must not choose analyzer operations,
interpret or merge business JSON, write analyzed/scored files, run filters or
scoring, or save vacancies.
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path
import re
import sys


ROOT = Path(__file__).resolve().parents[1]
for directory in (ROOT.parent, ROOT):
    if str(directory) not in sys.path:
        sys.path.insert(0, str(directory))

from common.paths import DATA_ROOT
from Tools.codex_proxy import codex_cli
from Tools.codex_proxy import metrics_proxy as shared_proxy
from db.migrate import migrate_database
from codex_proxy.backend import Result
from codex_proxy.errors import UsageLimitExceededError
from codex_proxy.settings import load

NO_TOOLS = "Do not use tools, inspect other files, run commands, or write files."


def _compose_instruction(path: Path, ancestors: tuple[Path, ...] = ()) -> str:
    """Expand includes in trusted instruction files, never in operation data."""
    path = path.resolve()
    if path in ancestors:
        chain = " -> ".join(str(item) for item in (*ancestors, path))
        raise ValueError(f"Cyclic prompt include: {chain}")

    def include(match: re.Match[str]) -> str:
        title, reference = (part.strip() for part in match.groups())
        included = _compose_instruction(ROOT.parent / reference, (*ancestors, path))
        return f"\n{title}:\n{included}\n"

    return re.sub(
        r"\{\{\s*([^{}\r\n]+?)\s*=>\s*([^{}\r\n]+?)\s*\}\}",
        include,
        path.read_text(encoding="utf-8"),
    )


def cli_prompt(
    instruction_path: Path,
    input_text: str,
    input_name: str,
    context_paths: tuple[Path, ...],
    *,
    tool_instructions: str = NO_TOOLS,
) -> str:
    """Materialize an explicit operation request for an isolated CLI agent."""
    sections = [
        "Perform exactly one isolated agent operation.",
        tool_instructions,
        "Return only the JSON object required by the output schema.",
        f"\nINSTRUCTION ({instruction_path.name}):\n"
        + _compose_instruction(instruction_path),
        f"\nINPUT ({input_name}):\n" + input_text,
    ]
    sections.extend(
        f"\nCONTEXT ({path.name}):\n" + path.read_text(encoding="utf-8")
        for path in context_paths
    )
    return "\n".join(sections)


def cli_continuation_prompt(
    input_text: str,
    input_name: str,
    *,
    tool_instructions: str = NO_TOOLS,
) -> str:
    """Materialize the next input for an existing operation target."""
    return "\n".join((
        "Perform exactly one additional operation in the current target.",
        "Keep using the instruction and contexts established for this target.",
        tool_instructions,
        "Return only the JSON object required by the output schema.",
        f"\nINPUT ({input_name}):\n" + input_text,
    ))


def run(
    *,
    run_id: str,
    operation: str,
    target: str,
    instruction_path: Path,
    input_text: str,
    input_name: str,
    context_paths: tuple[Path, ...],
    output_schema: Path,
    db_path: Path = DATA_ROOT / "jobs.sqlite",
    model: str | None = None,
    reasoning_effort: str | None = None,
    thread_id: str | None = None,
    tool_instructions: str = NO_TOOLS,
    cwd: Path | None = None,
    codex_args: tuple[str, ...] = (),
) -> Result:
    """Invoke one CLI instruction and persist only its usage metrics."""
    settings = load(
        model_override=model,
        reasoning_effort_override=reasoning_effort,
    )
    prompt = (
        cli_continuation_prompt(
            input_text,
            input_name,
            tool_instructions=tool_instructions,
        )
        if thread_id
        else cli_prompt(
            instruction_path.resolve(),
            input_text,
            input_name,
            tuple(path.resolve() for path in context_paths),
            tool_instructions=tool_instructions,
        )
    )
    migrate_database(db_path)
    return shared_proxy.run(
        settings=settings,
        prompt=prompt,
        run_id=run_id,
        operation=operation,
        target=target or input_name,
        db_path=db_path,
        logs_dir=DATA_ROOT / "logs" / "codex",
        cwd=cwd if cwd is not None else ROOT,
        output_schema=output_schema.resolve(),
        thread_id=thread_id,
        codex_args=codex_args,
    )


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-id", required=True)
    parser.add_argument("--operation", required=True)
    parser.add_argument("--target", default="")
    parser.add_argument("--instruction", required=True)
    parser.add_argument(
        "--input",
        required=True,
        help="UTF-8 input file, or - to read the operation input from stdin.",
    )
    parser.add_argument("--context", action="append", default=[])
    parser.add_argument("--output-schema", required=True)
    parser.add_argument("--db", default=str(DATA_ROOT / "jobs.sqlite"))
    parser.add_argument("--model")
    parser.add_argument("--reasoning-effort")
    parser.add_argument("--json-result", action="store_true", help="Return a structured transport result.")
    parser.add_argument("--tool-instructions", default=NO_TOOLS)
    parser.add_argument("--cwd", type=Path)
    parser.add_argument("--codex-args-file", type=Path)
    parser.add_argument(
        "--thread-id",
        help="Resume this persisted Codex CLI session for the next target input.",
    )
    args = parser.parse_args()

    if args.input == "-":
        if hasattr(sys.stdin, "reconfigure"):
            sys.stdin.reconfigure(encoding="utf-8", errors="strict")
        input_text = sys.stdin.read()
        input_name = "stdin"
    else:
        input_path = Path(args.input).resolve()
        input_text = input_path.read_text(encoding="utf-8")
        input_name = input_path.name

    try:
        result = run_from_args(args, input_text, input_name)
    except UsageLimitExceededError as error:
        if args.json_result:
            print(json.dumps({"error": error.payload()}))
        else:
            print(str(error), file=sys.stderr)
        raise SystemExit(1)
    if args.json_result:
        response = ({"result": result.final_message} if result.exit_code == 0 else {
            "error": {"code": "codex_error", "message": "\n".join(result.errors).strip()
                      or f"Codex CLI exited with code {result.exit_code}."}
        })
        print(json.dumps(response))
    else:
        if result.final_message:
            print(result.final_message)
        if result.exit_code != 0:
            print("\n".join(result.errors).strip() or
                  f"Codex CLI exited with code {result.exit_code}.", file=sys.stderr)
    raise SystemExit(result.exit_code)


def run_from_args(args, input_text: str, input_name: str) -> Result:
    return run(
        run_id=args.run_id,
        operation=args.operation,
        target=args.target,
        instruction_path=Path(args.instruction),
        input_text=input_text,
        input_name=input_name,
        context_paths=tuple(Path(path) for path in args.context),
        output_schema=Path(args.output_schema),
        db_path=Path(args.db),
        model=args.model,
        reasoning_effort=args.reasoning_effort,
        thread_id=args.thread_id,
        tool_instructions=args.tool_instructions,
        cwd=args.cwd,
        codex_args=tuple(json.loads(args.codex_args_file.read_text(encoding="utf-8")))
        if args.codex_args_file is not None else (),
    )


if __name__ == "__main__":
    main()
