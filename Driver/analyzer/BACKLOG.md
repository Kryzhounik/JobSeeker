# Analyzer backlog

## Observations for improvement

Observed in the full evaluation of the proposed extraction prompt:
`2026-12-12_19-37-21`. These are follow-up observations, not implemented changes.

### Retain explicitly listed project-stack technologies

Emerging Travel Group (`4486442166`): Kafka Connect, Debezium, Iceberg, Trino and
Kubernetes disappeared from extraction, while the four main requirements stayed
unchanged. Fit rose from 79 to 89 because the missing supporting-tool matches no
longer affected the score.

Keep explicitly listed project-stack technologies even when prior experience is
not mandatory. Review their importance, using `desired` or `nice_to_have` where
appropriate, rather than deleting them. Address this separately from the Cast AI
accepted-experience case.

### Reserve core for the role-defining technical specialization

Ajaib (`4489100157`): extraction expanded from one core item to three:
Production backend engineering, Backend programming and API design. Check for
overlap between broad capabilities and their constituent skills so they do not
receive duplicated core weight.

API design should be core when API or integration development defines the role
as a whole. In a general backend role, an API-design responsibility should not
automatically become core; an explicit requirement can remain `required`.
Apply the same reasoning to other specializations, such as database engineering.
Judge the actual work, with the title serving only as supporting context.

In the same case, API proficiency also rose from rank 3 to 4. Assess that change
separately from the change in requirement importance.

### Keep nontechnical expectations out of technical Candidate Fit

DraftKings (`4489588677`): mentoring appeared in `notes`, and Fit counted it as an
unsupported requirement. Treat this as a separate source of scoring noise.
The intended improvement is to exclude nontechnical requirements from the
technical fit score; defer it rather than mixing it into the current extraction
classification changes.

## Optional human-language requirements in Candidate Fit

Priority: Minor.

Add representation of optional human-language requirements and account for them
in Candidate Fit. Distinguish them from mandatory requirements so they cannot
cause a hard rejection. Until the data and scoring model is ready, ignore these
optional requirements as described in [architecture](ARCHITECTURE.md).

## Preserve broader accepted alternatives in core requirements

Priority: High.

Case: internal vacancy ID `3301`, LinkedIn ID `4490301710`, Cast AI,
Senior Software Engineer | AI Agents & Cloud Platform (Cast Pilot team).
[Stored vacancy text](../../tmp/analyzer-cases/3301-4490301710/readable.txt)
is a local regression fixture, not a workflow input; `tmp/` is not tracked in Git.

Problem: the vacancy strongly prefers production Go experience but explicitly
accepts strong systems programming skills in a comparable language. Extraction
retained that alternative in notes/raw text but emitted only `Go`, `core`,
`regular / 3`. The deterministic filter therefore rejected the candidate before
semantic evaluation could consider the accepted substitute.

The prompt keeps the actual implementation stack core, but restricts OR groups
to peers at the same abstraction level and separately instructs decomposition
of a named technology and a broader accepted capability. These rules do not
consistently preserve an admission alternative alongside a core target stack.

Solution: reconcile these instructions so an explicitly accepted substitute
can remain in the same core requirement as an OR alternative, including a
broader capability: `Go / systems programming in a comparable language`.
Do not restrict OR to peers when the employer explicitly accepts the broader
alternative, or leave the substitute only in notes. The current mixed-alternative
filter already defers such a group to semantic evaluation; no new OR engine or
blanket weakening of core-language checks is needed for this case.

Verify that this case reaches semantic evaluation without a hard Go rejection,
that the evaluator assesses the actual substitute rather than assuming any
programming language suffices, and that an unconditional core Go requirement
still fails the existing strict check when the candidate lacks its level.

## Dependency-aware candidate-fit aggregation

- Replace the flat weighted average of extracted rows with an evaluation of the
  candidate's ability to perform the role's actual work.
- Identify independent requirements, true alternatives, jointly necessary
  components, prerequisites, consequences, and overlapping requirements before
  calculating the final score.
- Treat explicit required requirements as genuinely required. Partial coverage
  of one jointly necessary component must not compensate for another missing
  component.
- Do not count derived or overlapping requirements as separate positive votes.
  A missing prerequisite must also reduce coverage of the responsibilities that
  depend on it; those responsibilities cannot compensate for that missing
  prerequisite.
- Make the final score follow coverage of the role's central capability rather
  than the percentage of vacancy bullets with any adjacent evidence.

