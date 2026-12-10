param(
  [string]$Jdk = 'D:\X\nineask\tools\jdk\jdk-17.0.2',
  [string]$BuildTools = 'D:\X\nineask\tools\sdk\build-tools\android-14',
  [string]$AndroidJar = (Join-Path $env:LOCALAPPDATA 'NineAI-build\platforms\android-35\android.jar')
)
$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$temp = Join-Path 'D:\X' ('musicdl-apk-build-' + [guid]::NewGuid().ToString('N'))
$classes = Join-Path $temp 'classes'
$dex = Join-Path $temp 'dex'
$unsigned = Join-Path $temp 'unsigned.apk'
$aligned = Join-Path $temp 'aligned.apk'
$compiled = Join-Path $temp 'resources.zip'
$apk = Join-Path $project 'musicdl-音乐.apk'
$projectKey = Join-Path $project 'dev-signing.p12'
$keystore = Join-Path $temp 'dev-signing.p12'
$package = Join-Path $temp 'musicdl.apk'
$staged = Join-Path $temp 'source'
$env:JAVA_HOME = $Jdk
$env:PATH = "$(Join-Path $Jdk 'bin');$env:PATH"

function Invoke-Checked([string]$Tool, [string[]]$Arguments) {
  if (-not (Test-Path -LiteralPath $Tool -PathType Leaf)) { throw "Missing build tool: $Tool" }
  & $Tool @Arguments
  if ($LASTEXITCODE -ne 0) { throw "Failed with exit code $($LASTEXITCODE): $Tool" }
}

New-Item -ItemType Directory -Path $temp,$classes,$dex,$staged -Force | Out-Null
Copy-Item -LiteralPath (Join-Path $project 'AndroidManifest.xml'),(Join-Path $project 'res'),(Join-Path $project 'src'),(Join-Path $project 'assets') -Destination $staged -Recurse
if (Test-Path -LiteralPath $projectKey) { Copy-Item -LiteralPath $projectKey -Destination $keystore }
if (-not (Test-Path -LiteralPath $AndroidJar -PathType Leaf)) { throw "Missing Android platform: $AndroidJar" }
Invoke-Checked (Join-Path $BuildTools 'aapt2.exe') @('compile','--dir',(Join-Path $staged 'res'),'-o',$compiled)
Invoke-Checked (Join-Path $BuildTools 'aapt2.exe') @('link','-I',$AndroidJar,'--manifest',(Join-Path $staged 'AndroidManifest.xml'),'-A',(Join-Path $staged 'assets'),'-o',$unsigned,$compiled)
$sources = @(Get-ChildItem -LiteralPath (Join-Path $staged 'src') -Recurse -File -Filter '*.java' | ForEach-Object FullName)
Invoke-Checked (Join-Path $Jdk 'bin\javac.exe') (@('--release','8','-encoding','UTF-8','-classpath',$AndroidJar,'-d',$classes) + $sources)
$classFiles = @(Get-ChildItem -LiteralPath $classes -Recurse -File -Filter '*.class' | ForEach-Object FullName)
Invoke-Checked (Join-Path $BuildTools 'd8.bat') (@('--min-api','29','--lib',$AndroidJar,'--output',$dex) + $classFiles)
Invoke-Checked (Join-Path $Jdk 'bin\jar.exe') @('uf',$unsigned,'-C',$dex,'classes.dex')
Invoke-Checked (Join-Path $BuildTools 'zipalign.exe') @('-f','4',$unsigned,$aligned)
if (-not (Test-Path -LiteralPath $keystore)) {
  Invoke-Checked (Join-Path $Jdk 'bin\keytool.exe') @('-genkeypair','-keystore',$keystore,'-storetype','PKCS12','-storepass','android',
    '-keypass','android','-alias','musicdl-local','-keyalg','RSA','-keysize','2048','-validity','10000','-dname','CN=musicdl Local Build','-noprompt')
}
Invoke-Checked (Join-Path $BuildTools 'apksigner.bat') @('sign','--ks',$keystore,'--ks-key-alias','musicdl-local','--ks-pass','pass:android','--out',$package,$aligned)
Invoke-Checked (Join-Path $BuildTools 'apksigner.bat') @('verify','--verbose','--min-sdk-version','29',$package)
Invoke-Checked (Join-Path $BuildTools 'zipalign.exe') @('-c','4',$package)
Copy-Item -LiteralPath $package -Destination $apk -Force
if (-not (Test-Path -LiteralPath $projectKey)) { Copy-Item -LiteralPath $keystore -Destination $projectKey }
Get-Item -LiteralPath $apk | Format-List FullName,Length





