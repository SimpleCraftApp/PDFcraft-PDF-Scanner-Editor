param(
    [ValidateSet('arm64-v8a', 'x86_64', 'armeabi-v7a', 'windows-x64')]
    [string[]]$Target = @('arm64-v8a', 'x86_64', 'armeabi-v7a'),
    [ValidateRange(1, 12)][int]$Jobs = 6,
    [switch]$LibraryOnly
)

$ErrorActionPreference = 'Stop'
$work = Join-Path $PSScriptRoot 'work'
$archives = Join-Path $work 'downloads'
$source = Join-Path $work 'source'
$qpdfVersion = '12.4.3'
$pins = @(
    @{name="qpdf-$qpdfVersion"; directory="qpdf-$qpdfVersion"; url="https://github.com/qpdf/qpdf/releases/download/v$qpdfVersion/qpdf-$qpdfVersion.tar.gz"; sha='C65364F01A47BDBBE3347288FCB47974138192B780827EF815FC677429733563'},
    @{name='zlib'; directory='zlib-1.4'; url='https://github.com/madler/zlib/releases/download/v1.4/zlib-1.4.tar.gz'; sha='02DD159783677A749C04ADBDD02B55B8A2BCC7E054F51B76B549199A916AD584'},
    @{name='jpeg'; directory='libjpeg-turbo-3.2.1'; url='https://github.com/libjpeg-turbo/libjpeg-turbo/releases/download/3.2.1/libjpeg-turbo-3.2.1.tar.gz'; sha='C27AD72A68DA151177929AA969AE773A2DA5AC2AF9CE946079314FDAC8CECE7F'}
)
New-Item -ItemType Directory -Path $archives,$source -Force | Out-Null
foreach ($pin in $pins) {
    $archive = Join-Path $archives ($pin.name + '.tar.gz')
    if (!(Test-Path -LiteralPath $archive)) {
        $partial = "$archive.part"
        Invoke-WebRequest -UseBasicParsing -Uri $pin.url -OutFile $partial -TimeoutSec 120
        if ((Get-FileHash -LiteralPath $partial).Hash -ne $pin.sha) { throw "Archive checksum mismatch for $($pin.name)" }
        Move-Item -LiteralPath $partial -Destination $archive
    }
    if ((Get-FileHash -LiteralPath $archive).Hash -ne $pin.sha) { throw "Archive checksum mismatch for $($pin.name)" }
    $verified = Join-Path $source ($pin.directory + '.verified')
    if (!(Test-Path -LiteralPath $verified)) {
        & tar.exe -xf $archive -C $source
        if ($LASTEXITCODE -ne 0) { throw "Extraction failed for $($pin.name)" }
        Set-Content -LiteralPath $verified -Value $pin.sha
    }
}
$sdk = $env:ANDROID_HOME
if (!$sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$cmakeDir = Join-Path $sdk 'cmake\3.22.1\bin'
$cmake = Join-Path $cmakeDir 'cmake.exe'
$ninja = Join-Path $cmakeDir 'ninja.exe'
$toolchain = Join-Path $sdk 'ndk\28.2.13676358\build\cmake\android.toolchain.cmake'

function Invoke-CMake([string[]]$Arguments) {
    & $cmake @Arguments
    if ($LASTEXITCODE -ne 0) { throw "CMake failed ($LASTEXITCODE)" }
}

foreach ($abi in $Target) {
    $root = Join-Path $work "build/$abi"
    $prefix = Join-Path $root 'deps'
    $zlib = Join-Path $source 'zlib-1.4'
    $jpeg = Join-Path $source 'libjpeg-turbo-3.2.1'
    $qpdf = Join-Path $source "qpdf-$qpdfVersion"
    $common = @('-G','Ninja',"-DCMAKE_MAKE_PROGRAM=$ninja",'-DCMAKE_BUILD_TYPE=RelWithDebInfo',
        '-DCMAKE_POSITION_INDEPENDENT_CODE=ON')
    $qflags = @()
    if ($abi -ne 'windows-x64') {
        $common += @("-DCMAKE_TOOLCHAIN_FILE=$toolchain","-DANDROID_ABI=$abi",'-DANDROID_PLATFORM=android-29',
            '-DANDROID_STL=c++_static','-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON',
            '-DCMAKE_C_FLAGS=-fvisibility=hidden -ffunction-sections -fdata-sections',
            '-DCMAKE_CXX_FLAGS=-fPIC -fvisibility=hidden -ffunction-sections -fdata-sections')
    } else {
        if (!(Get-Command cl.exe -ErrorAction SilentlyContinue)) { throw 'Run the Windows target from the installed x64 Visual Studio developer environment.' }
        $common += @('-DCMAKE_C_COMPILER=cl','-DCMAKE_CXX_COMPILER=cl')
    }
    Invoke-CMake (@('-S',$zlib,'-B',(Join-Path $root 'zlib'),"-DCMAKE_INSTALL_PREFIX=$prefix",
        '-DZLIB_BUILD_SHARED=OFF','-DZLIB_BUILD_STATIC=ON','-DZLIB_BUILD_TESTING=OFF') + $common)
    Invoke-CMake @('--build',(Join-Path $root 'zlib'),'--target','install','--parallel',"$Jobs")
    Invoke-CMake (@('-S',$jpeg,'-B',(Join-Path $root 'jpeg'),"-DCMAKE_INSTALL_PREFIX=$prefix","-DCMAKE_INSTALL_LIBDIR=lib",
        '-DENABLE_SHARED=OFF','-DENABLE_STATIC=ON','-DWITH_SIMD=OFF','-DWITH_TURBOJPEG=OFF',
        '-DWITH_TOOLS=OFF','-DWITH_TESTS=OFF') + $common)
    Invoke-CMake @('--build',(Join-Path $root 'jpeg'),'--target','install','--parallel',"$Jobs")
    $zArchive = Get-ChildItem (Join-Path $prefix 'lib') -File | Where-Object { $_.BaseName -match '^(lib)?z(_static|s)?$' } | Select-Object -First 1
    $jArchive = Get-ChildItem (Join-Path $prefix 'lib') -File | Where-Object { $_.BaseName -match '^(lib)?jpeg(-static)?$' } | Select-Object -First 1
    if (!$zArchive -or !$jArchive) { throw 'Expected pinned dependency archives were not installed' }
    $include = Join-Path $prefix 'include'
    $qbuild = Join-Path $root "qpdf-$qpdfVersion"
    Invoke-CMake (@('-S',$qpdf,'-B',$qbuild,'-DBUILD_SHARED_LIBS=OFF','-DBUILD_STATIC_LIBS=ON',
        '-DBUILD_DOC=OFF','-DINSTALL_MANUAL=OFF','-DINSTALL_EXAMPLES=OFF','-DUSE_IMPLICIT_CRYPTO=OFF',
        '-DREQUIRE_CRYPTO_NATIVE=ON','-DUSE_INSECURE_RANDOM=OFF','-DSKIP_OS_SECURE_RANDOM=OFF',
        '-DPKG_CONFIG_EXECUTABLE=',"-DZLIB_H_PATH=$include","-DZLIB_LIB_PATH=$($zArchive.FullName)",
        "-DLIBJPEG_H_PATH=$include","-DLIBJPEG_LIB_PATH=$($jArchive.FullName)") + $common)
    Invoke-CMake @('--build',$qbuild,'--target','libqpdf','--parallel',"$Jobs")
    if (!$LibraryOnly) {
        $qArchive = Get-ChildItem (Join-Path $qbuild 'libqpdf') -File | Where-Object { $_.Name -match '^(lib)?qpdf\.(a|lib)$' } | Select-Object -First 1
        if (!$qArchive) { throw 'Expected QPDF static archive is missing' }
        $bridge = Join-Path $root 'bridge'
        Invoke-CMake (@('-S',(Join-Path $PSScriptRoot 'native'),'-B',$bridge,
            "-DQPDF_SOURCE=$qpdf","-DQPDF_BUILD=$qbuild","-DQPDF_ARCHIVE=$($qArchive.FullName)",
            "-DZLIB_ARCHIVE=$($zArchive.FullName)","-DJPEG_ARCHIVE=$($jArchive.FullName)","-DCODEC_INCLUDE=$include") + $common)
        Invoke-CMake @('--build',$bridge,'--parallel',"$Jobs")
        if ($abi -ne 'windows-x64') {
            $out = Join-Path $work "jniLibs/$abi"
            New-Item -ItemType Directory -Path $out -Force | Out-Null
            Copy-Item -LiteralPath (Join-Path $bridge 'libpdfcraft_structural.so') -Destination $out
            Set-Content -LiteralPath (Join-Path $out 'qpdf-version.txt') -Value $qpdfVersion
        }
    }
}
