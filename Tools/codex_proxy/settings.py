"""Codex proxy settings."""

from __future__ import annotations

from configparser import ConfigParser
from pathlib import Path
from typing import NamedTuple


class Settings(NamedTuple):
    config: ConfigParser
    model: str
    reasoning_effort: str
    rates: tuple[float, float, float]


def load(
    config_path: Path,
    *,
    model_override: str | None = None,
    reasoning_effort_override: str | None = None,
) -> Settings:
    config = ConfigParser()
    if not config.read(config_path, encoding="utf-8"):
        raise RuntimeError(f"Missing Codex proxy config: {config_path}")

    model = (model_override or config.get("proxy", "model")).strip()
    reasoning_effort = (
        reasoning_effort_override
        or config.get("proxy", "reasoning_effort")
    ).strip()
    if not model:
        raise RuntimeError("Missing Codex proxy model.")
    if not reasoning_effort:
        raise RuntimeError("Missing Codex proxy reasoning_effort.")

    section = f"model:{model}"
    if not config.has_section(section):
        raise RuntimeError(f"Missing rate config for model: {model}")
    rates = (
        config.getfloat(section, "input_credit_rate"),
        config.getfloat(section, "cached_input_credit_rate"),
        config.getfloat(section, "output_credit_rate"),
    )
    if rates[0] <= 0 or rates[1] < 0 or rates[2] < 0:
        raise RuntimeError(f"Invalid rate config for model: {model}")
    return Settings(config, model, reasoning_effort, rates)
