"""JobSeeker defaults for the shared Codex configuration loader."""

from common.paths import PROJECT_ROOT

from Tools.codex_proxy.settings import Settings, load as load_settings


CONFIG_PATH = PROJECT_ROOT / "Driver/codex_proxy/config.ini"


def load(
    *,
    model_override: str | None = None,
    reasoning_effort_override: str | None = None,
) -> Settings:
    return load_settings(
        CONFIG_PATH,
        model_override=model_override,
        reasoning_effort_override=reasoning_effort_override,
    )
