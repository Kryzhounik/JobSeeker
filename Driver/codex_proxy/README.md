# Codex Proxy

This directory contains JobSeeker's configuration, prompt composition and
CLI/JPy adapters. Its existing entry point is `metrics_proxy.py`.
The reusable transport, configuration loader, error/limit handling and usage
accounting live in [`Tools/codex_proxy`](../../Tools/codex_proxy/README.md).
JobSeeker prepares its database and supplies settings, working directory,
database path and diagnostics directory to the shared proxy.

The proxy boundary is transport-only:

- accept an explicit instruction, input, contexts, and output schema;
- invoke Codex CLI and return its final response;
- record CLI usage metrics in SQLite.

`config.ini` contains the CLI model and reasoning defaults, session and sandbox
settings, and model rates used for usage metrics.

`lean_context = true` strips the generic coding-agent context for proxy calls.
It uses the shared proxy's short `transport_instructions.md` as the model's base instructions,
omits automatic skills, project instructions and collaboration/permissions/app
instruction blocks, and disables unused native tools. Runtime sandbox and MCP
approval settings still apply. The small environment context, including the
current date and timezone, is retained.

Caller instructions, input, context files and output schema are passed as
before, as are model, reasoning effort and session continuation.
Caller-configured MCP tools remain available. The overrides apply
only to this CLI invocation; no global Codex configuration is changed. Set
`lean_context = false` to restore the previous CLI context for comparison or
rollback. These settings were verified with Codex CLI 0.159.2; their definitions
are in the [official configuration schema](https://developers.openai.com/codex/config-schema.json).

The proxy must never choose analyzer operations or contain vacancy logic. It
must not interpret, merge, or persist analyzed/scored JSON; run filters or
scoring; update vacancy lifecycle state; or save jobs. Those responsibilities
belong to the caller that owns the operation.

## Prompt composition

Trusted instruction files can include shared prompt fragments using
repository-root-relative paths:

```text
{{technology levels => Driver/contracts/technology_levels.md}}
```

`cli_prompt()` recursively replaces these directives with the referenced UTF-8
file contents, prefixed by the directive's title. Only trusted prompt files
should be included. Missing files and cyclic includes fail prompt assembly
before the model is called. Reusing a fragment in separate branches is allowed.
Operation input and context data files are appended unchanged; directives in
vacancy text or candidate data are never expanded. Continued sessions retain
the instruction composed on their initial turn.

CLI usage:

```text
python codex_proxy/metrics_proxy.py
  --run-id <run-id>
  --operation <operation>
  --target <target>
  --instruction <instruction-file>
  --input <input-file-or->          # - reads UTF-8 input from stdin
  --context <context-file>          # repeat when needed
  --output-schema <schema-file>
  --thread-id <persisted-thread-id> # omit for the first target input
  --model <model>                   # optional operation override
  --reasoning-effort <effort>       # optional operation override
  --tool-instructions <text>       # caller-supplied tool-use instructions
  --cwd <directory>               # optional working-directory override
  --codex-args-file <file>         # UTF-8 JSON array of ready Codex CLI arguments
```

If either optional override is omitted, that value comes from `config.ini`.
Overrides apply only to the current invocation and do not change the file.
Tools are prohibited by default. A caller that needs tools supplies its own
`tool_instructions`, ready `codex_args` and, when needed, `cwd`. The proxy does
not choose tools or construct MCP-server configurations. The optional
`--codex-args-file` contains the complete argument array as UTF-8 JSON, for example
`["--config", "mcp_servers.example={command=\"example-tool\"}"]`. Only the file path
crosses the caller's process-command boundary, preserving nested quotes on Windows.
Browser-tool installation and configuration belong to [Applier](../../Applier/README.md).

The command writes the final agent response to stdout. It stores only transport
usage metrics in SQLite.

Java callers use `com.seeker.codex.CodexClient` from `Tools` for both JPy agent
operations and Python-process calls. The JPy call boundary and structured
usage-limit propagation are described in
[Driver architecture](../ARCHITECTURE.md#граница-java-и-python-через-jpy).

Failed CLI invocations preserve their full stdout/stderr (with credentials
redacted) under `Data/logs/codex/<timestamp-id>/stdout.log` and `stderr.log`.
The error and existing `codex_invocations.error_message` include the directory
path. Successful calls do not create these files. CLI diagnostics are enabled
only for the child process through `RUST_LOG=warn,codex_api=debug,codex_core::client=debug`;
HTTP details, request IDs and retry headers are available when the CLI emits them.
Debug stderr is kept out of ordinary error messages. The proxy does not separately
dump prompts or the environment, add retries, or change model/session settings.
See the [official diagnostics documentation](https://learn.chatgpt.com/docs/config-file/environment-variables).

`--json-result` provides a structured result/error response for process callers. Normal CLI
output stays unchanged when that flag is absent. Limit recognition and reset
time parsing are centralized in `errors.py`; Java callers never parse CLI text.
Time-only reset messages use the CLI process's local timezone and the next
occurrence of that time. Unrecognized formats leave the reset time unset.

In `codex_invocations`, the token columns, `weighted_tokens`, and
`estimated_credits` record usage for that invocation only and can be summed
directly by operation, model, target, or date. The `cumulative_*_tokens` columns
retain the original CLI session counters used to calculate each invocation's
usage. Zero-usage failures do not reset the baseline for a resumed session.
`codex_runs` and `codex_run_operations` contain sums and averages of these
per-invocation values for the whole run and for each operation within the run.

CLI sessions are persisted because `config.ini` sets `ephemeral = false`.
The first target input omits `--thread-id`; the programmatic `run(...)` result
contains the new thread ID. A caller that owns a continued target passes that
ID on every later input. The proxy then uses `codex exec resume`; it sends the
instruction and static contexts only on the first turn and sends only the new
input on continued turns. Target grouping, thread lifetime, result validation,
and persistence remain caller responsibilities.
