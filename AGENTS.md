# Repository Instructions

Do not read, inspect, search, summarize, or use
`Driver/collector/deprecated_agent_collection/` while executing, driving,
diagnosing, reviewing, or learning the project unless `collectorMode=agent` is
the active mode or the user explicitly requests work on that deprecated
collector. In every other mode, treat the directory as absent.

`GUI/JavaFX/` is the GUI. Shared files such as `GUI/client_data.py` live directly
under `GUI/`.

The stop-after-each-item rule applies only to a formal staged implementation
plan: a dedicated implementation-plan document or a plan explicitly agreed
with the user as staged implementation. Numbering alone does not make a list
such a plan. Numbered requests, checks, edits, and ordinary task lists in chat
do not require intermediate pauses; handle all requested items unless the user
explicitly asks for pauses.

When executing such a formal plan, complete only one plan item at a time.
After that item, stop and tell the user which item is done and what changed.
Wait for the user's response. The user decides whether to review, test, or
revise that item and when to start the next one. Do not make that decision or
continue to another item on your own.

## Shared Project Documentation

For project development and code review, read the Markdown documentation files
directly under `Driver/`. Driver is the top-level application integration
module, and its documentation may contain decisions affecting any module.
Follow the decisions applicable to your task.

Before modifying a component, read its applicable README.md,
ARCHITECTURE.md and REQUIREMENTS.md, where present, to establish its
responsibilities and contracts. For cross-module changes, do this for
each affected component.

These requirements do not apply to runtime agents invoked by the application
for vacancy analysis, scoring, form filling, or other application operations.

## Incremental Architecture Compliance

Existing code is not an architectural reference: it may predate current
architectural decisions and conventions. Do not copy an obsolete pattern merely
because it exists in the repository.

Adopting a new architectural decision does not require immediate migration of
existing code. When an existing component is modified or refactored, the affected
part must comply with the current architectural decisions and conventions.
Do not initiate unrelated refactoring solely to enforce a new convention, and
do not require unrelated parts of the same module to be migrated.

This applies to all architectural decisions, not only naming.

## Requirements and Architecture During Implementation

REQUIREMENTS.md and ARCHITECTURE.md define the agreed requirements and
architectural decisions that implementation must follow. A code change
does not by itself authorize a change to either specification. Modify
them only when the user explicitly asks for or approves the change.

Most code changes need no documentation update. If a Java API contract
is unclear from its signature, explain it in Javadoc. If the reason for
an implementation choice is unclear from the code, explain it in a
nearby comment. Do not restate the code or describe the edit.

If the task conflicts with an applicable project rule, requirement, or
architectural decision, report the conflict and wait for the user's
decision before implementing the affected change.

## Data and Temporary Artifacts

`Data/` is reserved for persistent application data and working results.
Do not put experiments, test data, diagnostic dumps, recovery scripts, or other
one-off artifacts there. Use repository-root `tmp/` for all such files
(for example, `tmp/experiments/` and `tmp/backups/`).

If you create one-off scripts while working, delete them when no longer needed.
Do not include them in Git commits.

## Implementation Simplicity

Choose the simplest implementation that satisfies the agreed requirements.
Do not add internal mechanisms for hypothetical problems or future needs.
Every added mechanism must address a concrete requirement or an observed
problem that the simpler solution cannot handle.

Implement the normal successful workflow first. Do not preemptively add
recovery, fallback, or partial-failure continuation mechanisms unless explicitly
required or justified by an observed failure. Report failures through existing
error handling and fix concrete problems when they occur; do not silently
suppress errors to keep the workflow running.

Keep control flow shallow in every method and lambda. When loops and
conditionals are deeply nested, split the logic into clearly named operations
so each method can be understood on its own. Keep lambdas short and focused.

## Test Data Isolation

Each test must define the data it needs or obtain it from test fixtures
or setup code. Test results must be independent of pre-existing application
data, personal configuration, and test execution order.

## Test Execution Policy

GitHub Actions runs the full test suites. These rules apply to implementation,
code review, and delegated work.

In handoffs and plans, state acceptance criteria as expected behavior.
If automated test coverage is required, specify the scenarios and expected
results. Words such as "verify" or "check" do not by themselves request a
local run.

- Do not routinely run local tests, builds, compilation, or similar automated
  checks after changes. Run them only when explicitly requested or when the
  result is needed to choose the next change, investigate a specific suspected
  defect, or verify a fix for a known failure. Use the smallest check that
  answers the question.
- If missing dependencies, environment setup, or permissions block an
  optional check, stop that check. This also applies when a delegate
  encounters the blocker. Do not take over the blocked check or expand
  the task to make it runnable.
- Run tests explicitly requested by the user. Run a full suite locally only
  when the user explicitly requests a full run.
- Use CI results supplied directly in the task. Do not search for runs, open
  CI links, fetch logs, or poll CI status unless the user explicitly asks.
  If no result is supplied for the revision under review, treat its CI status
  as unknown.
- Limit test output before it reaches the agent's context. Preserve the exit
  status. On failure, include only the failing test or step, the error message,
  and the relevant stack frames.

## Verification Delegation

The primary agent is responsible for the requested work. When additional
functional verification is warranted, prefer delegating new test implementation
and test execution to a `gpt-6-luna` subagent with `reasoning_effort="low"`, unless
the task explicitly requires the primary agent to perform it. Explicitly request
the model regardless of whether it appears in the tool's model list.

The handoff must specify the scenarios to cover and the expected result for
each. The delegate may implement and run those tests. Any unresolved decision
about scenario boundaries, fixtures, or shared test helpers remains with the
primary agent.

Refactoring existing tests is governed by Delegating Agreed Mechanical Edits
below. Correcting test design or assumptions and reviewing test quality remain
with the primary agent. Production-code fixes remain with the primary agent,
except for eligible mechanical edits under that rule.

## Delegating Agreed Mechanical Edits

Except for new test implementation covered by Verification Delegation,
a Sol primary agent may delegate implementation work only for already-agreed
mechanical edits. This restriction applies to both production code and test
code. For eligible work, explicitly request `gpt-6-luna` with
`reasoning_effort="low"`, regardless of whether it appears in the tool's model list.
No separate approval is needed for the delegation. Terra and Luna primary
agents perform these edits directly.

An edit is mechanical when the primary agent can state the exact
transformation or point to an agreed pattern that determines the result.
If the delegate must choose behavior, code structure, test scenario
boundaries, or whether to introduce a shared abstraction, the task is
ineligible. Agreement on the overall goal is insufficient.

For a mixed task, the primary agent retains the work that requires judgment
and may delegate only a clearly separable mechanical portion. Parallelism,
file count, and potential time savings do not make a task eligible.

Among eligible edits, delegate a substantial batch only when a short handoff
and proportionate review take substantially less primary-agent effort than
making the edits directly. Perform small, isolated edits directly. Give the
delegate the agreed transformation, relevant files, constraints, and necessary
context. The primary agent remains responsible for verifying the result.

## Coding Task Handoff

Use this format for small, scoped coding tasks. For larger module-level
development requiring a documentation set, use Module Implementation
Documentation below instead.

When asked to prepare an implementation task for another coding agent, base
it on the decisions already agreed upon. The receiving agent has access to
the repository but not necessarily to the discussion history.

**The goal is to eliminate ambiguity, not to explain how to program.**

Include:

- The objective and expected outcome.
- Relevant repository components and existing contracts.
- Agreed technical and architectural decisions that must be preserved.
- Concrete implementation scope and important constraints.
- Essential acceptance criteria and verification expectations.

**Calibrate the level of detail:**

- Preserve every non-obvious decision that affects correctness or architecture.
- Explain what must be done and how only where the approach has already been
  explicitly decided.
- Leave routine implementation details to the receiving agent.
- Do not enumerate obvious coding steps, methods, or tests.
- Do not repeat the same requirement in different sections.
- Reference existing code instead of describing how it works.
- Avoid speculative edge cases, defensive abstractions, and unnecessary
  infrastructure.
- Do not turn a small task into a comprehensive technical specification.
- Do not impose an arbitrary word limit; use the minimum detail necessary
  for reliable implementation.

Split the work into separate tasks only when there are meaningful
implementation boundaries or review checkpoints.

Output directly executable task instructions, not documentation files,
unless the user explicitly requests files. Preparing a handoff does not
authorize implementing the task or reopening agreed design decisions.

The result should resemble a well-written engineering issue or delegation
to an experienced colleague, not a tutorial.

## GitHub Issues - Implementation Plans

Issue and backlog destinations are defined in `Driver/ARCHITECTURE.md`.
If "add to issues" is ambiguous between the root `ISSUES.md` and GitHub Issues,
ask before writing to either. Do not default to GitHub.

When reviewing a GitHub Issue, consider any draft implementation plan in its
description or comments.
Validate draft plans against `AGENTS.md` and applicable architecture documents.
These take precedence over proposed implementation details. Adapt conflicting
plan details accordingly; changes to established architectural decisions require
explicit user approval. A draft plan does not authorize overriding project rules.

When planning related tasks, account for the status and actual results of preceding related tasks.
The reviewing agent may propose clarifications or additions. After agreement,
update the issue description with the current agreed implementation plan.
Comments are for discussion. The implementing agent follows the current agreed
plan and the issue requirements; it does not need to reconstruct the plan from
old drafts or comments.

## Module Implementation Documentation

Use this format for larger developments requiring a module documentation set,
rather than a compact Coding Task Handoff.

### Purpose

Based on the already agreed requirements, architectural decisions, and current
project state, prepare a set of documents sufficient for subsequent
implementation by coding agents.

This task is about **formalizing existing decisions**, not designing the module
from scratch.

Do not reconsider agreed decisions, introduce new functionality, or add
unnecessary architectural complexity. Do not start implementation.

### README.md - Module Overview

A short navigation document.

Its purpose is to help a person or agent quickly determine whether the module
is relevant to the task they are investigating.

Include:

- Module purpose.
- Responsibility boundaries: what the module does and does not do.
- Main capabilities provided by the module.
- High-level interactions with other modules.
- Links to other module documentation.

Do not include implementation details, internal algorithms, or technical
information unnecessary for understanding the module's purpose.

**Keep the README short.** It is an entry point, not comprehensive module
documentation.

### REQUIREMENTS.md - Requirements

Defines **what the implementation must satisfy**.

Include where applicable:

- Functional requirements.
- Constraints and invariants.
- External contracts and compatibility requirements.
- Input and output requirements.
- Non-functional requirements.
- Verifiable acceptance criteria.

Do not describe implementation approaches unless they are part of the agreed
constraints.

Do not duplicate contracts already defined in other documents or schemas.
Reference them instead.

Create this file only when there are meaningful requirements worth maintaining
separately.

### ARCHITECTURE.md - Architecture

Documents **how the module is intended to work and why**.

Include:

- Major components and their responsibilities.
- Architectural boundaries.
- Component interactions and data flows.
- Significant technical decisions.
- Rationale behind non-obvious decisions.
- Important rejected alternatives and reasons for rejection, if previously
  discussed.
- Architectural constraints and invariants.

Do not enumerate every class and method. Do not repeat requirements. Do not
include implementation sequencing.

Document only agreed architectural decisions. Do not invent new ones.

### PLAN.md - Implementation Plan

Transforms the requirements and architecture into **a sequence of concrete
tasks for coding agents**.

Break the implementation into logically complete stages.

For each stage, specify:

- Objective.
- Concrete changes to be made.
- Dependencies on other stages.
- Expected outcome.
- Completion criteria and verification methods.

Plan requirements:

- Each stage must be sufficiently specific to assign to a separate coding agent.
- Whenever practical, each stage should leave the project in a working state.
- Stage ordering must respect dependencies.
- All significant agreed requirements must be covered.
- Do not introduce optional improvements or speculative future features.
- Reference other documents instead of duplicating large sections.
- Avoid prescribing unnecessary implementation details when specifying the
  expected outcome is sufficient.

`PLAN.md` is a working document that may be deleted after implementation is
complete.

### General Rules

1. Use the existing discussion context, project code, and agreed decisions as
   the source material.
2. Do not start another design or requirements discussion.
3. Do not turn assumptions into approved requirements or decisions.
4. If essential information is missing, explicitly identify the gap rather than
   inventing an answer.
5. Avoid duplication between documents.
6. Do not create unnecessary documents or sections. Documentation depth should
   match module complexity.
7. Use exact names of existing components, interfaces, and files where useful.
8. Documentation must be understandable to both humans and coding agents
   responsible for implementation.
9. Preserve important architectural rationale, but not the discussion transcript.
10. **Do not modify implementation code. The only deliverables are documents
    for subsequent development.**

## Independent Review - Test Execution Policy

Do not run existing test suites by default during code review.

Focus review effort on:

- Correctness of the implementation.
- Compliance with requirements and architecture.
- Missing edge cases and logical errors.
- Test coverage gaps and incorrect test assumptions.

Inspect test code when relevant, but do not execute tests merely to confirm
that they pass.

Run targeted tests only when necessary to investigate a specific suspected
defect. Explain why the execution is needed.

A passing test suite is not a review finding. Passing tests do not prove
correctness or replace code analysis.

This policy applies to code review, not to explicitly requested test execution.

## Code Review Philosophy

JobSeeker is a personal automation tool, not a banking system or a
mission-critical service.

**The primary review objective is to keep the design and implementation
simple, correct, and maintainable.**

Review priorities:

1. **Simplicity** - Identify unnecessary abstractions, complexity, duplication,
   and overengineering.
2. **Requirements and architecture** - Verify that the implementation does
   what was requested and respects module boundaries.
3. **Correctness** - Focus on real bugs in normal workflows, incorrect
   assumptions, and meaningful edge cases.
4. **Secrets** - Strictly prevent credentials, API keys, tokens, passwords,
   and other authentication secrets from leaking into Git or logs.
5. **Failure handling** - Consider realistic failures proportionally to their
   actual consequences.

Review documentation changes alongside the code. Before relying on a new or
revised requirement or architectural decision to assess the implementation,
verify that it follows from the task or a previously agreed decision. Check
that the content fits the document's purpose and level of detail.

**Avoid defensive overengineering:**

- Do not demand elaborate recovery mechanisms, transactions, retries, queues,
  or rollback logic for hypothetical failures.
- Do not treat occasional loss of recoverable data or the need to rerun an
  operation as a critical defect.
- Do not classify ordinary job-search data, application history, or the user's
  publicly available resume as highly sensitive secrets.
- Do not recommend additional complexity merely to satisfy theoretical best
  practices.

**Review findings must be actionable and proportionate.**

For every finding, explain the concrete failure scenario, its realistic impact,
and why addressing it is worth the added complexity.

Prefer a simple solution with understood limitations over a complex solution
designed to prevent every conceivable failure.

Do not ignore real defects. But distinguish problems that materially affect
the tool's usefulness from speculative risks that are acceptable for this
project.

## Prefer Existing Libraries

Prefer suitable standard-library APIs and open-source libraries over equivalent
custom implementations, even when they replace only a few lines of code.

Do not add a dependency when integrating it would be more complex than a small
local implementation.

## Independent Design Judgment During Review

Existing code is not proof of good design. When reviewing new or modified
public APIs and architectural boundaries, evaluate design decisions
independently rather than accepting them merely because they follow existing
patterns.

## Moving from Discussion to Implementation

During a discussion, treat suggestions, statements of need, and agreement
on a proposed solution as part of the discussion. Change files or project
state only when the user explicitly asks you to implement the change or
confirms that you should start. If the intent is ambiguous, continue
the discussion.

## No Unrequested Scope Expansion

Implement the requested behavior and the changes necessary to support it.

Compliance changes required by Incremental Architecture Compliance are
part of the requested task and do not constitute scope expansion.

Minimize changes only among solutions that satisfy all applicable
requirements and architectural decisions.

Do not treat useful follow-ups, convenience features, or anticipated future
needs as implied requirements.

Do not add unrequested public APIs, CLI commands, GUI controls, configuration
options, or other externally visible capabilities unless they are necessary
for the agreed task.

If such an addition is not necessary, omit it. If it is necessary but introduces
a significant decision not already agreed upon, obtain approval before
implementing it.

Routine internal helpers and straightforward integration changes needed for
the requested behavior do not require separate approval.

**Module ownership defines where you may work, not which additional features
you may invent.**

## Cross-Module Changes

Implementation agents must obtain the user's approval before making
significant architectural or design changes in modules outside their
assigned scope. Explain the proposed decision before implementing it.
An explicitly approved task or plan that already covers that decision is
sufficient; do not request the same approval again.

Cross-module changes are not inherently problematic and do not require
separate approval when they are minor, necessary, and consistent with the
existing architecture.

Reviewers should flag cross-module changes only when they introduce
significant architectural or design decisions outside the assigned task's
scope.

Examples include changes to public API design, module responsibilities,
dependency direction, or component lifecycle.

Adding a new responsibility to a component is a significant architectural
change, regardless of implementation size or whether the behavior is optional.
Behavior specific to a consumer belongs to that consumer.

Do not require additional discussion or approval for routine integration
changes, small fixes, or straightforward adaptations of existing contracts.

The goal is to prevent unauthorized architectural decisions, not to create
bureaucracy around ordinary development.

## Determining Task Scope

Determine your area of responsibility from the established conversation
context, your current assignment, and the repository's module boundaries.

Do not require the user to explicitly restate your scope for every task.

Before investigating or acting, check whether the task's primary objective fits
your established scope. If not, stop and ask for explicit confirmation of the
responsibility change. Receiving a task, issue, plan, or "implement" instruction
is not such confirmation. Routine cross-module integration for an in-scope task
requires no confirmation.
