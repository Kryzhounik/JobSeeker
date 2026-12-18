# EasyReasoning Implementation Plan

Deduplication stage 2 is complete: fit reuse within the batch is implemented,
code-reviewed, and accepted by the user after use in a working batch. The next
stage expands matching to saved vacancies gradually by date, starting with a
one-week window. See the [deduplication plan](BACKLOG.md). That first window is
implemented and independently code-reviewed, awaiting user evaluation in a
working batch. Tests were added but not run locally. Wider windows remain
unassigned.

Follow [ARCHITECTURE.md](ARCHITECTURE.md). These are formal review checkpoints:
complete one numbered item, report the changes and verification results, then
stop. Wait for the user's approval before starting the next item. Implementation
and independent review are performed by different agents.

EasyReasoning is a configurable gateway for
inexpensive tasks, with `generate(prompt)` as its stable core API. The checkpoints
below cover the first Ollama backend and vacancy-cleanup use case. Future backend
selection by configuration and Codex support through the shared `Tools`
CodexClient are agreed directions, not current implementation assignments. New
design decisions must preserve that gateway boundary without preemptively
implementing future adapters or duplicating the existing Codex transport.

Item 1 is complete. Item 2 is implemented and has undergone independent review;
final acceptance is pending.
Item 3 is implemented and verified against local Ollama; independent review is
pending. Item 4 is implemented and verified; independent review is pending.
Item 5 is implemented and verified; independent review is pending. The default
trimming switch remains off. Do not start item 6 or later without the user's
explicit go-ahead.
Discussion or documentation updates do not authorize implementation.
The EasyReasoning supervisor coordinates assignments and review; that role alone
is not an implementation assignment. Later items may be reconsidered or never
reached if the corresponding model or task experiment proves impractical. If
self-hosted models are not useful, reassess the gateway's value over direct
shared CodexClient calls; one small-model failure still leaves later experiments
with larger models possible.

1. **Spring Context.** Add the LLM Maven module and plain Spring Context wiring
   to the existing Java application. Verify context initialization and that
   existing workflows remain available. The model client belongs to the next step.

2. **Spring AI client.** Configure `ChatModel` and a simple application service
   for Ollama, with external connection/model settings. Verify the client wiring;
   end-to-end inference follows after the local server is installed. Use the
   [manual configuration](https://docs.spring.io/spring-ai/reference/api/chat/ollama-chat.html)
   path, not Boot auto-configuration.

3. **Local inference and standalone long-lived CLI.** Install native Windows
   Ollama and [`qwen2.5:0.5b`](https://ollama.com/library/qwen2.5:0.5b). Provide a
   standalone text-based CLI for the existing `generate(prompt)` API, independent
   of the GUI and collector. Initialize the LLM Spring context and client once,
   accept repeated text requests, and unload the local model from Ollama memory
   on explicit stop. Verify real responses through this CLI across multiple
   requests in one process and verify unloading on shutdown. This model checks
   integration on the memory-constrained workstation, not final output quality.

4. **EasyReasoning rename and package boundary.** Rename `LLM/` to
   `EasyReasoning/`, the Maven artifact to `com.seeker:easy-reasoning`, and the
   base Java package to `com.seeker.easyreasoning`. Keep the gateway API and CLI
   generic; put all free/self-hosted model code, including Spring AI/Ollama
   settings, calls and unloading, in `com.seeker.easyreasoning.llm`. Update
   dependent-module references, build/config paths and documentation to match.
   Preserve the current API/CLI behavior, repeated requests, UTF-8 and local
   unload-on-stop. Verify the renamed standalone JAR and Java integration.
   Do not implement Codex support or its configuration selector in this item.

5. **Optional boundary trimming.** Expose text-to-text cleanup as an application
   operation over the common `generate(prompt)` gateway, through a programmatic
   API and a matching command in the existing CLI. Keep line numbering, prompting,
   response parsing and source slicing encapsulated in EasyReasoning and
   independent of the selected backend.
   Then connect it immediately after the existing HTML cleaner using an explicit
   switch, disabled by default.
   When enabled, detect boundaries, extract the unchanged source
   fragment, and continue through the existing downstream pipeline. When disabled,
   the existing path must work without Ollama or a model installed. Errors from
   the enabled LLM step must be reported as failures, not silently ignored or
   replaced with the original text. Retain before/after text for experiments
   without redesigning the processing flow for comparison. Verify both enabled
   and disabled paths; do not rewrite the cleaner.

6. **Local experiment on saved cleaned texts.** Take 10–20 existing script-cleaned
   texts from the database and pass each directly to cleanVacancy(text).
   Save one readable file containing input/output pairs, response times, failures
   or unfinished calls and their waiting times. Observe CPU and RAM externally
   during the run. The user will send the file to ChatGPT for quality analysis.
   Do not rerun the collector, repeat integration checks, or investigate/tune
   long generation separately at this checkpoint. Determine further work from
   the run results. Store the report under
   Data/easy-reasoning/experiments/<run-id>/report.md.
   Completed on 2026-10-25 with a corrected sample of 10 inspected vacancy
   descriptions: 7 returned fragments, 1 model-response error, and 2 calls
   did not finish within 120 seconds each. The earlier sample was invalid.
   Returned boundaries were generally unsuitable for useful vacancy trimming.
   See [EXPERIMENTS.md](EXPERIMENTS.md) for the report location and limitations.
   Await user review before proceeding.

7. **Oracle Cloud inference (Ollama deployment option).** Agree on VM resources,
   a larger model and the remote model lifecycle policy separately from the
   local unload-on-stop rule.
   Then provision the inference server using Terraform and OCI CLI, without Docker.
   Verify protected access and a request from the same local Java service after
   changing its configuration. Do not deploy Spring AI or JobSeeker to the VM.

8. **Quality and usefulness.** Compare the existing cleaner's output with the
   additional trimming on the same vacancies. Assess boundary errors, lost
   requirements, preserved wording, token reduction, and latency. Check the effect
   on downstream analysis before recommending normal use; do not enable it by
   default solely because the integration works.

* **Optional ideas for future development and use.** Possible email analysis to
  identify the company and what the message says. This is an idea only, not an
  implementation assignment; do not design its API or expand the topic yet.

* **Optional session/dialogue experiments.** Explore whether explicit dialogues
  improve vacancy trimming: compare independent prompts, fixed verified examples,
  refinement of one vacancy after feedback, and history across related vacancies.
  Assess trimming quality, latency and context/token cost. Preserve independent
  `generate(prompt)` calls and avoid implicit process-wide history. This is an
  optional future experiment, not a current implementation assignment; follow
  the session boundaries described in [ARCHITECTURE.md](ARCHITECTURE.md).
