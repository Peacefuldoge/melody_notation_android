param(
    [string]$Task = "assembleDebug",
    [string]$JdkHome = "C:\Users\student\Work\.android-build-tools\jdk17",
    [string]$GradleHome = "C:\Users\student\Work\.android-build-tools\gradle-8.7",
    [string]$AndroidSdk = "$env:LOCALAPPDATA\Android\Sdk",
    [string]$BuildPython = "C:\Users\student\Work\miniforge3\envs\eeg_agent\python.exe"
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path (Join-Path $JdkHome "bin\java.exe"))) {
    throw "JDK 17 not found at $JdkHome"
}
if (-not (Test-Path (Join-Path $GradleHome "bin\gradle.bat"))) {
    throw "Gradle 8.7 not found at $GradleHome"
}
if (-not (Test-Path $AndroidSdk)) {
    throw "Android SDK not found at $AndroidSdk"
}
if (-not (Test-Path $BuildPython)) {
    throw "Python 3.11 not found at $BuildPython"
}

$env:JAVA_HOME = $JdkHome
$env:ANDROID_HOME = $AndroidSdk
$env:ANDROID_SDK_ROOT = $AndroidSdk
$env:PATH = "$(Join-Path $JdkHome 'bin');$(Join-Path $GradleHome 'bin');$env:PATH"

Push-Location $PSScriptRoot
try {
    & (Join-Path $GradleHome "bin\gradle.bat") $Task --no-daemon "-PbuildPython=$BuildPython"
    if ($LASTEXITCODE -ne 0) {
        exit $LASTEXITCODE
    }
    $apk = Join-Path $PSScriptRoot "app\build\outputs\apk\debug\app-debug.apk"
    if (Test-Path $apk) {
        Write-Host ""
        Write-Host "Build succeeded! Debug APK:" -ForegroundColor Green
        Write-Host "  $apk" -ForegroundColor Cyan
    }
} finally {
    Pop-Location
}
