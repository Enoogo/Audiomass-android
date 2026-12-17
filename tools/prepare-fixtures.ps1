param([string]$Root = 'D:\AndroidDevelopment\AudioMass-fixtures')
$ErrorActionPreference = 'Stop'
$tones = Join-Path $Root 'tones'
New-Item -ItemType Directory -Force -Path $tones | Out-Null

function New-AudioMassTone([string]$Name, [int]$Rate, [string[]]$Options) {
    $file = Join-Path $tones $Name
    if (Test-Path -LiteralPath $file) {throw "Choose a fresh fixture directory. File exists at $file"}
    ffmpeg -v error -n -f lavfi -i "sine=frequency=440:duration=1:sample_rate=$Rate" @Options $file
    if ($LASTEXITCODE) { throw "Cannot create $file" }
}
foreach ($ext in 'aac','m4a','mp4','voc','aiff','flac','ogg','opus','au','w64','mp3','wav','caf') {
    New-AudioMassTone "test.$ext" 44100 @()
}
foreach ($ext in '3gp','amr') {
    New-AudioMassTone "test.$ext" 8000 @('-c:a','libopencore_amrnb')
}
New-AudioMassTone 'alac.caf' 44100 @('-c:a','alac')
New-AudioMassTone 'test.sf' 44100 @('-f','ircam')
