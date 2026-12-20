"""Build one-second external decoder fixtures with Python SoundFile and NumPy."""
from pathlib import Path
import sys
import numpy as np
import soundfile as sf

root = Path(sys.argv[1])
for name in ("tones","sd2","raw"):
    (root/name).mkdir(exist_ok=True,parents=True)
for extension,fmt,bits,rate in [
    ("htk","HTK","PCM_16",16000),("mat4","MAT4","FLOAT",44100),("mat5","MAT5","PCM_16",44100),
    ("paf","PAF","PCM_24",48000),("pvf","PVF","PCM_16",22050),("iff","SVX","PCM_S8",22050),
    ("svx","SVX","PCM_16",44100),("xi","XI","DPCM_16",44100),("snd","AU","PCM_16",44100),
    ("aif","AIFF","PCM_16",44100),("aifc","AIFF","FLOAT",44100),
    ("sd2","SD2","PCM_24",44100),("raw","RAW","PCM_16",44100),("pcm","RAW","PCM_16",44100),
]:
    folder = "sd2" if fmt=="SD2" else "raw" if fmt=="RAW" else "tones"
    file = root/folder/f"legacy.{extension}"
    if file.exists(): raise FileExistsError(file)
    data=.4*np.sin(2*np.pi*np.arange(rate)*440/rate)
    sf.write(file,data,rate,format=fmt,subtype=bits)
    print(extension,file.stat().st_size, sf.info(file) if fmt!="RAW" else "S16LE")
    if fmt=="SD2":
        # Android's asset merger skips dotfiles.
        (file.parent/"legacy.rsrc").write_bytes((file.parent/"._legacy.sd2").read_bytes())
