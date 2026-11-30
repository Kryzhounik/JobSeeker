# Codex Proxy

Shared Python transport for Codex CLI. It has no dependency on JobSeeker or
other callers. Import it as `Tools.codex_proxy` with the repository root on
Python's module path.

- `settings.load(config_path, ...)` loads explicit configuration, model,
  reasoning effort and accounting rates.
- `metrics_proxy.run(...)` accepts loaded settings, a prepared prompt, working
  directory, output schema, metrics database and error-log directory. It returns
  `backend.Result` and records usage before reporting a recognized usage limit.
- `codex_cli` handles CLI invocation, continuation, structured output, usage
  extraction and redacted failure diagnostics.
- `metrics.save(...)` calculates invocation deltas, cost and aggregates in the
  caller-prepared SQLite tables `codex_runs`, `codex_invocations` and
  `codex_run_operations`. It does not initialize or migrate application databases.
- `errors` defines the shared usage-limit exception and reset-time parsing.

Callers own configuration, prompt policy, paths and database preparation.
JobSeeker's compatible CLI/JPy adapters and configuration remain in
[`Driver/codex_proxy`](../../Driver/codex_proxy/README.md).

Callers may supply ready `codex_args`; the transport forwards them unchanged
to Codex CLI for both initial and resumed calls. Tool selection, installation,
configuration and tool-use instructions belong to the caller.
