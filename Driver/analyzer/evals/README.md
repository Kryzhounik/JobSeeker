# Analyzer evaluation runner

This runner evaluates extraction, scripted filters and Candidate Fit on an
isolated dataset. Extraction and Candidate Fit use the configured model and
consume tokens. The title relevance filter and browser collection are not run.

The semantic Candidate Fit stage runs with scripted hard filters disabled.
The filter stage tests languages, technologies, remote and relocation separately,
regardless of those switches. Each result includes its reason and comparison with
the available expected filter outcome.
See [evaluation issues](ISSUES.md) for discrepancies found in the first run.

The runner disables those filters in the workspace's dataset-profile copy; it does not
change the dataset files. The first saved run was performed with the filters enabled.

## Prerequisites and dataset

Build the current Orchestrator and its dependencies with the normal Maven
reactor (`mvn -f Driver/pom.xml package`); the runner reuses the existing JAR
and `libs/` and does not rebuild them. Rebuild whenever Java changes so the
binary corresponds to the intended source revision. The configured Python/JPy
runtime and `Tools/runtime.properties` must be usable. No production
`Data/Profile` is needed or read by the evaluation.

The candidate fixture lives in `Profile/` beside `dataset.sql` and is versioned
with the dataset and expected scores. The runner copies only these inputs into
the isolated workspace, using the same paths as the production analyzer:

| Dataset-relative file | Consumer |
| --- | --- |
| `Profile/resume.ini` | Candidate Fit context; candidate language, technology and location facts used by scripted operations |
| `Profile/candidate_context.txt` (optional) | Additional Candidate Fit evidence |
| `Profile/Driver/analyzer/filter.ini` | Scripted Candidate Fit switches; the evaluation disables the four hard filters |
| `Profile/Driver/analyzer/interest.ini` | Job-interest calculation and final save |

These are the current analyzer's inputs. `resume.txt`, the PDF resume, Applier
facts and collector preferences are not consumed by these evaluation stages and
are not copied. The fixture for `linkedin-27` was taken from the supplied
candidate profile. Keep candidate facts stable when comparing runs; a different
candidate profile requires reviewing the reference scores.

Experiment settings remain in `Driver/codex_proxy/config.ini` and
`Driver/analyzer/config/execution.ini`: they select model, reasoning effort,
grouping and parallelism. The language-normalization policy is
`Driver/analyzer/config/language_levels.ini`. Machine-specific Python/JPy paths and authentication remain
local; they are not candidate fixtures.

The dataset is a UTF-8 SQL file applied after the normal schema and migrations.
It must create one collection run and an ordered set of `source_jobs` with
that `collection_run_id`, one source and `RELEVANT` status, with a nonempty
`source_job_texts.readable_text` for each. Insertion order determines the scope
order. IDs must not contain commas, because the existing CLI uses comma-separated
IDs. The single-source restriction follows the existing CLI; multiple sources
must not be split into separate commands, which would change session behavior.
The `datasets/linkedin-27/` dataset contains 25 vacancies. Its
`expected-scores.csv` records the external expected percentages for those
vacancies.

The optional `observed_range` column (for example, `65-80`) records a historical
score range for manual analysis. It does not affect expected scores, metrics or
pass/fail comparisons. [Expected-score rationale](datasets/linkedin-27/expected-scores-rationale.md)
documents the reasons for the scores, historical assessments and input-version
differences, including qualifications on how the ranges should be interpreted.
It is reference material for discrepancy analysis, not input to the Fit agent.

## Run the evaluation

`-extract`, `-fit` and full runs invoke Codex CLI and require network access.
From a network-restricted Codex session, launch them outside the session sandbox
using the normal approval mechanism. Otherwise the CLI may hang while retrying
connections. `-filter` alone does not call the model or require network access.

From the repository root, run the analyzer and calculate its report:

```powershell
python Driver/analyzer/evals/run.py Driver/analyzer/evals/datasets/linkedin-27/dataset.sql
```

With no stage flags, this runs all stages and saves a combined `report.csv`.
The JSON reports retain details for each stage. Use `--k` to select the
underestimation penalty (default: 3).
The dataset must have `Profile/`, `expected-scores.csv` and `expected-facts/`
beside `dataset.sql`. Missing candidate fixture files are an error; the runner
never falls back to a production profile.

Stages can also be selected and combined:

```powershell
$runner = (Resolve-Path Driver/analyzer/evals/run.py).Path
python Driver/analyzer/evals/run.py -extract -filter -id 4490301710
Set-Location <printed-workspace-path>
python $runner -filter
python $runner -fit -result -id 4490301710
```

`-extract` creates and prints a new workspace under
`tmp/analyzer-evals/workspaces/<date-time>/`. It keeps the workspaces of previous
extractions. Run standalone `-filter` and `-fit` from the chosen workspace; they
reuse its extracted JSON, test database, profile and expectations. `-id` selects one dataset
vacancy. Stages run in the order extract, filter, fit. Without `-id`, later
stages use the scope of the previous extraction. Filter expectations are in
`expected-filters.json`; absent expectations are reported as incomplete.

Use `--extract-prompt <file>` and `--fit-prompt <file>` to test alternative
prompts without modifying the application's prompts. Either option can be used
independently, including with a full run:

```powershell
python Driver/analyzer/evals/run.py -full --extract-prompt path/to/extract.md --fit-prompt path/to/fit.md
```

An individual `-fit` can use `--fit-prompt` from the selected workspace; paths
are resolved relative to the current directory. Saved results in `Data/` include
the supplied prompts as `extract-prompt.md` and `fit-prompt.md`.

The default full run and `-full` save full-dataset reports under
`Data/evals/analyzer/<dataset>/<date-time>/`. Other runs save reports under
`tmp/analyzer-evals/results/`; `-result` explicitly saves them under `Data/`,
including runs for one vacancy. Each run
gets its own report directory. The workspace holds intermediate files and logs.
Java must be on `PATH`, or select it with `--java <path>`.

Use `--prepare-only` to check a seed and environment without creating a result
directory or invoking Java/the model.
Do not run multiple commands simultaneously in the same workspace.

## Optional: recalculate a report

```powershell
python Driver/analyzer/evals/report.py Data/evals/analyzer/<dataset>/<evaluation-run-id>
```

This separate command recalculates the saved report without model calls,
and writes `report.csv` and `report.json` in the result directory. The report contains each vacancy's
reference, actual score, signed error and asymmetric loss, plus aggregate
asymmetric MSE, MSE and bias. Underestimates use a coefficient of 3 by default;
`--k` selects another positive coefficient. Incomplete results or mismatched
references are reported explicitly, with no aggregate metrics and exit code 1.
Compare runs using the same dataset, reference scores, profile and coefficient.

For old result folders, use `report.py` from Git revision `0032c14` to recalculate the report.

To compare saved analyzed JSON separately, including from older runs:

```powershell
python Driver/analyzer/evals/facts_report.py --expected path/to/expected-facts --analyzed path/to/analyzed --output path/to/report-directory --score-report path/to/report.json
```

Only fields in each expected JSON are compared. Language entries are compared
without regard to order and without extra fields such as `raw_value`.
For `location` and `remote_scope`, geographic components are separated by comma,
slash, semicolon, pipe, `and` or `or`. Case, whitespace, order and duplicates
are ignored. `location` allows extra actual components; `remote_scope` requires
the same components. Other values are compared exactly.
An expected value of `"*"` excludes that field
from comparison, completeness checks and matching/compared field counts.
A missing analyzed file or a non-ignored field is reported as incomplete.
Pass `--score-report` to create a combined CSV; without it only
the facts JSON is written. No model calls are made during comparison.
