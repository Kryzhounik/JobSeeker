# JavaFX GUI Architecture

## Driver Lifecycle

One `DriverApi` belongs to a GUI session. It is constructed on the connection
worker, then reused for Batch, direct Collect, Apply, and GPT Eval. Each call
receives its own progress handler; the facade does not retain UI callbacks.
Collect and Batch use typed direct calls with the settings confirmed for that run.

`CollectionSettingsPane` is shared by Config and the modal run confirmation.
`CollectionSettingsLoader` owns fresh property loading and saving outside the
FX thread; the view only edits typed settings and uses their validation.
Save updates the files, preserving unrelated properties and disabled sources.
Confirm passes an in-memory snapshot to the existing execution worker; Cancel
starts no operation. Resume and Recommendations do not use this confirmation.
An active operation keeps its existing configuration. Python/JNI installation paths
remain startup configuration and require a restart if changed.

## Progress Rendering

Collect and Batch share `SnapshotProgressPane`, which displays the backend's
`ProgressSnapshot`: Run ID, Stage, Action, ordered dynamic fields, and Details.
Each full snapshot replaces the previous rows, including removing absent fields.
Stage labels, field labels, values, and statistics belong to the backend. The
GUI does not translate stage codes, interpret outcomes, or derive saved counts.
Completion changes only the visual state, preserving the last snapshot. A
failure retains its stage, action, and fields and adds the exception to Details.

Collection progress arrives through the Java `Consumer<ProgressSnapshot>` callback.
The GUI displays the supplied snapshots. Execution and lifecycle status remain
separate from the snapshot's display-ready stage/action strings.

`BackgroundProcessPane` tracks completion separately from its visual state.
`setProcessState(WAITING)` alone does not finish a running operation; callers
use `finishProcess(...)` when execution has ended. Only finished panels can be
dismissed, including a finished yellow WAITING panel. `beginProcess()` resets
completion for a manual restart.

Collect/Batch classify `UsageLimitExceededException` by Java type, never by
message text. The task has stopped: its buttons are released and its panel
finishes in WAITING, not FAILED. Details retain the backend text and add the
limit reason plus the local retry time (with time zone), or explicitly state
that the time is unknown. Run ID, stage, action, and metrics remain unchanged.
Other exceptions remain FAILED. There is no automatic retry or scheduler.

## Runtime Packaging

The supported desktop launch uses the fat `dist/seeker-gui-javafx.jar`. Maven Shade
bundles the GUI and its Java runtime dependencies, including Driver modules,
JavaFX, JPy, and Playwright, into this artifact. Service descriptors are merged
and dependency signatures/module descriptors are removed. The manifest has no
external `Class-Path`. Maven publishes the build artifact to `GUI/JavaFX/dist/`;
intermediate and original jars stay in `target/`.
Publication copies the complete result to a sibling staging file and atomically
replaces the published jar. Maven clean leaves the last published build intact,
so launches during a build still have a complete version available.

This isolation is intentional: on Windows a running thin GUI holds shared
dependency jars open. It must not block rebuilding another Java module or
replacing jars in the repository-root `libs/`. The GUI therefore uses its own
bundled snapshot, not the backend's shared runtime files. The GUI package step
does not copy dependencies into `libs/`.

Building and launching are separate operations. `build_launcher.ps1` builds the
application and launcher; it calls `prepare_runtime.ps1` for backend installation
and GUI packaging. The latter can also be called separately to refresh the Java
bundle, using file timestamps to skip unchanged inputs unless `-Force` is supplied.
The GUI owns dependency assembly; backend modules need no knowledge of consumers.
Neither the EXE nor `run.ps1` checks sources or invokes build tools. Both launch
the last published bundle; source changes take effect only after a separate build.
The EXE is published at `GUI/SeekerJobs.exe`. Local builds and release archives
use the same `runtime/` layout for the JAR, Python modules, prompts, schemas and
other shipped resources. Editable sources are never installation targets.
`Data/`, active configuration, saved Java paths and launch logs remain outside
`runtime/`. Local builds install the assembled runtime; they do not require Git
releases or run build tools during application startup.

The test workflow always runs unit, browser and GUI suites. After all three pass,
the default branch can publish a Windows x64 ZIP in GitHub Releases, once per Git
revision. Release tags and the packaged `version.json` identify that revision.
`build_launcher.ps1 -SkipTests` reuses the local build steps without repeating the
completed suites. `package_release.ps1` selects tracked runtime resources and
the built EXE/JAR; it excludes application data, tests, build tools and local runtime
paths. Configuration examples and profile templates are shipped under
`runtime/defaults/` and `runtime/Profile/Template/` respectively.

Config's Application tab downloads the latest published Windows package in a
dedicated background task. `ApplicationUpdater` owns HTTP, version comparison,
archive extraction and manifest validation. It stages the complete package under
`GUI/JavaFX/update/pending` without changing installed files. Failed downloads do
not become pending updates. No source builds or automatic restarts are involved.
On the next EXE launch, before starting Java, the launcher applies the pending
manifest, removes obsolete previously managed runtime files, replaces the EXE
and runtime resources, then writes `runtime/version.json`. Only `runtime/`
resources and the bootstrap EXE are update targets. Application data,
personal profiles and machine-specific paths are not updated. An application
failure aborts that launch through the existing error handling. `run.ps1` remains
a development launch path and does not apply pending updates.

Each Windows-launcher invocation then copies the published jar to its own directory
under `%TEMP%/SeekerJobs/` and runs that copy. Source handles permit rename/delete,
so publishing while a launch copies the previous version does not block either
operation. The working directory remains the installation home. The launcher
removes its runtime copy after Java exits; `run.ps1` uses the same isolation.
Launch logs are separate files in `GUI/JavaFX/logs/`, allowing concurrent runs.

New launches use the assembled runtime. Existing processes retain
their Java snapshot until exit, even while the GUI or backend is rebuilt. There is
no forced restart, update lock, or hot code replacement. A direct
`java -jar GUI/JavaFX/dist/seeker-gui-javafx.jar` bypasses this isolation and must not
be used for a process that should survive GUI rebuilds. Processes started by
the old launcher still need one normal close to switch to the new mechanism.

The launcher supplies `SEEKER_HOME` for writable data/configuration and
`seeker.runtime.root` for Java resource lookup and JPy import paths. Python
derives its code root from the packaged module location and its writable home
from `SEEKER_HOME`. Direct source/CLI use without these launch settings retains
its existing paths. Configuration, database and Python/JNI installations remain
external to the shipped runtime. The fat jar is not a portable Python/JDK installation.
The optional process-mode Collector starts a separate backend jar and follows
that process's own packaging and configuration.
