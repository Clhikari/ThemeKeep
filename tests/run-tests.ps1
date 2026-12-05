#requires -Version 7.0
[CmdletBinding()]
param(
    [string]$JdkRoot
)

$ErrorActionPreference = 'Stop'

function Resolve-JdkHome {
    param([string]$Explicit)
    if ($Explicit) {
        if (-not (Test-Path -LiteralPath $Explicit)) {
            throw "Specified -JdkRoot not found: $Explicit"
        }
        return $Explicit
    }
    if ($env:JAVA_HOME -and (Test-Path -LiteralPath $env:JAVA_HOME)) {
        return $env:JAVA_HOME
    }
    $javacCmd = Get-Command javac -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($javacCmd) {
        $resolved = (Resolve-Path -LiteralPath $javacCmd.Source).Path
        $item = Get-Item -LiteralPath $resolved
        if ($item.Target) {
            $resolved = [System.IO.Path]::GetFullPath((Join-Path (Split-Path -Parent $resolved) $item.Target))
        }
        return (Split-Path -Parent (Split-Path -Parent $resolved))
    }
    throw 'JDK not found. Set JAVA_HOME, add javac to PATH, or pass -JdkRoot <path>.'
}

$JdkRoot = Resolve-JdkHome -Explicit $JdkRoot
$testsDir = $PSScriptRoot
$repoRoot = Split-Path -Parent $testsDir
$testBuild = Join-Path $repoRoot 'build\test-run'
$srcWork = Join-Path $testBuild 'src'
$outClasses = Join-Path $testBuild 'classes'

$javacBin = Join-Path $JdkRoot 'bin'
$javac = if (Test-Path -LiteralPath (Join-Path $javacBin 'javac.exe')) { Join-Path $javacBin 'javac.exe' } else { Join-Path $javacBin 'javac' }
$java = if (Test-Path -LiteralPath (Join-Path $javacBin 'java.exe')) { Join-Path $javacBin 'java.exe' } else { Join-Path $javacBin 'java' }

Remove-Item -Recurse -Force $testBuild -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $srcWork, $outClasses | Out-Null

foreach ($dir in @('guard', 'bridge', 'shared')) {
    Copy-Item -Recurse -Force (Join-Path $repoRoot $dir) (Join-Path $srcWork $dir)
}
$appWork = Join-Path $srcWork 'app'
New-Item -ItemType Directory -Force -Path $appWork | Out-Null
Get-ChildItem -LiteralPath (Join-Path $repoRoot 'app') -Filter '*.java' -File |
    Where-Object Name -ne 'MainActivity.java' |
    Copy-Item -Destination $appWork

# Apply Windows-host POSIX path shim strictly inside the temporary test copy
$tsi = Join-Path $srcWork 'shared\ThemeSystemIdentity.java'
(Get-Content -Raw $tsi) -replace 'return path != null && path\.equals\(new File\(path\)\.getCanonicalPath\(\)\);', 'return path != null && path.startsWith("/") && !path.contains("..") && !path.contains("//");' |
    Set-Content -NoNewline $tsi
$afa = Join-Path $srcWork 'guard\AndroidFileAccess.java'
(Get-Content -Raw $afa) -replace 'return new File\(str\)\.getCanonicalPath\(\)\.equals\(str\);', 'return str != null && str.startsWith("/") && !str.contains("..") && !str.contains("//");' |
    Set-Content -NoNewline $afa

$sources = @(
    Get-ChildItem -Recurse -Filter '*.java' (Join-Path $testsDir 'stubs'), (Join-Path $testsDir 'targets'), $srcWork |
        Select-Object -ExpandProperty FullName
) + @(Get-ChildItem -LiteralPath $testsDir -Filter '*.java' -File | Select-Object -ExpandProperty FullName)

& $javac --release 8 -encoding UTF-8 -d $outClasses @sources
if ($LASTEXITCODE -ne 0) { throw "Test compilation failed ($LASTEXITCODE)" }

& $java -cp $outClasses AllTests
if ($LASTEXITCODE -ne 0) { throw "Tests failed ($LASTEXITCODE)" }
