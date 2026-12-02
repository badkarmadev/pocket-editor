# Builds Pocket Editor without Gradle: aapt2 -> javac -> d8 -> zipalign -> apksigner.
# Usage:  .\build.ps1            build build\PocketEditor.apk (debug key)
#         .\build.ps1 -Install   build and install on the connected device (adb)
#         .\build.ps1 -Release   build build\PocketEditor-<version>.apk, signed with the release key
#                                (release.keystore + keystore.properties, made on first use; keep both safe)
param([switch]$Install, [switch]$Release)

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

# ---- tools
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not (Test-Path $sdk)) { throw "Android SDK not found. Set ANDROID_HOME." }

$platform = Get-ChildItem (Join-Path $sdk 'platforms') -Directory |
    Where-Object { $_.Name -match '^android-(\d+)$' } |
    Sort-Object { [int]($_.Name -replace 'android-', '') } -Descending | Select-Object -First 1
$buildTools = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory |
    Sort-Object { [version]($_.Name -replace '[^0-9.].*$', '') } -Descending | Select-Object -First 1
$androidJar = Join-Path $platform.FullName 'android.jar'
$bt = $buildTools.FullName
$aapt2 = Join-Path $bt 'aapt2.exe'
$d8 = Join-Path $bt 'd8.bat'
$zipalign = Join-Path $bt 'zipalign.exe'
$apksigner = Join-Path $bt 'apksigner.bat'
$javac = 'javac'; $keytool = 'keytool'; $jar = 'jar'
if ($env:JAVA_HOME) {
    $javac = Join-Path $env:JAVA_HOME 'bin\javac.exe'
    $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
    $jar = Join-Path $env:JAVA_HOME 'bin\jar.exe'
}
Write-Host "Platform: $($platform.Name), build-tools: $($buildTools.Name)"

function Invoke-Tool([string]$exe, [string[]]$toolArgs) {
    # Tools print progress on stderr; only the exit code says whether they failed.
    $eap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $exe @toolArgs 2>&1 | ForEach-Object { "$_" } } finally { $ErrorActionPreference = $eap }
    if ($LASTEXITCODE -ne 0) { throw "$([IO.Path]::GetFileName($exe)) failed ($LASTEXITCODE)" }
}

# ---- clean
$out = Join-Path $PSScriptRoot 'build'
foreach ($d in 'gen', 'classes', 'dex') {
    $p = Join-Path $out $d
    if (Test-Path $p) { Remove-Item -Recurse -Force $p }
    New-Item -ItemType Directory -Force $p | Out-Null
}

# ---- 1. resources
Write-Host '[1/6] aapt2 compile + link'
$resZip = Join-Path $out 'res.zip'
Invoke-Tool $aapt2 @('compile', '--dir', 'res', '-o', $resZip)
$unsigned = Join-Path $out 'app.unsigned.apk'
Invoke-Tool $aapt2 @('link', '-I', $androidJar, '--manifest', 'AndroidManifest.xml',
    '--java', (Join-Path $out 'gen'), '-o', $unsigned, $resZip)

# ---- 2. java
Write-Host '[2/6] javac'
$sources = @(Get-ChildItem -Recurse -Filter *.java 'src', (Join-Path $out 'gen') | ForEach-Object FullName)
Invoke-Tool $javac (@('-encoding', 'UTF-8', '-source', '8', '-target', '8', '-Xlint:-options',
    '-bootclasspath', $androidJar, '-classpath', (Join-Path $bt 'core-lambda-stubs.jar'), '-d', (Join-Path $out 'classes')) + $sources)

# ---- 3. dex
Write-Host '[3/6] d8'
$classes = @(Get-ChildItem -Recurse -Filter *.class (Join-Path $out 'classes') | ForEach-Object FullName)
Invoke-Tool $d8 (@('--release', '--min-api', '26', '--lib', $androidJar,
    '--output', (Join-Path $out 'dex')) + $classes)

# ---- 4. add classes.dex to the apk
Write-Host '[4/6] package'
Push-Location (Join-Path $out 'dex')
try { Invoke-Tool $jar @('uf0M', $unsigned, 'classes.dex') } finally { Pop-Location }

# ---- 5. align
Write-Host '[5/6] zipalign'
$aligned = Join-Path $out 'app.aligned.apk'
if (Test-Path $aligned) { Remove-Item $aligned }
Invoke-Tool $zipalign @('-f', '-p', '4', $unsigned, $aligned)

# ---- 6. sign: a local debug key, or the release key (each made once)
Write-Host '[6/6] apksigner'
if ($Release) {
    $keystore = Join-Path $PSScriptRoot 'release.keystore'
    $props = Join-Path $PSScriptRoot 'keystore.properties'
    if (-not (Test-Path $keystore)) {
        $chars = [char[]]'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'
        $pw = -join (1..24 | ForEach-Object { $chars | Get-Random })
        Invoke-Tool $keytool @('-genkeypair', '-keystore', $keystore, '-storepass', $pw, '-keypass', $pw,
            '-alias', 'pocketeditor', '-keyalg', 'RSA', '-keysize', '4096', '-validity', '10000',
            '-dname', 'CN=Pocket Editor')
        "storePassword=$pw`nkeyAlias=pocketeditor`n" | Set-Content -Encoding ascii $props
        Write-Host "Made a release key: $keystore (password in $props). Back both up: updates need them."
    }
    $cfg = @{}
    Get-Content $props | Where-Object { $_ -match '=' } | ForEach-Object { $k, $v = $_ -split '=', 2; $cfg[$k.Trim()] = $v.Trim() }
    $env:PE_KS_PASS = $cfg['storePassword']
    $version = ([xml](Get-Content AndroidManifest.xml)).manifest.versionName
    $apk = Join-Path $out "PocketEditor-$version.apk"
    Invoke-Tool $apksigner @('sign', '--ks', $keystore, '--ks-pass', 'env:PE_KS_PASS',
        '--key-pass', 'env:PE_KS_PASS', '--ks-key-alias', $cfg['keyAlias'], '--out', $apk, $aligned)
    Remove-Item Env:PE_KS_PASS
} else {
    $keystore = Join-Path $PSScriptRoot 'debug.keystore'
    if (-not (Test-Path $keystore)) {
        Invoke-Tool $keytool @('-genkeypair', '-keystore', $keystore, '-storepass', 'android',
            '-keypass', 'android', '-alias', 'androiddebugkey', '-keyalg', 'RSA', '-keysize', '2048',
            '-validity', '10000', '-dname', 'CN=Android Debug,O=Android,C=US')
    }
    $apk = Join-Path $out 'PocketEditor.apk'
    Invoke-Tool $apksigner @('sign', '--ks', $keystore, '--ks-pass', 'pass:android',
        '--key-pass', 'pass:android', '--ks-key-alias', 'androiddebugkey', '--out', $apk, $aligned)
}
Remove-Item $unsigned, $aligned, "$apk.idsig" -ErrorAction SilentlyContinue

Write-Host "Built $apk ($([math]::Round((Get-Item $apk).Length / 1KB)) KB)"

if ($Install) {
    adb install -r $apk
    if ($LASTEXITCODE -ne 0) { throw 'adb install failed' }
    adb shell am start -n app.pocketeditor/.MainActivity
}
