"""Invoke Codex and record usage in a caller-prepared SQLite database."""

from __future__ import annotations

from datetime import datetime
from pathlib import Path
import time

from Tools.codex_proxy import codex_cli, metrics
from Tools.codex_proxy.backend import Result
from Tools.codex_proxy.errors import usage_limit_error
from Tools.codex_proxy.settings import Settings


def run(
    *,
    settings: Settings,
    prompt: str,
    run_id: str,
    operation: str,
    target: str,
    db_path: Path,
    logs_dir: Path,
    cwd: Path,
    output_schema: Path,
    thread_id: str | None = None,
    codex_args: tuple[str, ...] = (),
) -> Result:
    """Return the CLI result; persist usage before reporting a usage limit."""
    started_at = metrics.now()
    started = time.monotonic()
    result = codex_cli.call(
        config=settings.config,
        prompt=prompt,
        model=settings.model,
        reasoning_effort=settings.reasoning_effort,
        cwd=cwd,
        output_schema=output_schema,
        logs_dir=logs_dir,
        thread_id=thread_id,
        codex_args=codex_args,
    )
    finished_at = metrics.now()
    metrics.save(
        db_path=db_path,
        run_id=run_id,
        operation=operation,
        target=target,
        model=settings.model,
        reasoning_effort=settings.reasoning_effort,
        rates=settings.rates,
        started_at=started_at,
        finished_at=finished_at,
        duration_ms=round((time.monotonic() - started) * 1000),
        result=result,
    )
    if result.exit_code != 0:
        error = usage_limit_error(result.errors, datetime.fromisoformat(finished_at).astimezone())
        if error is not None:
            raise error
    return result
