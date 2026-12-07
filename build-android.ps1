param(
  [switch]$Lint,
  [switch]$Tests
)
$ErrorActionPreference = 'Stop'
$project = $PSScriptRoot
$parent = Split-Path $project -Parent
$toolsRoot = Join-Path $parent '.tools'
$jdk = Join-Path $toolsRoot 'jdk-17.0.17+10'
$gradle = Join-Path $toolsRoot 'gradle-8.9\bin\gradle.bat'
$sdk = Join-Path $toolsRoot 'android-sdk'
$buildTools = Join-Path $sdk 'build-tools\35.0.0'
foreach ($required in @((Join-Path $jdk 'bin\java.exe'), $gradle, (Join-Path $sdk 'platforms\android-35\android.jar'), (Join-Path $buildTools 'apksigner.bat'))) {
  if (-not (Test-Path -LiteralPath $required)) { throw ('Missing build tool: ' + $required + '. Run the parent build-android.ps1 once to prepare the shared toolchain.') }
}
$env:JAVA_HOME = $jdk
$env:GRADLE_USER_HOME = Join-Path $toolsRoot 'gradle-home'
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:ANDROID_USER_HOME = Join-Path $toolsRoot 'android-home'
$aapt2 = Join-Path $buildTools 'aapt2.exe'
$tasks = @('assembleDebug')
if ($Tests) { $tasks += 'compileDebugUnitTestJavaWithJavac' }
if ($Lint) { $tasks += 'lintDebug' }
Push-Location -LiteralPath $project
try {
  & $gradle -p (Join-Path $project 'android') @tasks --no-daemon --console=plain "-Pandroid.aapt2FromMavenOverride=$aapt2"
  if ($LASTEXITCODE -ne 0) { throw 'Android build failed; review the Gradle errors above.' }
  if ($Tests) {
    # This environment cannot run Gradle's forked test worker (piped stdio is blocked),
    # so unit tests are compiled by Gradle and executed directly with JUnitCore.
    $junit = (Get-ChildItem (Join-Path $toolsRoot 'gradle-home\caches\modules-2\files-2.1\junit\junit') -Recurse -Filter 'junit-4.13.2.jar' | Select-Object -First 1).FullName
    $hamcrest = (Get-ChildItem (Join-Path $toolsRoot 'gradle-home\caches\modules-2\files-2.1\org.hamcrest\hamcrest-core') -Recurse -Filter 'hamcrest-core-1.3.jar' | Select-Object -First 1).FullName
    if (-not $junit -or -not $hamcrest) { throw 'JUnit jars are missing from the Gradle cache; run without -Tests once so Gradle resolves them.' }
    $appClasses = Join-Path $project 'android\app\build\intermediates\javac\debug\compileDebugJavaWithJavac\classes'
    $testClasses = Join-Path $project 'android\app\build\intermediates\javac\debugUnitTest\compileDebugUnitTestJavaWithJavac\classes'
    $classes = @(Get-ChildItem (Join-Path $project 'android\app\src\test\java\local\douyindl') -Filter '*Test.java' | ForEach-Object { 'local.douyindl.' + $_.BaseName })
    & (Join-Path $jdk 'bin\java.exe') -cp "$appClasses;$testClasses;$junit;$hamcrest" org.junit.runner.JUnitCore @classes
    if ($LASTEXITCODE -ne 0) { throw 'Android unit tests failed.' }
  }
  $apk = Join-Path $project 'android\app\build\outputs\apk\debug\app-debug.apk'
  & (Join-Path $buildTools 'apksigner.bat') verify --verbose $apk
  if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
  $dist = Join-Path $project 'dist'
  New-Item -ItemType Directory -Path $dist -Force | Out-Null
  $output = Join-Path $dist 'douyin-downloader-android-0.1.2.apk'
  Copy-Item -LiteralPath $apk -Destination $output -Force
  Write-Host ('APK ready: ' + $output) -ForegroundColor Green
  Get-FileHash -LiteralPath $output -Algorithm SHA256
} finally { Pop-Location }
