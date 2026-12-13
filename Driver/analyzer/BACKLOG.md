# Analyzer backlog

## Observations for improvement

Observed in the full evaluation of the proposed extraction prompt:
`2026-12-12_19-37-21`. These are follow-up observations, not implemented changes.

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

