param(
    [Parameter(Mandatory=$true)]
    [string]$TablePath,
    [string]$RomPath
)

$ErrorActionPreference = "Stop"
$sdk = Join-Path $env:LOCALAPPDATA "Android\Sdk"
$adb = Join-Path $sdk "platform-tools\adb.exe"

if (-not (Test-Path $adb)) { throw "ADB not found at $adb" }
if (-not (Test-Path $TablePath)) { throw "Table file not found: $TablePath" }

# Destination directories on Quest storage
$destTables = "/sdcard/Android/data/org.vpinball.vpinball_bgfx/files/tables"
$destRoms = "/sdcard/Android/data/org.vpinball.vpinball_bgfx/files/pinmame/roms"

Write-Host "Creating Quest target directories..."
& $adb shell "mkdir -p $destTables $destRoms"

Write-Host "Pushing table $TablePath..."
& $adb push $TablePath "$destTables/"

if ($RomPath) {
    if (-not (Test-Path $RomPath)) { throw "ROM file not found: $RomPath" }
    Write-Host "Pushing ROM $RomPath..."
    & $adb push $RomPath "$destRoms/"
}

Write-Host "Finished transferring pinball files to Quest!"
