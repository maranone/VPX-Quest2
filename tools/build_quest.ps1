param(
    [ValidateSet("Debug", "Release")]
    [string]$Configuration = "Debug",
    [switch]$Install,
    [switch]$Launch
)

$ErrorActionPreference = "Stop"
$root = $PSScriptRoot
$vpxRoot = Join-Path $root "vpinball"
$androidRoot = Join-Path $vpxRoot "apps\android"
$studio = "C:\Program Files\Android\Android Studio"
$sdk = Join-Path $env:LOCALAPPDATA "Android\Sdk"
$javaHome = Join-Path $studio "jbr"
$adb = Join-Path $sdk "platform-tools\adb.exe"

if (-not (Test-Path (Join-Path $javaHome "bin\java.exe"))) { throw "Android Studio JBR not found: $javaHome" }
if (-not (Test-Path $sdk)) { throw "Android SDK not found: $sdk" }

$env:JAVA_HOME = $javaHome
$env:PATH = "$javaHome\bin;$env:PATH"

# Ensure local.properties
$localProps = Join-Path $androidRoot "local.properties"
$escapedSdk = $sdk -replace '\\', '\\'
Set-Content -Path $localProps -Value "sdk.dir=$escapedSdk"

Push-Location $androidRoot
try {
    $task = if ($Configuration -eq "Release") { "assembleQuestRelease" } else { "assembleQuestDebug" }
    Write-Host "Running Gradle build task: $task..."
    & .\gradlew.bat $task
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed with exit code $LASTEXITCODE" }

    if ($Install) {
        $apk = if ($Configuration -eq "Release") {
            Get-ChildItem -Path "app\build\outputs\apk\quest\release\*.apk" | Select-Object -First 1 -ExpandProperty FullName
        } else {
            Get-ChildItem -Path "app\build\outputs\apk\quest\debug\*.apk" | Select-Object -First 1 -ExpandProperty FullName
        }
        if (-not $apk -or -not (Test-Path $apk)) {
            throw "Built APK not found in app\build\outputs\apk\quest!"
        }
        Write-Host "Installing $apk to Quest..."
        & $adb install -r $apk
        if ($LASTEXITCODE -ne 0) { throw "ADB install failed" }

        if ($Launch) {
            Write-Host "Launching VPinball on Quest..."
            & $adb shell am start -n org.vpinball.vpinball_bgfx/org.vpinball.app.VPinballActivity
        }
    }
} finally {
    Pop-Location
}
