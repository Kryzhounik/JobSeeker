param([string]$OutputDirectory, [switch]$Install)

$ErrorActionPreference = "Stop"
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot "../..")).Path
if (-not $OutputDirectory) {
    $OutputDirectory = Join-Path $root ("tmp/releases/" + [Guid]::NewGuid().ToString("N"))
}
$output = [IO.Directory]::CreateDirectory($OutputDirectory).FullName
$package = Join-Path $output "SeekerJobs"
if (Test-Path -LiteralPath $package) {
    throw "Package staging directory already exists: $package"
}
[IO.Directory]::CreateDirectory($package) | Out-Null

function Copy-PackageFile([string]$Source, [string]$Destination) {
    $target = Join-Path $package $Destination
    [IO.Directory]::CreateDirectory((Split-Path $target -Parent)) | Out-Null
    Copy-Item -LiteralPath (Join-Path $root $Source) -Destination $target
}

# Package only tracked runtime resources; local data and machine configuration
# must never become part of an update, including when packaging a developer checkout.
$runtimePaths = @(
    "Driver/analyzer", "Driver/collector", "Driver/codex_proxy", "Driver/common",
    "Driver/contracts", "Driver/db", "Driver/orchestrator", "Driver/job_status_service.py",
    "Tools/codex_proxy", "Tools/filter_database.py", "Tools/application_logging.py",
    "Tools/runtime.properties.example", "GUI/client_data.py", "Applier",
    "EasyReasoning/python_bridge.py", "EasyReasoning/prompts",
    "EasyReasoning/easy-reasoning.properties", "Profile/Template",
    ":(exclude)Driver/collector/deprecated_agent_collection/**"
)
$tracked = & git -C $root ls-files -- @runtimePaths
if ($LASTEXITCODE -ne 0) { throw "Cannot list runtime resources." }
foreach ($relative in $tracked) {
    if ($relative -match '/(src|test|tests|evals|target|node_modules|backlog-resources)/') { continue }
    $name = [IO.Path]::GetFileName($relative)
    if ($name -match '^(README|ARCHITECTURE|REQUIREMENTS|BACKLOG|ISSUES|PLAN|EXPERIMENTS|AGENTS)\.md$') { continue }
    if ($name -like 'test_*') { continue }
    if ([IO.Path]::GetExtension($relative) -notin @('.py', '.mjs', '.js', '.sql', '.json', '.md', '.ini', '.properties', '.txt', '.example')) { continue }
    $destination = "runtime/$relative"
    if ($relative -match '^Driver/collector/config/|^Driver/codex_proxy/config\.ini$|^Driver/analyzer/config/execution\.ini$|^EasyReasoning/easy-reasoning\.properties$') {
        $destination = "runtime/defaults/$relative"
    }
    Copy-PackageFile $relative $destination
}
Copy-PackageFile "GUI/SeekerJobs.exe" "GUI/SeekerJobs.exe"
Copy-PackageFile "GUI/JavaFX/dist/seeker-gui-javafx.jar" "runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar"

$commit = & git -C $root rev-parse HEAD
if ($LASTEXITCODE -ne 0) { throw "Cannot determine the package revision." }
$files = @(Get-ChildItem -LiteralPath $package -Recurse -File | ForEach-Object {
    $_.FullName.Substring($package.Length + 1).Replace('\', '/')
}) + @('runtime/version.json')
$version = [ordered]@{
    version = if ($Install) { "local-$commit" } else { "build-$commit" }
    commit = $commit
    files = @($files | Sort-Object)
}
$versionFile = Join-Path $package "runtime/version.json"
[IO.File]::WriteAllText($versionFile, ($version | ConvertTo-Json -Depth 3), [Text.UTF8Encoding]::new($false))
Copy-Item -LiteralPath $versionFile -Destination (Join-Path $output "version.json")

if ($Install) {
    $runtime = Join-Path $root "runtime"
    if (Test-Path -LiteralPath $runtime) {
        if ((Get-Item -LiteralPath $runtime).FullName -ne $runtime) {
            throw "Unexpected runtime installation path: $runtime"
        }
        Remove-Item -LiteralPath $runtime -Recurse -Force
    }
    Move-Item -LiteralPath (Join-Path $package "runtime") -Destination $runtime
    Write-Output "Installed runtime at $runtime"
    return
}

# Archive entries are relative to the installation home, not the source tree.
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = Join-Path $output "SeekerJobs-windows-x64.zip"
[IO.Compression.ZipFile]::CreateFromDirectory($package, $archive)
Write-Output "Created $archive"
