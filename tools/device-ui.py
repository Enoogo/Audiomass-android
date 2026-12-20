"""Drive the editor in a dedicated, disposable Android emulator for acceptance checks.

Example with ANDROID_SERIAL set to your emulator:
python tools/device-ui.py --output Pictures home wait=3 shot=start tap=AudioMass shot=about
"""
import argparse
import os
import pathlib
import re
import subprocess
import time
from xml.etree import ElementTree as ET

package = "io.github.enoogo.audiomass"
serial = os.environ.get("ANDROID_SERIAL", "")
if not re.fullmatch("emulator-[0-9]+", serial):
    raise SystemExit("Set ANDROID_SERIAL to a test emulator, e.g. emulator-5590")

def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *map(str, args)], timeout=30)

def shell(*args):
    return adb("shell", *args).decode("utf-8", errors="replace").strip()

def screen():
    for attempt in range(3):
        output = shell("uiautomator", "dump", "/sdcard/audiomass-ui.xml")
        if "dumped" in output:
            data = adb("exec-out", "cat", "/sdcard/audiomass-ui.xml")
            return ET.fromstring(data)
        time.sleep(.4)
    raise RuntimeError("No UI hierarchy")

def captions():
    for item in screen().iter("node"):
        a = item.attrib
        name = (a.get("text") or a.get("content-desc") or "").strip()
        if name:
            yield name, tuple(map(int,re.findall(r"-?\d+",a["bounds"])))

def find(label, index=0):
    nodes = list(captions())
    pattern = label.startswith("~")
    matches = [bounds for name,bounds in nodes if (re.search(label[1:],name) if pattern else name==label)]
    if not matches:
        raise RuntimeError(f"Missing {label}. Visible: {nodes}")
    a,b,c,d = matches[index]
    return (a+c)//2,(b+d)//2

def tap(x,y):
    shell("input","tap",x,y)

def step(cmd, out):
    action,_,arg = cmd.partition("=")
    print(cmd,flush=True)
    if action == "home":
        print(shell("am","start","-W","-n",package+"/.MainActivity"))
        time.sleep(.8)
    elif action == "restart":
        shell("am","force-stop",package)
        step("home",out)
    elif action == "tap":
        name,sep,i = arg.partition("#")
        tap(*find(name,int(i) if sep else 0))
    elif action == "xy":
        tap(*arg.split(","))
    elif action == "expect":
        find(arg)
    elif action == "swipe":
        shell("input","swipe",*arg.split(","))
    elif action in ("back","launcher"):
        shell("input","keyevent","KEYCODE_BACK" if action=="back" else "KEYCODE_HOME")
    elif action == "key":
        shell("input","keyevent",arg)
    elif action == "input":
        if not re.fullmatch(r"[a-zA-Z0-9._-]+",arg):
            raise ValueError(arg)
        shell("input","text",arg)
    elif action == "wait":
        time.sleep(float(arg))
        return
    elif action == "shot":
        if not re.fullmatch(r"[a-zA-Z0-9_-]+",arg):
            raise ValueError(arg)
        out.mkdir(parents=True,exist_ok=True)
        data=adb("exec-out","screencap","-p")
        assert data.startswith(b"\x89PNG\r\n\x1a\n")
        (out/(arg+".png")).write_bytes(data)
    elif action == "list":
        for name, bounds in captions(): print(name,bounds)
    elif action == "rotate":
        if arg not in ("0","1","2","3"): raise ValueError(arg)
        shell("cmd","window","user-rotation","lock",arg)
        time.sleep(1)
    else:
        raise ValueError(cmd)
    time.sleep(.65)

if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("--output",type=pathlib.Path,required=True)
    parser.add_argument("actions",nargs="+")
    args=parser.parse_args()
    for command in args.actions: step(command,args.output)
