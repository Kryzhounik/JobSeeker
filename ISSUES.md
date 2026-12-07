# Known Issues

## Candidate-fit discrepancy: NAPHORA GAMES GROUP — Senior Backend Engineer

Recorded on 2026-12-07. LinkedIn ID: `4498981172`; application job ID at review:
`3698`. [Source publication](https://www.linkedin.com/jobs/view/4498981172/).
The complete stored readable text is preserved in
[tmp/analyzer-evals/candidates/linkedin-4498981172.txt](tmp/analyzer-evals/candidates/linkedin-4498981172.txt), so this
case does not depend on retaining the application database record.

- Application fit: **68**, reported by the user.
- Chat assessment: **95**, reported by the user.
- Independent assessment in this review: **about 90**, without reading the
  stored fit, using the vacancy text, full `resume.txt`, `resume.ini`, and
  `candidate_context.txt`.

Investigate the input difference before attributing the discrepancy to scoring:
the current application supplies `resume.ini` and optional
`candidate_context.txt`, not the full CV. The full CV describes commercial
BrainShells experience integrating AI models with Java/Spring backend services
and AWS infrastructure. The supplemental context mainly describes AI-assisted
development and the personal JobSeeker project. The vacancy requires production
AI integration; Java is one of the accepted backend-language alternatives.
Large-user-base experience and LiveOps/incident ownership remain less explicit
in the full CV.

This diagnostic example may inform a future dataset addition; it is not a
dataset or an agreed reference score.

## Alternative human-language requirements

The system does not represent OR alternatives for human-language requirements.
LinkedIn vacancy `4483298612` lists Kazakh or Russian as an alternative.

## Collector filter configuration names

The shared Python Collector applies preview and content filters to vacancies
from both LinkedIn and JustJoinIT, but the corresponding configuration files
are named `linkedin_preview_filter.ini` and `linkedin_content_filter.ini`.
Their names no longer reflect the sources and responsibilities they cover.

## Intermittent "Job details were not ready" timeout

The collector intermittently fails to find the Job Details section in the
LinkedIn search-results view and eventually reports `Job details were not
ready` after a timeout. The issue does not reproduce on every run.

On the affected laptop, navigating directly to the full vacancy page makes
the section visible and is being used as a workaround. A monitor-resolution
interaction is suspected, but the cause has not been confirmed.

## Minor: Empty LinkedIn keyword list is accepted

`CollectionSettings.LinkedIn` currently accepts an empty `keywords` list
(e.g. `keywords=`). With ordinary locations, `SearchPlan` creates no searches
and collection may finish as `complete` without checking any vacancies. With
`AccountRemote`, `keywords().getFirst()` fails and collection becomes `blocked`.

An empty query list is invalid user configuration, not a request for an
unfiltered search. Reject it during settings validation with a clear error,
before starting collection. Add a focused regression test when addressing this.

Severity: **Minor**. Deferred; not blocking Issue #4 review.

## ChatEvaluator caches inability-to-evaluate replies as successful evaluations

Confirmed for LinkedIn vacancy `4495084766` (`jobs.id = 3484`):
`job_gpt_evaluations` contains the reply saying the vacancy could not be read
because of HTTP 429 and asking the user to provide its description.

`GptEvaluation.run` saves a completed ChatGPT reply without distinguishing an
actual evaluation from an inability to evaluate. Subsequent calls return that
saved reply without contacting ChatGPT, so the unsuccessful attempt is reused
as a successful cached result.

Distinguish substantive evaluations, including negative recommendations, from
replies that cannot evaluate the vacancy or request its text. The latter must
not count as successful cached evaluations or prevent a new evaluation.
Account for such replies already present in the database when fixing this.

## Programming-language alternatives lost before the post-agent hard filter

Two confirmed vacancies received zero fit for missing Go even though their
requirements explicitly accept candidates with experience in another language:

- `jobs.id = 3301`, LinkedIn `4490301710`, Cast AI,
  **Senior Software Engineer | AI Agents & Cloud Platform (Cast Pilot team)**.
  Source: "Production experience with Go is strongly preferred; candidates
  without Go should demonstrate strong systems programming skills in a
  comparable language."
  Stored technology: `Go`, `core`, `regular`, rank `3`.
  Zero reason: `tech - core programming language missing: Go rank 3`.
- `jobs.id = 3662`, LinkedIn `4489008974`, Pindrop,
  **Senior Software Engineer, Capture (Contract Position)**.
  Source: "Strong proficiency in Go (Golang) or a comparable compiled language,
  with strong Linux/Unix, networking, concurrency, and performance tuning
  fundamentals."
  Stored technology: `Go`, `core`, `advanced`, rank `4`.
  Zero reason: `tech - core programming language missing: Go rank 4`.

In both cases the saved notes acknowledge the accepted alternative, but the
structured technology name contains only Go. The original wording survives
in `job_technologies.raw_value`. The post-agent
`evaluate_core_programming_languages` operation in
`Driver/analyzer/candidate_fit/filter.py` evaluates the structured name,
requirement type, and rank; it does not recover that alternative from the
original wording. Neither vacancy was rejected by the pre-agent content filter.

Preserve accepted programming-language alternatives through fact extraction
and ensure the post-agent hard filter respects them, including open-ended
alternatives such as "a comparable language". Missing the named preferred
language alone must not cause an unconditional zero in these cases. This does
not establish that the candidate meets the alternative or all other vacancy
requirements; those still need evaluation.
