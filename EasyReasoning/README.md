# EasyReasoning

**Current status:** batch description deduplication is used between collection and
analysis. Optional vacancy trimming remains disabled: available models did not
improve it consistently without losing useful content.

Java gateway to models for inexpensive text and reasoning tasks. Its core API is
`String generate(String prompt)`. The intended configuration selects the backend
and model; callers use the same programmatic API and CLI whichever backend runs
the request.

Only the Ollama backend is implemented today, using Spring AI. It can address a
local or remote Ollama server. A future Codex backend (for example, a light Luna
profile) will reuse `Tools`' shared `com.seeker.codex.CodexClient` and the existing
`Driver/codex_proxy`, which already handle invocation, final results, usage limits
and model/reasoning overrides. The remaining work is connecting that client to
the gateway's prompt and configuration; it is not implemented or assigned yet.
Backend selection is explicit configuration, without automatic routing or
silent fallback.

Vacancy boundary trimming is the first application of this gateway. Its prompt,
line numbering and extraction belong to a task-specific operation over
`generate`, rather than the backend implementation. Email analysis remains only
a possible future application.

If self-hosted models prove unsuitable, the gateway's value over direct shared
CodexClient calls must be reassessed. Failure of the first small model still
leaves room to try larger models later through the same simple boundary.

The module lives in `EasyReasoning/`, with Maven artifact
`com.seeker:easy-reasoning` and base package `com.seeker.easyreasoning`.
`EasyReasoningService` defines the common `generate(prompt)` and resource-close
contract. The CLI and application configuration live alongside that API.
All Spring AI/Ollama settings, calls, and model unloading are implemented in
`com.seeker.easyreasoning.llm`. There is no provider registry or backend selector.

The initial setup uses native Windows Ollama and `qwen2.5:7b`. Hosting Ollama
on Oracle Cloud is a later deployment option to free local RAM; JobSeeker and
the Java gateway remain local.

The Maven artifact `com.seeker:easy-reasoning:1.0-SNAPSHOT` provides
`EasyReasoningConfiguration`,
registered through `DriverConfiguration` in the Java API. It imports the current
`llm.OllamaConfiguration`, which manually constructs Spring AI 2.0.2's Ollama
`ChatModel` and exposes its implementation as `EasyReasoningService`. There is no
Spring Boot auto-configuration or web server. Spring Framework versions remain
managed in `Driver/pom.xml`; the Spring AI BOM is local to `EasyReasoning/pom.xml`.
The parent also aligns `jackson-annotations` to 2.21, shared by Spring AI's
Jackson 3 mapper and the existing Jackson 2.18.3 consumers.

JavaFX creates the context in `SeekerApplication.init()`, obtains `DriverApi`
from it, and closes it in `stop()` (with a JVM shutdown hook as a fallback).
Existing lower-module services and their CLIs do not use that context. The
EasyReasoning CLI creates its own context containing only gateway components.

## Client configuration

Edit `EasyReasoning/easy-reasoning.properties` to change the server address or
model, then restart the application. The file is loaded relative to the project root supplied by the
application, independently of the working directory. No command-line arguments
or Windows environment settings are needed.

```properties
spring.ai.ollama.base-url=http://localhost:11434
spring.ai.ollama.chat.model=qwen2.5:7b
```

If the file or a setting is absent, the defaults below apply. JVM system
properties and environment variables remain optional overrides, in that order
of precedence, above the file. Unreadable or malformed files fail initialization.
No Boot `application.properties` loading is used.

| JVM system property | Environment variable | Default |
| --- | --- | --- |
| `spring.ai.ollama.base-url` | `SPRING_AI_OLLAMA_BASE_URL` | `http://localhost:11434` |
| `spring.ai.ollama.chat.model` | `SPRING_AI_OLLAMA_CHAT_MODEL` | `qwen2.5:7b` |

The core API is `String generate(String prompt)`: send an arbitrary prompt
and receive the model's text response. `EasyReasoningApi` also exposes
`cleanVacancy(text)` and `boolean areDuplicateDescriptions(firstText, secondText)`.
Description comparison encapsulates prompting, generation and strict parsing:
`NO SUBSTANTIVE DIFFERENCES` returns `true`, `SUBSTANTIVE DIFFERENCES` returns
`false`. Only surrounding whitespace is stripped; every other response raises
an exception, and model failures propagate. Calls have no conversation history.
The UTF-8 prompt in `EasyReasoning/prompts/compare-vacancy-descriptions.md` is
read on each comparison, allowing edits without rebuilding. This text-level
method accepts only two texts and has no database access. The agreed boundary
for batch operations is described in
[Architecture](ARCHITECTURE.md#operation-layers-and-batch-ownership).
Batch callers use `easyReasoning.deduplicateBatch(batchId)` to find and mark
similar descriptions within a saved batch and against historical originals
collected in the seven days before that batch started (`collection_runs.started_at`).
The lower date boundary is inclusive; the batch start is exclusive. Historical
samples must have no duplicate link and be `SAVED` with a saved result or
`NONRELEVANT`. They are compared only with current-batch vacancies, never
reprocessed or changed. Normal workflows and Resume use this operation;
completed vacancy checks are persisted and skipped on subsequent calls.
With `off`, it skips new comparisons without changing saved links.
Model errors are reported without stopping batch processing.
New comparisons are enabled with `dedup.mode=qwen` or disabled with `off` in
`EasyReasoning/easy-reasoning.properties`. Its responsibilities and internal
structure are described in [Architecture](ARCHITECTURE.md#operation-layers-and-batch-ownership).

Obtain `com.seeker.easyreasoning.EasyReasoningService` from the existing context
and call `generate(prompt)` off the UI thread. It returns the model's text
unchanged, propagates request errors,
and rejects empty responses. Automatic Spring AI retries are disabled: a failed
request is reported after the first attempt. Context initialization makes no inference requests
and never pulls models, so it works without Ollama installed. Only an explicit
`generate` call starts the local server automatically when needed; model weights must already be installed.

For local inference, generated models remain loaded between operations
(`keep_alive=-1m`). Closing a used Ollama-backed service explicitly unloads the configured
model with an empty Ollama chat request and `keep_alive=0`, including after a
failed generation attempt that may have loaded the model. Spring owns the
service's close lifecycle. The local server is started lazily from
`.tools/ollama/ollama.exe serve`, with readiness checked before inference.
Closing the API also stops the server process if this module started it;
an already running external server remains running. An unused context does not
start or contact Ollama on close. Startup failures include the endpoint and
server diagnostics are saved to `Data/easy-reasoning/ollama.log`.
The CLI also closes the service explicitly so unload failures cause a nonzero
exit rather than a successful stop acknowledgement. This is the local lifecycle
policy of the current Ollama backend, not a requirement that every future
backend manages local model weights. Reconsider it before cloud deployment.

## Optional vacancy cleanup

`VacancyCleaner.cleanVacancy(String text)` identifies one contiguous vacancy
fragment through the common `generate(prompt)` API. `EasyReasoningApi`
owns a standalone Spring context and exposes both `generate` and `cleanVacancy`
for callers that need an initialized gateway. Reuse it across operations and
close it afterwards; callers already owning a Spring context can use its beans.

Set `vacancy.trimming.enabled=true` in `EasyReasoning/easy-reasoning.properties`
to enable cleanup. The default is `false`: the operation returns the original
string without a model request or diagnostic files. The setting belongs to
EasyReasoning. Collector code always invokes cleanup and does not inspect it.
Settings are read when the gateway is created (at CLI startup or collection start).

When enabled, EasyReasoning numbers source lines only in the prompt and asks for
boundaries using the UTF-8 instructions in `EasyReasoning/prompts/clean-vacancy.md`.
Edit that file without rebuilding or restarting: it is read for each nonempty
cleanup call. The numbered source text is appended automatically. When cleanup
is disabled, the prompt file is not read.
The model returns
integer, 1-based inclusive `from_line` and `to_line` boundaries. EasyReasoning validates the
response and slices the original string at the selected lines' character offsets.
Line terminators belonging to the selected lines are retained, including mixed
LF/CRLF/CR, along with the original wording and whitespace. There is no rewriting
or deletion of passages inside the fragment. Empty input needs no inference.
Malformed responses, invalid boundaries, model errors and diagnostic write
failures propagate; there is no fallback to the original text when enabled.
The parser accepts a JSON object or one JSON code block, using only the boundary
fields. Any additional model-generated description is ignored, never used as text.

Each enabled attempt saves a UUID-prefixed `.before.txt` and `.response.txt`;
successful cleanup also saves `.after.txt`, under repository-root `tmp/easy-reasoning/trimming/`.
The files use UTF-8 and preserve source line endings. A failed model request may
leave only the before file. These are local inspection files, ignored by Git.

The Java collector owns one `EasyReasoningApi` per collection and passes
it to `python_bridge.process_html`. Python invokes `cleanVacancy` immediately
after the existing HTML cleaner, then persists and content-filters the selected
text through the existing pipeline. The HTML cleaner is unchanged. Closing the
collector gateway closes EasyReasoning and unloads a used local model. Failed
cleanup follows the collector's existing per-vacancy failure reporting and does
not persist/filter the original readable text instead.

## Standalone CLI

Build from the repository root (Java 21 or later):

```powershell
mvn -f Driver/pom.xml -pl ../EasyReasoning -am package
```

The thin `EasyReasoning/easy-reasoning.jar` uses the copied dependencies in `libs/`. Start it with:

```powershell
java -jar EasyReasoning/easy-reasoning.jar
```

Use Java 21 or later available as `java` on PATH, or invoke `bin/java.exe` from
your JDK directly. The CLI finds the project root from its own JAR location;
the working directory is irrelevant once the JAR path is resolved. An optional
positional project-root argument is available.

One process initializes Spring and the model client once. Enter ordinary text
commands after the readiness message:

```text
generate "Привет, как дела?"
generate Reply with exactly HELLO
clean-vacancy "Navigation
Java Developer
Responsibilities: build Java services.
Footer"
stop
```

The Java CLI explicitly reads and writes UTF-8; it does not depend on a launcher
setting `file.encoding`. Scripts that pipe commands into it must also send UTF-8
bytes. Unquoted words are joined with single spaces; use double quotes to preserve
spacing and tabs. A quoted prompt can span
multiple input lines; finish it with the closing quote:

```text
generate "Первая строка
Вторая строка"
```

Use `\"` for a literal quote and `\\` for a literal backslash.
Multiline input uses LF between lines. For text starting with `-`, put `--`
before the text, for example `generate -- -some text`.

The model's answer is printed as plain text to stdout, followed by a line ending.
Requests are independent, without accumulating chat history. Readiness,
errors and shutdown messages are plain text on stderr. After a command or
request error the process remains available for the next command.
On `stop` or end-of-input, the session returns its last nonzero command code;
later successful commands do not erase an earlier error. Command codes follow
the [shared CLI contract](../Tools/ARCHITECTURE.md). A session without errors
exits 0. Startup and backend shutdown failures exit 1.

`stop` unloads the used model and closes the application, then prints `Stopped.`
on stderr. End-of-input performs the same normal cleanup. Do not
force-kill the process when normal model unloading is required. No success reply
is emitted if unloading fails; the CLI reports the failure on stderr and exits 1.
Stopping before any inference attempt works without an Ollama server.

## Native Windows Ollama

Use the official standalone Windows archive, extracted to `.tools/ollama/`.
This is a native installation without Docker, GUI dependencies, or changes to
the Windows PATH. See [Ollama's Windows instructions](https://docs.ollama.com/windows).
The archive and extracted files are ignored by Git.

Normal API/CLI calls start the local backend automatically. For initial model
installation only, start the backend manually:

```powershell
Start-Process .\.tools\ollama\ollama.exe -ArgumentList 'serve' -WindowStyle Hidden
```

Choose an Ollama model that suits the machine's available resources and install
it once. `qwen2.5:7b` is a tested example, not a required size: it was sufficient
in our deduplication experiments; the smaller models tried performed worse.

```powershell
$model = 'qwen2.5:7b'
$tokenizerRepo = 'Qwen/Qwen2.5-7B-Instruct'
$tokenizers = Join-Path $env:USERPROFILE '.ollama/tokenizers'
$modelDirectory = $model.Replace(':', '-').Replace('/', '_')
$destination = Join-Path $tokenizers $modelDirectory
New-Item -ItemType Directory -Force -Path $destination | Out-Null
& .\.tools\ollama\ollama.exe pull $model
if ($LASTEXITCODE -ne 0) { throw 'Model download failed' }
Invoke-WebRequest "https://huggingface.co/$tokenizerRepo/resolve/main/tokenizer.json" -OutFile (Join-Path $destination 'tokenizer.json')
```

Set `$model` to the chosen tag and `$tokenizerRepo` to its matching tokenizer
repository, then set the same model tag in `spring.ai.ollama.chat.model` in
`easy-reasoning.properties`. For example, `qwen2.5:3b` pairs with
`Qwen/Qwen2.5-3B-Instruct`. Download the tokenizer when installing each model;
neither weights nor tokenizer files belong in Git or the application JAR.

Tokenizers are stored under `$HOME/.ollama/tokenizers`, alongside
Ollama's model storage. Each model gets its own directory: colons in the tag
become hyphens and slashes become underscores, followed by `tokenizer.json`.
Changing the model tag changes the tokenizer file selected by EasyReasoning.
Missing tokenizer files are reported when comparing, with no fallback or runtime
download. Generic `generate`, disabled deduplication and unused APIs do not need
a tokenizer. Comparison currently supports the standard Qwen2.5 tags and chat
template; support for another model family requires its corresponding template.

Model weights use Ollama's default user directory (`$HOME/.ollama/models`).
The Java CLI's `stop` unloads the model and stops its own server process. The
collector closes the API after collection and pending comparisons, including on
failure. Check loaded models with:

```powershell
& .\.tools\ollama\ollama.exe ps
```

## Verification

From the repository root:

```powershell
mvn -f EasyReasoning/pom.xml test
```

Tests cover default wiring without Ollama, file-configured HTTP requests and
unchanged response text using a local stub server, environment variable overrides,
and provider failure propagation. Connection failures and HTTP 503 responses are
checked for prompt failure without automatic retries. CLI tests cover repeated
operations, independent prompts, command/request errors, stop/EOF unloading,
and reporting unload failure. These automated tests do not call a real model.

Java integration verification:

```powershell
mvn -f Driver/pom.xml -pl api -am '-Dtest=VacancyCleanerTest,OllamaConfigurationTest,EasyReasoningCliTest,DriverConfigurationTest,MainTest' '-Dsurefire.failIfNoSpecifiedTests=false' test
```

Experiment observations and historical verification reports are in
[EXPERIMENTS.md](EXPERIMENTS.md). Research tasks are in [PLAN.md](PLAN.md).

Implementation instructions:

- [ARCHITECTURE.md](ARCHITECTURE.md): agreed decisions and integration context.
- [PLAN.md](PLAN.md): staged implementation and review checkpoints.
- [EXPERIMENTS.md](EXPERIMENTS.md): observations and historical verification reports.
