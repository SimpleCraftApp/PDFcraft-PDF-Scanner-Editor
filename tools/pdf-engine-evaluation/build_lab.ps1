$ErrorActionPreference = 'Stop'
$lab = $PSScriptRoot
$repository = (Resolve-Path (Join-Path $lab '..\..')).Path
$wrapper = Join-Path $repository 'gradlew.bat'
$project = Join-Path $lab 'android'
$outputs = Join-Path $project 'build\outputs\apk'
$work = Join-Path $lab 'work'
New-Item -ItemType Directory -Path $work -Force | Out-Null

function Invoke-LabBuild([string[]]$Tasks) {
    & $wrapper -p $project --offline --console=plain @Tasks
    if ($LASTEXITCODE -ne 0) { throw "Lab build failed: $LASTEXITCODE" }
}

function Save-LabApk([string]$Variant, [string]$Name) {
    $file = Get-ChildItem (Join-Path $outputs $Variant) -Filter '*.apk'
    if (@($file).Count -ne 1) { throw "Expected exactly one $Variant APK" }
    Copy-Item -LiteralPath $file.FullName -Destination (Join-Path $work $Name)
}

Invoke-LabBuild @('assembleDebug', 'assembleRelease')
Save-LabApk 'debug' 'platform-debug.apk'
Save-LabApk 'release' 'platform-release-unsigned.apk'

Invoke-LabBuild @('-PpdfiumLab=true', 'assembleDebug', 'assembleRelease')
Save-LabApk 'debug' 'pdfium-universal-debug.apk'
Save-LabApk 'release' 'pdfium-universal-release-unsigned.apk'

Invoke-LabBuild @('-PpdfiumLab=true', '-PpdfiumLabAbi=arm64-v8a', 'assembleRelease')
Save-LabApk 'release' 'pdfium-arm64-release-unsigned.apk'
