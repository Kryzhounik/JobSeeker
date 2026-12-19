# JavaFX GUI

This is the Maven project for the JavaFX version of Seeker Jobs. It targets
Java 21, uses OpenJFX controls and FXML, and has `jpy` on its classpath for the
shared Python client-data module at `GUI/client_data.py`.

The shared Java/Python boundary and client-data adaptation are described in
[Driver architecture](../../Driver/ARCHITECTURE.md#граница-java-и-python-через-jpy).

`ClientDataContractsTest` checks the client-data
contracts without starting Python, opening windows, or accessing a database.
It runs under JUnit with `mvn test`.
`GptEvaluationTest` and `SpringContextTest` also run there, checking the answer
panel and application context lifecycle without external operations.
The GUI feature, FXML, layout, progress-panel and availability checks also run
under JUnit. `ClientDataTest`, `JobSortRefreshTest` and `UiDataTest` each create
their own SQLite database under a static `@TempDir` in `@BeforeAll`, using the
existing application migrations and deterministic fixture rows. They require
the configured local Python/JPy runtime, but never read the working database.
GUI checks use off-screen Scenes, without showing windows. `FatJarSmoke` remains
a separate check against the packaged artifact.
`UiWindowTest` checks native windows against another temporary database and
is included in the full test run.
Company updates have separate
LinkedIn ID, priority, and blacklist methods, so UI handlers do not choose
Python function names or pass untyped values.

## Run on Windows

Semantic duplicates appear beneath their referenced vacancy, with an indented
arrow on the duplicate title and an italic parent title. Filters select vacancies;
each parent appears once, using its matching row when present or a contextual
copy otherwise. Groups sort by the parent's values, keeping matching duplicates
attached in their existing order. The vacancy count excludes contextual parents.
All rows retain their normal actions.

The Recommendations button beside Batch/Collect runs `DriverApi.checkRecommendations`
in the background using the shared progress panel. Email reading displays accumulated
checked/filtered email counts and unique vacancy URLs, followed by the existing
collection and analysis stages. Mailbox scanning and checkpoint rules are unchanged.

Install JDK 21 and Maven 3.9 or newer. Build the double-click launcher once:

Double-click `build.cmd` to run the build and keep its result visible, or use PowerShell:

```powershell
.\build_launcher.ps1 -JavaHome 'C:\path\to\jdk-21'
```

Then double-click `GUI/SeekerJobs.exe` (one directory above this project). The build generates this
GUI's icon from `pink_panther_transparent_final.ico`, installs the backend Maven
artifacts through `Driver`, then builds the independent GUI project. It creates
the fat `dist/seeker-gui-javafx.jar`, bundling all Java runtime
dependencies instead of loading them from the repository-root `libs/`.
This lets other Java modules be rebuilt while the GUI stays open on Windows.
It checks the database connection through jpy, runs small
GUI feature and FXML checks, and saves the JDK and Maven paths in `java-home.txt`
and `maven-path.txt`. The launcher leaves no console window. Its startup output
and errors go to a separate `logs/launch-*.log` for each run.
Rebuild the launcher after changing its C# source or moving the JDK.
The test run includes native-window checks.
The existing `-UiSmoke` build option reruns `UiWindowTest` explicitly.
The script publishes `GUI/SeekerJobs.exe` from a compiled staging file. When an older
launcher is still running, its executable is retained under `target/` until it
can be removed; no second launcher name is required in the GUI directory.
`SeekerJobs.exe` only launches the last published jar: it does not check sources
or run Maven or PowerShell. After changing Java, Python or shipped resources,
run the separate build script before launching to use those changes. It assembles
the JAR, Python, prompts and schemas under the Git-ignored root `runtime/`, using
the same layout as release packages. Data and active settings remain outside it.

In Config, open Application and press Update application. The download runs in
the background; its status stays in that tab, including errors or an up-to-date
result. After "Ready. Restart the application.", close the application and start
`GUI/SeekerJobs.exe` again. The launcher installs the complete prepared package
before Java starts, replacing only runtime files and the EXE while preserving
editable sources, the database, personal profile and local settings.
No Maven or source checkout is required to download or apply an update.

Each launch then runs its own temporary copy of the completed fat jar. Rebuilds
can run while older instances stay open: the next launch uses the refreshed build,
and existing instances keep the old one until exit. Their copies are deleted
when Java exits. Maven clean keeps the last published jar, and publication
replaces it atomically only after packaging completes. Processes launched before
this change need one normal close to switch to this mechanism. Configuration
remains external; Python modules come from `runtime/`. See [ARCHITECTURE.md](ARCHITECTURE.md).

For development, set `JAVA_HOME`, make sure `mvn.cmd` is on `PATH`, then run:

```powershell
.\run.ps1
```

`run.ps1` also only launches a private copy of the published GUI JAR. To rebuild
the application and launcher from the repository root:

```powershell
.\GUI\JavaFX\build_launcher.ps1
```

`prepare_runtime.ps1` remains the lower-level Java build step. It checks source,
POM and artifact timestamps; `-Force` skips that freshness check. It does not
install the complete runtime by itself. Use `build.cmd` or `build_launcher.ps1`
to assemble and install the runnable application. Neither the EXE nor `run.ps1`
invokes build tools.

JavaFX is not a child or reactor module of `Driver`. It uses normal Maven
dependencies on Driver API, Collector result types, and Tools, and imports their managed
versions from the installed Driver POM. The separate GUI build script installs
backend dependencies before rebuilding the GUI. Maven
downloads the JavaFX platform modules on the first build.
The Python/JNI library paths and database path come from
`Tools/runtime.properties`. The shared raw-output root comes from
`Driver/collector/config/collector.properties`.

`SeekerApplication.init()` creates a plain Spring Context on the launcher
thread and obtains one `DriverApi` from `DriverConfiguration`. It passes the
facade to the controller for Batch, direct Collect, Apply, and GPT Eval.
`stop()` closes the context; a JVM shutdown hook also covers JVM termination.
Data connection initialization still runs in the background. Progress handlers are scoped
to each call. Config has Filters (existing SQLite toggles) and Collection tabs.
Collection edits source selection and both sites' search preferences, including
the ordered LinkedIn query list through the shared add/remove/up/down editor.
The same editor supplies the per-run Collect/Batch confirmation. LinkedIn has
one accepted-vacancy limit across all queries; all queries run per location
before moving to the next location. The JustJoinIT limit remains independent.
Save updates the existing properties files. Collect and Batch open the same editor with freshly
loaded saved values; Confirm uses edits only for that run, and Cancel starts nothing.
Source selection remains in `Driver/collector/config/collector.properties`, and site
preferences remain in `Data/Profile/Driver/collector/`. Each source has its own
accepted-vacancy limit. Mixed collection displays total accepted and each source's
limit while retaining the active source's diagnostic fields.

The main window loads vacancies through the shared data API, displays details,
skills and full text, and supports filters, sorting, copyable text and editable
Fit/Interest. Runs, Companies, Applications, Collected and Config open as separate
windows. Status actions apply to the selected vacancies; Applied creates the
application records and links to them.

Runs displays `collection_runs`, newest first: Run ID, overall status,
stage, start/finish times, accepted count, and stop reason. Selecting a row shows
collection status, collection finish time, and the full message below the table.
The divider between the table and Details can be dragged vertically; the status
bar stays at the bottom of the window.
Refresh reloads the data in the background; Run IDs and details are copyable.
Resume calls `DriverApi.resume(runId, handler)` for the selected run in a
background task. It is disabled without a selection, for running/complete runs,
during a table refresh, and while Collect, Batch, or Resume is executing.
Resume uses the main window's shared top-right progress area with its own badge
and the same snapshot display, completion/error states, and Codex-limit handling
as Batch. Finishing or stopping refreshes the Runs and Collected windows when open.

The main window and Runs share `WindowStatusBar`: status/count text is always
at the bottom right with common padding and styling. Other table windows can
reuse this footer rather than positioning their own count labels.

In the main and Collected Title columns, select text and right-click to add
only that fragment to the title blacklist; right-click without a selection to
add the whole title. The bottom Black titles button opens the active file in
Notepad. Reason code cells show descriptions on hover, and the column header
shows the full code reference. Window sizes, table sorts and the Collected
stage filter are saved in `gui-settings.json`.

Collect runs the selected sources through the direct Java API in the background.
A collapsible panel inside the main window shows Run ID, Stage, Action, the
backend's ordered fields, and Details. Its top-right toolbar toggle shows the
backend's `progress` summary (stage and counters), not the current action, and
expands or minimizes the panel. The usual status text is at the bottom right.
The panel retains the last snapshot on completion or error. Completion changes
only its visual state; the GUI never recalculates or replaces reported counters.
Error details include the failed search or vacancy URL. Card-materialization
errors show the failing card's canonical LinkedIn URL in the same text block.
Collection runs independently of other GUI actions; Collect and Batch are
disabled while either is running. The run ID is sent before browser startup so an interrupted run
can still be identified. Collection does not start the analysis workflow.

Batch runs the complete `DriverApi.processBatch(settings, handler)` workflow in a
background task: collection, agent relevance filtering, job facts, candidate
fit, job interest, and saving. Its operation-scoped handler receives
`ProgressSnapshot`; Orchestrator handles Collector events internally. Collect
and Batch use the same `SnapshotProgressPane`. The backend supplies display-ready
stage/action labels and all metrics, choosing which fields belong to the current
stage. Each snapshot replaces the previous fields in iteration order, removing
absent rows. The GUI neither translates stage codes nor interprets outcomes,
and does not infer Saved from the workflow's processed count. Collection completion alone does not
mark Batch complete. Failures retain the run ID and accumulated counters;
finished/failed panels can be dismissed just like Collect. Batch uses the
direct Driver Java API. Other GUI views remain usable. The Batch button has
a brighter green than Collect.

### Collector connection

Collect calls `DriverApi.collectBatch(settings, handler)` in the GUI JVM using
the confirmed settings. Batch uses the same session facade. These actions do
not launch the CLI. Standalone CLI collection continues loading its defaults from files.
Python stdout redirection belongs only to CLI entry points, not to the direct
library calls.

Collect, Apply, and GPT Eval use the session's shared `DriverApi` inside their
existing background tasks. Construction does not start a browser or Python.
Apply and GPT Eval call the Java API directly,
not a CLI; GPT Eval passes the project root without changing JVM properties.
Database operations remain in `ClientData`.

## Background-process panels

New background-process progress views extend `BackgroundProcessPane`, as
`SnapshotProgressPane` does, and receive the main controller's shared
`backgroundProcesses` area. The base constructor takes a title and field
names and creates the copyable fields, details area, toolbar toggle, and
collapsible panel. All toggles appear at the top right; selecting one panel
collapses the previously selected panel.

Expanded panels can be resized by dragging their left/bottom edges or the
bottom-left corner. The right/top position remains anchored, Details grows
with the panel, and manual dimensions survive minimization within the session.
Panel size is constrained by the main window's available area.

Collect/Batch use `SnapshotProgressPane.update(ProgressSnapshot)` for universal
rendering. `replaceExtraFields(...)` replaces the ordered dynamic rows without
altering the fixed fields. Fixed-form panels may continue to use `setField(...)`.

Subclasses call `beginProcess()`, `setField(...)`, `setDetails(...)`,
`setSummary(...)`, and `setContext(...)` on the JavaFX Application Thread.
`setProcessState(...)` selects `RUNNING` (light green), `FAILED` (red), `WAITING`
(yellow), or `COMPLETED` (green). Finished and failed processes show dismiss
buttons on both the badge and panel. Either button hides both, and starting
the next run shows them again. Only the toolbar badge uses state colors;
the expanded panel keeps the normal application theme. Waiting must be reported explicitly by the
process or its controller; the base view does not guess whether it has hung.
Changing state or minimizing preserves the displayed statistics and details.
Execution remains in the existing background tasks and runner classes.

Visual state and operation completion are separate: `setProcessState(...)`
changes appearance, while `finishProcess(...)` also enables dismissal.
An ordinary WAITING panel is still active. A Codex usage limit stops the
Collect/Batch task and releases its buttons, but leaves a yellow WAITING panel
with the last stage, action, metrics, reason, and retry time when known.
Both dismiss buttons work for that stopped panel. A manual restart resets it;
no automatic retry is scheduled. Limits are identified by
`UsageLimitExceededException`, not by matching error messages.

## Other Actions

Check LinkedIn checks the original vacancy
pages for scored New vacancies and rechecks unavailable/closed records,
sequentially with an anonymous HTTP client. The interval starts at five seconds,
doubles after each 429 (retrying the same vacancy), and halves after ten
consecutive successful checks, between five seconds and two minutes. A 429
after a two-minute pause stops the check. Availability is stored separately
from working statuses: a 404 increments the failure count, three consecutive
404 checks mark the source deleted, and a valid open vacancy resets the count.
Explicitly closed pages are marked closed. Rate limits, authentication pages,
and network errors do not change availability. The Unavailable checkbox shows
closed, unavailable, and deleted records within the selected working statuses;
they are hidden when it is unchecked. It does not select the working status
`Closed`. With no working statuses selected, the result is empty.
Its JSONL log is
`GUI/JavaFX/linkedin_availability_check.log`. The completion/stopped dialog shows
elapsed time, checked/total vacancies, the resulting availability counts,
skipped records, HTTP requests and 429 responses. Response logs include the
final URL and Retry-After; completion logs contain the same run totals.
Refilter uses the existing
`Tools.filter_database` filter implementation through `GUI.client_data` and
`jpy`. Refilter detail previews transitions and applies only checked rows.

GPT Eval keeps the full answer in its shared top-right panel instead of opening
a separate result window. The panel contains the vacancy URL and a copyable,
wrapped answer; exception details appear only on failure. If saving fails after
evaluation, the received answer remains readable alongside the error.

Apply opens the selected vacancy in the shared logged-in browser, starts
application preparation in the background, and leaves the form tab open for
review and manual submission. Apply is disabled for vacancies marked Easy Apply
by the collector. Like GPT Eval, it shows an Apply badge and expandable panel in
the shared top-right progress area. Its panel contains the original URL and the
full result or exception, without separate completion or error dialogs.
Apply runs independently of data operations and disables only its own button
until completion; status changes, availability checks and refilter stay usable.
The badge is light green while preparing, green when
the task returns, and red on an exception; a finished preparation is not a claim
that an application was submitted. Finished panels can be dismissed or resized
like the other background panels. Approved answers can be added to
`Data/Profile/Applier/approved_answers.md`.

Database and network work for these actions runs off the JavaFX Application Thread.
