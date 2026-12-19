param([string]$PackageScript)

$ErrorActionPreference = "Stop"
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot "../../../../..")).Path
if (-not $PackageScript) {
    $PackageScript = Join-Path $PSScriptRoot "../../../package_release.ps1"
}
$PackageScript = (Resolve-Path -LiteralPath $PackageScript).Path
$tmpRoot = Join-Path $root "tmp"
[IO.Directory]::CreateDirectory($tmpRoot) | Out-Null
$fixture = Join-Path $tmpRoot ("PackageReleaseSmoke-" + [Guid]::NewGuid().ToString("N"))
$fixture = [IO.Path]::GetFullPath($fixture)

function Set-FixtureFile([string]$RelativePath, [string]$Content = "fixture") {
    $path = Join-Path $fixture $RelativePath
    [IO.Directory]::CreateDirectory((Split-Path $path -Parent)) | Out-Null
    [IO.File]::WriteAllText($path, $Content)
}

function Assert-Contains([string[]]$Items, [string]$Expected, [string]$Message) {
    if ($Items -notcontains $Expected) { throw $Message }
}

function Assert-Excludes([string[]]$Items, [string]$Unexpected, [string]$Message) {
    if ($Items -contains $Unexpected) { throw $Message }
}

function Invoke-FixturePackage([string]$OutputPath) {
    & (Join-Path $fixture "GUI/JavaFX/package_release.ps1") -OutputDirectory $OutputPath | Out-Null
}

try {
    [IO.Directory]::CreateDirectory($fixture) | Out-Null
    Push-Location $fixture
    & git init -q
    if ($LASTEXITCODE -ne 0) { throw "Could not initialize fixture Git repository." }
    & git config user.name "Package Release Smoke"
    if ($LASTEXITCODE -ne 0) { throw "Could not set fixture Git identity." }
    & git config user.email "package-release-smoke@example.invalid"
    if ($LASTEXITCODE -ne 0) { throw "Could not set fixture Git identity." }

    [IO.Directory]::CreateDirectory((Join-Path $fixture "GUI/JavaFX")) | Out-Null
    [IO.File]::Copy($PackageScript, (Join-Path $fixture "GUI/JavaFX/package_release.ps1"))
    $included = @(
        "GUI/client_data.py", "Driver/db/schema.sql", "Driver/db/migrations/001_initial.sql",
        "Driver/analyzer/sample_module.py", "Driver/codex_proxy/prompt.md",
        "Profile/Template/resume.md", "Driver/codex_proxy/config.ini"
    )
    foreach ($path in $included) { Set-FixtureFile $path }
    Set-FixtureFile "GUI/SeekerJobs.exe" "fake launcher"
    Set-FixtureFile "GUI/JavaFX/dist/seeker-gui-javafx.jar" "fake fat jar"
    Set-FixtureFile "Data/private.db" "excluded data"
    Set-FixtureFile "Driver/analyzer/tests/example.py" "excluded test"
    Set-FixtureFile "Tools/runtime.properties" "excluded local runtime"
    Set-FixtureFile "GUI/JavaFX/java-home.txt" "excluded machine path"
    Set-FixtureFile "GUI/JavaFX/build.cmd" "excluded build script"
    Set-FixtureFile "GUI/JavaFX/build_launcher.ps1" "excluded build script"
    Set-FixtureFile "Driver/analyzer/untracked.py" "excluded untracked python"

    & git add -f -- "GUI/client_data.py" "Driver/db/schema.sql" "Driver/db/migrations/001_initial.sql" `
        "Driver/analyzer/sample_module.py" "Driver/codex_proxy/prompt.md" "Profile/Template/resume.md" `
        "Driver/codex_proxy/config.ini" `
        "Data/private.db" "Driver/analyzer/tests/example.py" "Tools/runtime.properties" `
        "GUI/JavaFX/java-home.txt" "GUI/JavaFX/build.cmd" "GUI/JavaFX/build_launcher.ps1"
    if ($LASTEXITCODE -ne 0) { throw "Could not stage fixture files." }
    & git commit -q -m "fixture"
    if ($LASTEXITCODE -ne 0) { throw "Could not commit fixture files." }
    $head = (& git rev-parse HEAD).Trim()
    if ($LASTEXITCODE -ne 0) { throw "Could not determine fixture revision." }

    $output = Join-Path $fixture "release"
    Invoke-FixturePackage $output
    $archivePath = Join-Path $output "SeekerJobs-windows-x64.zip"
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($archivePath)
    try {
        $entryNames = @($archive.Entries | ForEach-Object { $_.FullName.Replace('\', '/') } | Sort-Object)
        $required = @(
            "GUI/SeekerJobs.exe", "runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar", "runtime/GUI/client_data.py",
            "runtime/Driver/db/schema.sql", "runtime/Driver/db/migrations/001_initial.sql",
            "runtime/Driver/analyzer/sample_module.py", "runtime/Driver/codex_proxy/prompt.md",
            "runtime/Profile/Template/resume.md", "runtime/defaults/Driver/codex_proxy/config.ini", "runtime/version.json"
        )
        foreach ($path in $required) { Assert-Contains $entryNames $path "Archive is missing $path." }
        $excluded = @(
            "Data/private.db", "runtime/Data/private.db", "runtime/Driver/analyzer/tests/example.py", "runtime/Tools/runtime.properties",
            "GUI/JavaFX/java-home.txt", "GUI/JavaFX/build.cmd", "GUI/JavaFX/build_launcher.ps1",
            "runtime/Driver/analyzer/untracked.py", "runtime/Driver/codex_proxy/config.ini", "GUI/client_data.py"
        )
        foreach ($path in $excluded) { Assert-Excludes $entryNames $path "Archive unexpectedly contains $path." }
        $versionEntry = $archive.GetEntry("runtime/version.json")
        $reader = [IO.StreamReader]::new($versionEntry.Open())
        try { $archivedVersion = $reader.ReadToEnd() | ConvertFrom-Json } finally { $reader.Dispose() }
    } finally { $archive.Dispose() }

    if ($archivedVersion.commit -ne $head) { throw "Archive version commit does not match fixture HEAD." }
    if ($archivedVersion.version -ne "build-$head") { throw "Archive version string does not match fixture HEAD." }
    $listedFiles = @($archivedVersion.files | Sort-Object)
    if (($listedFiles -join "`n") -ne ($entryNames -join "`n")) { throw "version.json file list differs from archive entries." }
    $externalVersion = Get-Content -LiteralPath (Join-Path $output "version.json") -Raw | ConvertFrom-Json
    if (($externalVersion | ConvertTo-Json -Depth 4 -Compress) -ne ($archivedVersion | ConvertTo-Json -Depth 4 -Compress)) {
        throw "External and archived version.json differ."
    }

    Set-FixtureFile "runtime/Driver/obsolete.py" "obsolete deployed code"
    & (Join-Path $fixture "GUI/JavaFX/package_release.ps1") -Install -OutputDirectory (Join-Path $fixture "local-build") | Out-Null
    if (-not (Test-Path -LiteralPath (Join-Path $fixture "runtime/GUI/client_data.py"))) {
        throw "Local build did not install the packaged Python runtime."
    }
    if (Test-Path -LiteralPath (Join-Path $fixture "runtime/Driver/obsolete.py")) {
        throw "Local build retained an obsolete runtime file."
    }
    if ((Get-Content -LiteralPath (Join-Path $fixture "GUI/client_data.py") -Raw) -ne "fixture" -or
            (Get-Content -LiteralPath (Join-Path $fixture "Tools/runtime.properties") -Raw) -ne "excluded local runtime" -or
            (Get-Content -LiteralPath (Join-Path $fixture "Data/private.db") -Raw) -ne "excluded data") {
        throw "Local runtime installation modified source, settings or data."
    }

    $missingJarOutput = Join-Path $fixture "missing-jar-release"
    Remove-Item -LiteralPath (Join-Path $fixture "GUI/JavaFX/dist/seeker-gui-javafx.jar") -Force
    $failed = $false
    try { Invoke-FixturePackage $missingJarOutput } catch { $failed = $true }
    if (-not $failed) { throw "Packaging succeeded without the built GUI JAR." }
    Write-Output "Package release smoke: archive contents, version metadata and missing JAR failure OK"
} finally {
    Pop-Location -ErrorAction SilentlyContinue
    $resolved = [IO.Path]::GetFullPath($fixture)
    $resolvedRoot = [IO.Path]::GetFullPath($tmpRoot).TrimEnd('\') + '\'
    if ($resolved.StartsWith($resolvedRoot, [StringComparison]::OrdinalIgnoreCase) -and
            (Split-Path -Leaf $resolved).StartsWith("PackageReleaseSmoke-")) {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
