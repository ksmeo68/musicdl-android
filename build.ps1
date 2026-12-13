param(
  [switch]$Arm64,
  [switch]$Offline,
  [string]$Jdk = $env:JAVA_HOME,
  [string]$Sdk = $env:ANDROID_HOME,
  [string]$Gradle = 'gradle',
  [string]$Python = $env:MUSICDL_BUILD_PYTHON,
  [string]$WorkRoot = ([System.IO.Path]::GetTempPath())
)
$ErrorActionPreference = 'Stop'

function Invoke-Checked([string]$Tool, [string[]]$Arguments) {
  & $Tool @Arguments
  if ($LASTEXITCODE -ne 0) { throw "Failed with exit code ${LASTEXITCODE}: $Tool" }
}

if (-not $Jdk) { throw 'Set JAVA_HOME or pass -Jdk with a JDK 17 installation.' }
if (-not $Sdk) { $Sdk = $env:ANDROID_SDK_ROOT }
if (-not $Sdk) { throw 'Set ANDROID_HOME or pass -Sdk with an Android SDK installation.' }
$buildTools = Join-Path $Sdk 'build-tools\35.0.1'
$projectKey = Join-Path $PSScriptRoot 'dev-signing.p12'
$apk = Join-Path $PSScriptRoot 'musicdl-音乐.apk'
if ($Arm64) { $apk = Join-Path $PSScriptRoot 'musicdl-音乐-arm64.apk' }
$stage = Join-Path $WorkRoot ('musicdl-android-' + [guid]::NewGuid().ToString('N'))
$javaTemp = Join-Path $stage 'java-tmp'

$env:JAVA_HOME = $Jdk
$env:ANDROID_HOME = $Sdk
$env:ANDROID_SDK_ROOT = $Sdk
$env:MUSICDL_BUILD_PYTHON = $Python
$env:PATH = "$(Join-Path $Jdk 'bin');$env:PATH"

$runtime = 'sherpa-onnx-static-link-onnxruntime-1.13.8.aar'
$env:MUSICDL_SHERPA_AAR = Join-Path $WorkRoot $runtime
if (-not (Test-Path -LiteralPath $env:MUSICDL_SHERPA_AAR)) {
  if ($Offline) { throw "Missing verified Android runtime in WorkRoot: $runtime" }
  Invoke-WebRequest -Uri "https://github.com/k2-fsa/sherpa-onnx/releases/download/v1.13.8/$runtime" -OutFile $env:MUSICDL_SHERPA_AAR
}
if ((Get-FileHash -LiteralPath $env:MUSICDL_SHERPA_AAR).Hash -ne 'b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471') {
  throw 'sherpa-onnx runtime checksum mismatch'
}

New-Item -ItemType Directory -Path $javaTemp -Force | Out-Null
$inputs = 'settings.gradle', 'build.gradle', 'gradle.properties', 'AndroidManifest.xml', 'src', 'res', 'assets', 'phone'
foreach ($inputPath in $inputs) {
  Copy-Item -LiteralPath (Join-Path $PSScriptRoot $inputPath) -Destination $stage -Recurse
}

Push-Location $stage
try {
  $jvmOptions = '-Dorg.gradle.jvmargs=-Xmx2g -Dfile.encoding=UTF-8 -Djava.io.tmpdir="' + $javaTemp.Replace('\', '/') + '"'
  $options = @('-Dorg.gradle.native=false', $jvmOptions, '--console=plain', '--no-daemon')
  if ($Arm64) { $options += '-PphoneArm64' }
  if ($Offline) { $options += '--offline' }
  Invoke-Checked $Gradle ($options + 'assembleRelease')
} finally {
  Pop-Location
}

$unsigned = Join-Path $stage 'build\outputs\apk\release\musicdl-phone-release-unsigned.apk'
$aligned = Join-Path $stage 'aligned.apk'
$signed = Join-Path $stage 'musicdl.apk'
$zipalign = Join-Path $buildTools 'zipalign.exe'
$apksigner = Join-Path $buildTools 'apksigner.bat'

if (-not (Test-Path -LiteralPath $projectKey -PathType Leaf)) {
  Invoke-Checked (Join-Path $Jdk 'bin\keytool.exe') @('-genkeypair', '-keystore', $projectKey, '-storetype', 'PKCS12',
    '-storepass', 'android', '-keypass', 'android', '-alias', 'musicdl-local', '-keyalg', 'RSA', '-keysize', '2048',
    '-validity', '10000', '-dname', 'CN=musicdl Local Build', '-noprompt')
}
Invoke-Checked $zipalign @('-P', '16', '-f', '4', $unsigned, $aligned)
Invoke-Checked $apksigner @('sign', '--ks', $projectKey, '--ks-key-alias', 'musicdl-local',
  '--ks-pass', 'pass:android', '--out', $signed, $aligned)
Invoke-Checked $apksigner @('verify', '--verbose', '--min-sdk-version', '29', $signed)
Invoke-Checked $zipalign @('-c', '-P', '16', '4', $signed)
Copy-Item -LiteralPath $signed -Destination $apk -Force
Get-Item -LiteralPath $apk | Format-List FullName, Length
