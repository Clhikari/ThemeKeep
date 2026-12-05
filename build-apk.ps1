#requires -Version 7.0
[CmdletBinding()]
param(
    [string]$SdkRoot,
    [string]$BuildToolsVersion,
    [string]$PlatformVersion,
    [string]$JdkRoot,
    [string]$LibXposedJar,
    [string]$KeystorePath,
    [string]$KeyAlias = 'themekeep',
    [string]$KeystorePass = $env:APK_KEYSTORE_PASS
)

$ErrorActionPreference = 'Stop'

$root = $PSScriptRoot
$packaging = Join-Path $root 'packaging'
$buildDir = Join-Path $root 'build'
$outDir = Join-Path $root 'out'
$classesDir = Join-Path $buildDir 'classes'
$genDir = Join-Path $buildDir 'gen'
$dexDir = Join-Path $buildDir 'dex'
$signingDir = Join-Path $buildDir 'signing'

function Resolve-ToolExecutable {
    param(
        [Parameter(Mandatory)][string]$Directory,
        [Parameter(Mandatory)][string[]]$Candidates
    )
    foreach ($name in $Candidates) {
        $path = Join-Path $Directory $name
        if (Test-Path -LiteralPath $path) {
            return $path
        }
    }
    return (Join-Path $Directory $Candidates[0])
}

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

function Invoke-JavaBuildTool {
    param([string]$Executable, [string[]]$ToolArguments)
    $previousJavaHome = $env:JAVA_HOME
    try {
        $env:JAVA_HOME = $JdkRoot
        & $Executable @ToolArguments
        if ($LASTEXITCODE -ne 0) {
            throw "$(Split-Path -Leaf $Executable) failed ($LASTEXITCODE)"
        }
    } finally {
        $env:JAVA_HOME = $previousJavaHome
    }
}

function Read-LocalPropertiesSdkDir {
    param([string]$RepoRoot)
    $props = Join-Path $RepoRoot 'local.properties'
    if (-not (Test-Path -LiteralPath $props)) {
        return $null
    }
    foreach ($line in (Get-Content -LiteralPath $props)) {
        if ($line -match '^\s*sdk\.dir\s*=\s*(.+?)\s*$') {
            $raw = $Matches[1] -replace '\\:', ':' -replace '\\\\', '\'
            return $raw
        }
    }
    return $null
}

function Resolve-AndroidSdk {
    param([string]$Explicit, [string]$RepoRoot)
    if ($Explicit) {
        if (-not (Test-Path -LiteralPath $Explicit)) {
            throw "Specified -SdkRoot not found: $Explicit"
        }
        return $Explicit
    }
    $candidates = @(
        $env:ANDROID_HOME,
        $env:ANDROID_SDK_ROOT,
        (Read-LocalPropertiesSdkDir -RepoRoot $RepoRoot)
    )
    if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }
    if ($env:USERPROFILE) { $candidates += (Join-Path $env:USERPROFILE 'Android\Sdk') }
    if ($env:HOME) {
        $candidates += (Join-Path $env:HOME 'Android/Sdk')
        $candidates += (Join-Path $env:HOME 'Library/Android/sdk')
    }
    $aapt2Cmd = Get-Command aapt2 -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($aapt2Cmd) {
        $candidates += (Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $aapt2Cmd.Source)))
    }
    foreach ($candidate in $candidates) {
        if ($candidate -and (Test-Path -LiteralPath $candidate)) {
            return $candidate
        }
    }
    throw 'Android SDK not found. Set ANDROID_HOME / ANDROID_SDK_ROOT, configure sdk.dir in local.properties, or pass -SdkRoot <path>.'
}

function Resolve-BuildToolsDir {
    param([string]$Sdk, [string]$ExplicitVersion)
    $btRoot = Join-Path $Sdk 'build-tools'
    if ($ExplicitVersion) {
        return (Join-Path $btRoot $ExplicitVersion)
    }
    if (Test-Path -LiteralPath (Join-Path $btRoot '35.0.0')) {
        return (Join-Path $btRoot '35.0.0')
    }
    if (Test-Path -LiteralPath $btRoot) {
        $picked = Get-ChildItem -LiteralPath $btRoot -Directory |
            Sort-Object {
                $v = $null
                if ([version]::TryParse(($_.Name -replace '-.*$', ''), [ref]$v)) { $v } else { [version]'0.0' }
            } -Descending |
            Select-Object -First 1
        if ($picked) { return $picked.FullName }
    }
    throw "Android SDK build-tools not found under: $btRoot"
}

function Resolve-PlatformJar {
    param([string]$Sdk, [string]$ExplicitPlatform)
    $platRoot = Join-Path $Sdk 'platforms'
    if ($ExplicitPlatform) {
        return (Join-Path $platRoot "$ExplicitPlatform\android.jar")
    }
    foreach ($preferred in @('android-35', 'android-36', 'android-34')) {
        $jarPath = Join-Path $platRoot "$preferred\android.jar"
        if (Test-Path -LiteralPath $jarPath) { return $jarPath }
    }
    if (Test-Path -LiteralPath $platRoot) {
        $picked = Get-ChildItem -LiteralPath $platRoot -Directory |
            Where-Object { $_.Name -match '^android-(\d+)$' -and [int]$Matches[1] -ge 34 } |
            Sort-Object { [int]($_.Name -replace '^android-', '') } -Descending |
            Select-Object -First 1
        if ($picked) { return (Join-Path $picked.FullName 'android.jar') }
    }
    throw "Android SDK platform (>= android-34) not found under: $platRoot"
}

$SdkRoot = Resolve-AndroidSdk -Explicit $SdkRoot -RepoRoot $root
$JdkRoot = (Resolve-Path -LiteralPath (Resolve-JdkHome -Explicit $JdkRoot)).ProviderPath
if (-not $LibXposedJar) {
    $LibXposedJar = if ($env:LIBXPOSED_API_JAR) { $env:LIBXPOSED_API_JAR } else { Join-Path $root 'deps\libxposed-api-102.jar' }
}

$buildTools = Resolve-BuildToolsDir -Sdk $SdkRoot -ExplicitVersion $BuildToolsVersion
$androidJar = Resolve-PlatformJar -Sdk $SdkRoot -ExplicitPlatform $PlatformVersion
$javac = Resolve-ToolExecutable -Directory (Join-Path $JdkRoot 'bin') -Candidates @('javac.exe', 'javac')
$jar = Resolve-ToolExecutable -Directory (Join-Path $JdkRoot 'bin') -Candidates @('jar.exe', 'jar')
$keytool = Resolve-ToolExecutable -Directory (Join-Path $JdkRoot 'bin') -Candidates @('keytool.exe', 'keytool')
$aapt2 = Resolve-ToolExecutable -Directory $buildTools -Candidates @('aapt2.exe', 'aapt2')
$d8 = Resolve-ToolExecutable -Directory $buildTools -Candidates @('d8.bat', 'd8')
$zipalign = Resolve-ToolExecutable -Directory $buildTools -Candidates @('zipalign.exe', 'zipalign')
$apksigner = Resolve-ToolExecutable -Directory $buildTools -Candidates @('apksigner.bat', 'apksigner')

foreach ($required in @($androidJar, $LibXposedJar, $javac, $jar, $keytool, $aapt2, $d8, $zipalign, $apksigner)) {
    if (-not (Test-Path -LiteralPath $required)) {
        throw "Required build artifact not found: $required"
    }
}

Remove-Item -Recurse -Force $classesDir, $genDir, $dexDir -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $classesDir, $genDir, $dexDir, $signingDir, $outDir | Out-Null

# 1. Compile and link Android resources, generating R.java
$resZip = Join-Path $buildDir 'resources.zip'
$resApk = Join-Path $buildDir 'resources.apk'
& $aapt2 compile --dir (Join-Path $packaging 'res') -o $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed ($LASTEXITCODE)" }

& $aapt2 link -I $androidJar --manifest (Join-Path $packaging 'AndroidManifest.xml') --java $genDir -o $resApk $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed ($LASTEXITCODE)" }

# 2. Compile Java sources (use aapt2-generated R.java)
$javaSources = @(
    Get-ChildItem -Path (Join-Path $root 'guard'), (Join-Path $root 'bridge'), (Join-Path $root 'shared'), (Join-Path $root 'app') -Filter '*.java' -File |
        Where-Object { $_.Name -ne 'R.java' } |
        Sort-Object FullName |
        Select-Object -ExpandProperty FullName
)
$genSources = @(Get-ChildItem -Path $genDir -Filter '*.java' -Recurse -File | Select-Object -ExpandProperty FullName)
$allSources = $javaSources + $genSources
$classpath = "$androidJar$([System.IO.Path]::PathSeparator)$LibXposedJar"

& $javac --release 8 -encoding UTF-8 -cp $classpath -d $classesDir @allSources
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }

# 3. Package classes.jar and convert to DEX
$classesJar = Join-Path $buildDir 'classes.jar'
& $jar cf $classesJar -C $classesDir .
if ($LASTEXITCODE -ne 0) { throw "jar failed ($LASTEXITCODE)" }

Invoke-JavaBuildTool $d8 @('--release', '--min-api', '34', '--lib', $androidJar, '--classpath', $LibXposedJar, '--output', $dexDir, $classesJar)

# 4. Assemble unsigned APK (preserving resources.arsc as STORED) and align
$unsignedApk = Join-Path $buildDir 'unsigned.apk'
$alignedApk = Join-Path $buildDir 'aligned.apk'
if (Test-Path -LiteralPath $unsignedApk) { Remove-Item -Force $unsignedApk }

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

$srcZip = [System.IO.Compression.ZipFile]::OpenRead($resApk)
try {
    $dstStream = [System.IO.File]::Open($unsignedApk, [System.IO.FileMode]::Create)
    try {
        $dstZip = New-Object System.IO.Compression.ZipArchive($dstStream, [System.IO.Compression.ZipArchiveMode]::Create, $false)
        try {
            foreach ($entry in $srcZip.Entries) {
                $level = if ($entry.FullName -eq 'resources.arsc') { [System.IO.Compression.CompressionLevel]::NoCompression } else { [System.IO.Compression.CompressionLevel]::Optimal }
                $newEntry = $dstZip.CreateEntry($entry.FullName, $level)
                $inStream = $entry.Open()
                try {
                    $outStream = $newEntry.Open()
                    try { $inStream.CopyTo($outStream) } finally { $outStream.Dispose() }
                } finally { $inStream.Dispose() }
            }

            $dexEntry = $dstZip.CreateEntry('classes.dex', [System.IO.Compression.CompressionLevel]::Optimal)
            $dexFile = [System.IO.File]::OpenRead((Join-Path $dexDir 'classes.dex'))
            try {
                $outStream = $dexEntry.Open()
                try { $dexFile.CopyTo($outStream) } finally { $outStream.Dispose() }
            } finally { $dexFile.Dispose() }

            foreach ($metaName in @('java_init.list', 'scope.list', 'module.prop')) {
                $metaPath = Join-Path (Join-Path $packaging 'xposed') $metaName
                $metaEntry = $dstZip.CreateEntry("META-INF/xposed/$metaName", [System.IO.Compression.CompressionLevel]::Optimal)
                $bytes = [System.IO.File]::ReadAllBytes($metaPath)
                $outStream = $metaEntry.Open()
                try { $outStream.Write($bytes, 0, $bytes.Length) } finally { $outStream.Dispose() }
            }
        } finally {
            $dstZip.Dispose()
        }
    } finally {
        $dstStream.Dispose()
    }
} finally {
    $srcZip.Dispose()
}

& $zipalign -P 16 -f 4 $unsignedApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed ($LASTEXITCODE)" }

# 5. Sign APK
if (-not $KeystorePath) {
    $KeystorePath = Join-Path $signingDir 'themekeep.p12'
    $passFile = Join-Path $signingDir 'password.txt'
    if (-not $KeystorePass) {
        if (Test-Path -LiteralPath $passFile) {
            $KeystorePass = (Get-Content -LiteralPath $passFile -Raw).Trim()
        } else {
            $KeystorePass = [Guid]::NewGuid().ToString('N')
            [System.IO.File]::WriteAllText($passFile, $KeystorePass, [System.Text.UTF8Encoding]::new($false))
        }
    }
    if (-not (Test-Path -LiteralPath $KeystorePath)) {
        & $keytool -genkeypair -v -keystore $KeystorePath -storetype PKCS12 -storepass $KeystorePass -alias $KeyAlias -keypass $KeystorePass -keyalg RSA -keysize 3072 -validity 3650 -dname 'CN=ThemeKeep Open Source Build'
        if ($LASTEXITCODE -ne 0) { throw "keytool failed ($LASTEXITCODE)" }
    }
}
if (-not $KeystorePass) {
    throw 'Provide -KeystorePass or APK_KEYSTORE_PASS when using a custom -KeystorePath.'
}

$finalApk = Join-Path $outDir 'ThemeKeep-1.0.0.apk'
Invoke-JavaBuildTool $apksigner @('sign', '--ks', $KeystorePath, '--ks-key-alias', $KeyAlias, '--ks-pass', "pass:$KeystorePass", '--out', $finalApk, $alignedApk)
Invoke-JavaBuildTool $apksigner @('verify', '--verbose', '--print-certs', $finalApk)

Write-Output "BUILT_APK=$finalApk"
