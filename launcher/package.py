"""Package the Flutter derivative and its matching CLI; no private data or signing keys."""
import os
import platform
import shutil
import stat
import subprocess
import sys
import zipfile
from pathlib import Path

root=Path(__file__).resolve().parents[1]
up=Path(sys.argv[1]).resolve()
version=next(s.split("=",1)[1] for s in (root/"version.properties").read_text().splitlines() if s.startswith("versionName="))
arch={"x86_64":"x64","amd64":"x64","arm64":"arm64","aarch64":"arm64"}[platform.machine().lower()]
system=platform.system()
out=root/"dist";out.mkdir(exist_ok=True)
stage=root/"launcher-stage";stage.mkdir(exist_ok=True)
binary_dir=root/"launcher-cli"
if system=="Darwin":
    app=next((up/"jackbox_patcher/build/macos/Build/Products/Release").glob("*.app"))
    dest=app/"Contents/MacOS/jackboxctl"
    shutil.copy2(binary_dir/"jackboxctl",dest);dest.chmod(0o755)
    subprocess.run(["codesign","--force","--deep","--sign","-",str(app)],check=True)
    subprocess.run(["codesign","--verify","--deep",str(app)],check=True)
    shutil.copytree(app,stage/"Jackbox Launcher.app",symlinks=True)
    os_name="macos"
elif system=="Windows":
    release=up/"jackbox_patcher/build/windows/x64/runner/Release"
    shutil.copy2(binary_dir/"jackboxctl.exe",release/"jackboxctl.exe")
    shutil.copytree(release,stage/"Jackbox Launcher")
    os_name="windows"
else: raise RuntimeError(system)
for src,name in [(up/"LICENSE","LICENSE-GPL-3.0.txt"),(root/"LICENSE","LICENSE-MIT.txt"),(root/"launcher/README.md","README.md")]:
    shutil.copy2(src,stage/name)
archive=out/f"jackbox-launcher-{version}-{os_name}-{arch}.zip"
if system=="Darwin":
    subprocess.run(["ditto","-c","-k","--sequesterRsrc","--keepParent",str(stage),str(archive)],check=True)
else:
    with zipfile.ZipFile(archive,"w",zipfile.ZIP_DEFLATED) as z:
        for p in stage.rglob("*"):
            if p.is_file(): z.write(p,p.relative_to(stage))
print(archive.name)
