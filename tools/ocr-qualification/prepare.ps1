param(
    [string]$Aar = 'C:/Users/ADMIN/Documents/Codex/AndroidDev/Source/ocr-privacy-evidence/tesseract4android-4.9.0.aar',
    [string]$Notices = 'C:/Users/ADMIN/Documents/Codex/AndroidDev/Source/ocr-privacy-evidence/latin/licenses/tesseract'
)
$ErrorActionPreference = 'Stop'
$work = Join-Path $PSScriptRoot 'work'
$revision = '87416418657359cb625c412a48b6e1d6d41c29bd'
$files = @{
    'eng' = '7D4322BD2A7749724879683FC3912CB542F19906C83BCC1A52132556427170B2'
    'fra' = 'CED037562E8C80C13122DECE28DD477D399AF80911A28791A66A63AC1E3445CA'
    'hin' = '4C73FFC59D497C186B19D1E90F5D721D678EA6B2E277B719BEE4E2AF12271825'
}
$noticePins = @{
    'leptonica.txt' = '87829ABB5BBB00B55A107365DA89E9A33F86C4250169E5A1E5588505BE7D5806'
    'libjpeg.txt' = '7C25493A9F64FED34D01445467341BDA77BC1CDBECCBE33558659EF173FB9FF2'
    'libpng.txt' = '16D9DAAAFBF63A31A5BDC91D4600972548FEF5AAA1244202393288DBD079C49A'
    'tessdata_fast.txt' = 'CFC7749B96F63BD31C3C42B5C471BF756814053E847C10F3EB003417BC523D30'
    'tesseract.txt' = 'CFC7749B96F63BD31C3C42B5C471BF756814053E847C10F3EB003417BC523D30'
    'wrapper.txt' = 'C71D239DF91726FC519C6EB72D318EC65820627232B2F796219E87DCF35D0AB4'
}
function Assert-Hash([string]$File, [string]$Hash) {
    if (!(Test-Path -LiteralPath $File -PathType Leaf) -or (Get-FileHash -LiteralPath $File -Algorithm SHA256).Hash -cne $Hash) {
        throw "Expected pinned bytes in $File"
    }
}
New-Item -ItemType Directory -Force "$work/assets/tessdata", "$work/assets/licenses", "$work/models", "$work/test-assets/ocr" | Out-Null
Assert-Hash $Aar 'BCE5D6413A1A5AE3D7240033FBBC851BA3217D0A08D9769400E17A077F42CB2A'
Copy-Item -LiteralPath $Aar -Destination "$work/tesseract4android-4.9.0.aar"
foreach ($name in $noticePins.Keys) {
    $file = Join-Path $Notices $name
    Assert-Hash $file $noticePins[$name]
    Copy-Item -LiteralPath $file -Destination "$work/assets/licenses/$name"
}
foreach ($language in $files.Keys) {
    $name = "$language.traineddata"
    $path = Join-Path "$work/models" $name
    if (!(Test-Path -LiteralPath $path)) {
        $pending = "$path.part"
        $url = "https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/$revision/$name"
        Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $pending -TimeoutSec 45
        Assert-Hash $pending $files[$language]
        Move-Item -LiteralPath $pending -Destination $path
    }
    Assert-Hash $path $files[$language]
    if ($language -eq 'eng') { Copy-Item -LiteralPath $path -Destination "$work/assets/tessdata/$name" }
    else { Copy-Item -LiteralPath $path -Destination "$work/test-assets/ocr/$name" }
}
Write-Output "Verified local OCR engine, notices and model revision $revision."
