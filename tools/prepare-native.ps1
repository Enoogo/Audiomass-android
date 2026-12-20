param([string]$native = 'D:\AndroidDevelopment\AudioMass-native')
$ErrorActionPreference='Stop'
$packages = @(
    @('lame','https://github.com/lameproject/lame.git','1f5cc9487284d5950343aa5d4f70de433468070a',@('libmp3lame','include','COPYING','LICENSE','config.h.in','configMS.h')),
    @('rnnoise','https://github.com/xiph/rnnoise.git','6cbfd53eb348a8d394e0757b4025c6ded34eb2b6',@('src','include','COPYING','AUTHORS','Makefile.am'))
)
foreach($pkg in $packages) {
    $dir=Join-Path $native $pkg[0]
    if(!(Test-Path -LiteralPath $dir)){
        git init -q $dir
        git -C $dir remote add origin $pkg[1]
    }
    git -C $dir fetch --depth 1 --filter=blob:none origin $pkg[2]
    if($LASTEXITCODE -ne 0) {throw 'Source fetch failed'}
    if ((git -C $dir status --porcelain) -and (git -C $dir rev-parse --verify HEAD 2>$null)) { throw 'Local source edits detected' }
    git -C $dir sparse-checkout init --no-cone
    git -C $dir sparse-checkout set --no-cone -- $pkg[3]
    git -C $dir checkout --detach FETCH_HEAD
    if($LASTEXITCODE -ne 0) {throw 'Sparse checkout failed'}
}

# Full source trees for building the independent libsndfile shared library.
foreach ($pkg in @(
    @('signalsmith-stretch','Signalsmith-Audio/signalsmith-stretch','a670068d9aeb64913331d5cc29337b19a457a7df'),
    @('linear','Signalsmith-Audio/linear','7bb1c8f36794d6980080ce817c91f8da8fe56a66'),
    @('sndfile-current','libsndfile/libsndfile','9d22c2a71d06a2d23c6c2e1bf55a4b806368f25a'),
    @('ogg','xiph/ogg','be05b13e98b048f0b5a0f5fa8ce514d56db5f822'),
    @('vorbis','xiph/vorbis','0657aee69dec8508a0011f47f3b69d7538e9d262'),
    @('opus','xiph/opus','22244de5a79bd1d6d623c32e72bf1954b56235be'),
    @('flac','xiph/flac','1507800de4b70e21be71f38caa0d9079d0bc6e45')
)) {
    $dir=Join-Path $native $pkg[0]
    if (!(Test-Path -LiteralPath $dir)) {
        git init -q $dir
        git -C $dir remote add origin "https://github.com/$($pkg[1]).git"
    }
    if (git -C $dir status --porcelain) { throw "Local edits in $dir" }
    git -C $dir fetch --depth 1 origin $pkg[2]
    if ($LASTEXITCODE) { throw "Cannot fetch $dir" }
    git -C $dir checkout --detach $pkg[2]
    if ($LASTEXITCODE) { throw "Cannot check out $dir" }
}
