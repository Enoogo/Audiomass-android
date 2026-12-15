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
