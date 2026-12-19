$ErrorActionPreference = "Stop"
$directory = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot "../../..")).Path
$compiler = "C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
if (-not (Test-Path -LiteralPath $compiler -PathType Leaf)) {
    throw "C# compiler not found: $compiler"
}
[IO.Directory]::CreateDirectory((Join-Path $directory "target")) | Out-Null
$launcherSmoke = Join-Path $directory "target/LauncherSnapshotSmoke.exe"
& $compiler /nologo /target:exe /main:LauncherSnapshotSmoke "/out:$launcherSmoke" `
    /reference:System.Windows.Forms.dll /reference:System.Web.Extensions.dll `
    (Join-Path $directory "SeekerLauncher.cs") `
    (Join-Path $directory "src/test/csharp/LauncherSnapshotSmoke.cs")
if ($LASTEXITCODE -ne 0) {
    throw "Launcher snapshot check compilation failed with exit code $LASTEXITCODE."
}
& $launcherSmoke (Join-Path $directory "publish_jar.ps1")
if ($LASTEXITCODE -ne 0) {
    throw "Launcher snapshot check failed with exit code $LASTEXITCODE."
}
