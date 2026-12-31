"""Exact corresponding source archive for the separately licensed Flutter launcher."""
import subprocess
import sys
import zipfile
from pathlib import Path

root=Path(__file__).resolve().parents[1]
up=Path(sys.argv[1]).resolve()
version=next(s.split("=",1)[1] for s in (root/"version.properties").read_text().splitlines() if s.startswith("versionName="))
tracked=subprocess.check_output(["git","-C",str(up),"ls-files"],text=True).splitlines()
out=root/"dist";out.mkdir(exist_ok=True)
with zipfile.ZipFile(out/f"jackbox-launcher-{version}-source.zip","w",zipfile.ZIP_DEFLATED) as z:
    for name in tracked:
        if name in ("LICENSE","README.md") or name.startswith("jackbox_patcher/"):
            if name.startswith(("jackbox_patcher/assets/audios/","jackbox_patcher/macos/build/")):continue
            path=up/name
            if path.is_file() and not path.is_symlink():z.write(path,"upstream/"+name)
    for path in (up/"jackbox_patcher/lib/jackbox_client").glob("*.dart"):
        z.write(path,"upstream/"+str(path.relative_to(up)).replace("\\","/"))
    for name in ("LICENSE","version.properties","desktop/jackboxctl.py","desktop/mod_manager.py","desktop/native_servers.py","desktop/updater.py","docs/mods.md",".github/workflows/ci.yml"):
        z.write(root/name,"integration/"+name)
    test = up/"jackbox_patcher/test/jackbox_client_workspace_test.dart"
    if test.is_file(): z.write(test,"upstream/"+str(test.relative_to(up)).replace("\\","/"))
    for path in (root/"launcher").glob("*"):
        if path.is_file():z.write(path,"integration/launcher/"+path.name)
