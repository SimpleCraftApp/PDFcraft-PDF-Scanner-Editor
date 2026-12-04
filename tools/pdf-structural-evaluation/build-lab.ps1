$ErrorActionPreference = 'Stop'
$repository = (Resolve-Path (Join-Path $PSScriptRoot '../../')).Path
$gradle = Join-Path $repository 'gradlew.bat'
$project = Join-Path $PSScriptRoot 'android'
$work = Join-Path $PSScriptRoot 'work'
$source = Join-Path $work 'source'
$notices = Join-Path $work 'notices'
$artifacts = Join-Path $work 'artifacts'
New-Item -ItemType Directory -Path $notices,$artifacts -Force | Out-Null
$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$ndk = Join-Path $sdk 'ndk\28.2.13676358'
$qpdf = Join-Path $source 'qpdf-534fa9a3c02378ea4725d9361dde16bf3d3d3d32'
$jpeg = Join-Path $source 'libjpeg-turbo-3.2.1'
$files = @{
    'QPDF-LICENSE.txt' = Join-Path $qpdf 'LICENSE.txt'
    'QPDF-NOTICE.txt' = Join-Path $qpdf 'NOTICE.md'
    'zlib-LICENSE.txt' = Join-Path $source 'zlib-1.4/LICENSE'
    'libjpeg-turbo-LICENSE.txt' = Join-Path $jpeg 'LICENSE.md'
    'IJG-README.txt' = Join-Path $jpeg 'README.ijg'
    'NDK-NOTICE.txt' = Join-Path $ndk 'NOTICE'
    'NDK-toolchain-NOTICE.txt' = Join-Path $ndk 'NOTICE.toolchain'
}
foreach ($name in $files.Keys) {
    Copy-Item -LiteralPath $files[$name] -Destination (Join-Path $notices $name)
}
foreach ($abi in @('arm64-v8a','x86_64','armeabi-v7a')) {
    if (!(Test-Path -LiteralPath (Join-Path $work "jniLibs/$abi/libpdfcraft_structural.so"))) {
        throw "Build the $abi library before packaging the lab."
    }
}
function Run-Gradle([string[]]$Arguments) {
    & $gradle --offline -p $project --console=plain @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Gradle failed ($LASTEXITCODE)" }
}
function Save-Apk([string]$Directory, [string]$Name) {
    $path = Join-Path $project "build/outputs/apk/$Directory"
    $apk = @(Get-ChildItem -LiteralPath $path -Filter '*.apk')
    if ($apk.Count -ne 1) { throw "Expected one APK under $path" }
    Copy-Item -LiteralPath $apk[0].FullName -Destination (Join-Path $artifacts $Name)
}
Run-Gradle @('testDebugUnitTest','lintDebug','assembleDebug','assembleRelease','assembleDebugAndroidTest')
Save-Apk 'debug' 'structural-lab-debug.apk'
Save-Apk 'release' 'structural-lab-release-unsigned.apk'
Save-Apk 'androidTest/debug' 'structural-lab-androidTest.apk'
Run-Gradle @('-PstructuralAbi=arm64-v8a','assembleRelease','bundleRelease')
Save-Apk 'release' 'structural-lab-arm64-release-unsigned.apk'
$aab = @(Get-ChildItem -LiteralPath (Join-Path $project 'build/outputs/bundle/release') -Filter '*.aab')
if ($aab.Count -ne 1) { throw 'Expected one ARM64 app bundle' }
Copy-Item -LiteralPath $aab[0].FullName -Destination (Join-Path $artifacts 'structural-lab-arm64-release.aab')
