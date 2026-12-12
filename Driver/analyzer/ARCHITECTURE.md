# Analyzer architecture

## Current meaning of `unknown`

The meaning of `unknown` currently depends on the field:

- `remote_type: unknown` in extractor output means the work arrangement is not
  mentioned in the vacancy description. A known header label stored as
  `source_job_texts.collected_workplace` is then substituted before filtering
  and scoring.
- `remote_scope: unknown` means remote work is established but its allowed
  geography is unclear. For office and hybrid vacancies, an empty scope means
  the field is not applicable.
- `relocation: NO` means no relocation opportunity is stated in the vacancy.
- `relocation: unknown` means there are indications of a relocation opportunity,
  but its availability or destination is unclear. A concrete value identifies
  the relocation destination countries or places.

## Human-language requirements

The `languages` list represents mandatory human-language requirements used by
the deterministic Candidate Fit filter. Extraction must ignore optional language
requirements, even when their proficiency level is stated.

This is a temporary limitation: the data and scoring model for representing
optional language requirements and accounting for them in Candidate Fit is not
ready. Until that model is introduced, optional languages must not cause a hard
rejection or affect Candidate Fit.

## Programming-language requirements

`core` captures a skill fundamental to the work, even when the vacancy leaves
it implicit. A C++ Developer role implies C++ proficiency without having to
list it under Requirements. The programming-language filter checks `core`
languages at proficiency rank 3 or higher.

An earlier version filtered on `required`. Employers often allow some latitude
even for explicit requirements: Java 21 experience can still be relevant to
a vacancy listing Java 22+. Candidate Fit therefore leaves `required` gaps to
semantic evaluation.

Extraction can still lose an explicitly accepted alternative to a core language.
The [Cast AI backlog item](BACKLOG.md#preserve-broader-accepted-alternatives-in-core-requirements) tracks this limitation.
