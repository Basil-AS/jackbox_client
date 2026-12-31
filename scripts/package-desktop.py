"""Package a tested PyInstaller executable with a matching launcher and docs."""
import platform
import sys
import zipfile
from pathlib import Path

root = Path(__file__).resolve().parents[1]
version = next(s.split("=", 1)[1] for s in (root/"version.properties").read_text().splitlines() if s.startswith("versionName="))
system = platform.system()
arch = {"amd64": "x64", "x86_64": "x64", "aarch64": "arm64", "arm64": "arm64"}[platform.machine().lower()]
os_name, launcher = {"Windows": ("windows", "check-windows.cmd"), "Darwin": ("macos", "check-macos.command"), "Linux": ("linux", "check-linux.sh")}[system]
binary = "jackboxctl.exe" if system == "Windows" else "jackboxctl"
output = root / "dist" / f"jackbox-desktop-{version}-{os_name}-{arch}.zip"
output.parent.mkdir(exist_ok=True)
with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as z:
    z.write(root/"build-binary"/binary, binary)
    z.write(root/"desktop"/launcher, launcher)
    for name in ("README.md", "LICENSE", "CHANGELOG.md"):
        z.write(root/name, name)
    for name in ("assets/README.md", "assets/badge_github.png", "assets/badge_obtainium.png"):
        z.write(root/name, name)
print(output.name)
