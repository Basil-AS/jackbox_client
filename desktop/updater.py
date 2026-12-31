"""Verified GitHub Release update checker and self-updater for Jackbox Client."""

import hashlib
import json
import os
import platform
import re
import shlex
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

REPO = "Basil-AS/jackbox_client"
LATEST_RELEASE_URL = f"https://api.github.com/repos/{REPO}/releases/latest"
ALLOWED_DOWNLOAD_PREFIX = f"https://github.com/{REPO}/releases/download/"
OIDC_ISSUER = "https://token.actions.githubusercontent.com"
OIDC_IDENTITY_RE = (
    r"^https://github\.com/Basil-AS/jackbox_client/"
    r"\.github/workflows/ci\.yml@refs/heads/(master|main)$"
)
MAX_DOWNLOAD_BYTES = 262_144_000  # 250 MiB


def parse_semver(text):
    clean = str(text or "").strip()
    if clean.startswith(("v", "V")):
        clean = clean[1:]
    match = re.fullmatch(r"([0-9]+)\.([0-9]+)\.([0-9]+)", clean)
    if not match:
        raise ValueError(f"Некорректный формат версии: {text!r}")
    return tuple(int(part) for part in match.groups())


def normalize_arch(machine=None):
    raw = (machine or platform.machine()).lower()
    mapping = {"x86_64": "x64", "amd64": "x64", "arm64": "arm64", "aarch64": "arm64"}
    if raw not in mapping:
        raise ValueError(f"Неподдерживаемая архитектура: {raw}")
    return mapping[raw]


def platform_asset_name(version, target, system=None, machine=None, frozen=None):
    sys_name = system or platform.system()
    arch = normalize_arch(machine)
    is_frozen = getattr(sys, "frozen", False) if frozen is None else bool(frozen)
    if target == "launcher":
        if sys_name == "Windows":
            if arch != "x64":
                raise ValueError("Графический лаунчер для Windows доступен только для x64.")
            return f"jackbox-launcher-{version}-windows-x64.zip"
        if sys_name == "Darwin":
            return f"jackbox-launcher-{version}-macos-{arch}.zip"
        raise ValueError("Автообновление графического лаунчера поддерживается на Windows и macOS.")
    if target == "cli":
        if not is_frozen:
            return f"jackbox-desktop-{version}-source.zip"
        os_slug = {"Windows": "windows", "Darwin": "macos", "Linux": "linux"}.get(sys_name)
        if not os_slug:
            raise ValueError(f"Неподдерживаемая ОС: {sys_name}")
        return f"jackbox-desktop-{version}-{os_slug}-{arch}.zip"
    raise ValueError(f"Неизвестная цель обновления: {target}")


def parse_sha256sums(text):
    sums = {}
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        match = re.fullmatch(r"([0-9a-fA-F]{64})\s+\*?([^\s/\\]+)", line)
        if not match:
            continue
        digest, name = match.group(1).lower(), match.group(2)
        if name in (".", ".."):
            continue
        sums[name] = digest
    return sums


def sha256_file(path):
    hasher = hashlib.sha256()
    with Path(path).open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            hasher.update(chunk)
    return hasher.hexdigest().lower()


def verify_file_integrity(file_path, asset_name, sums_map, api_digest=None):
    actual = sha256_file(file_path)
    expected = sums_map.get(asset_name)
    if not expected:
        raise RuntimeError(f"Файл {asset_name} отсутствует в SHA256SUMS.txt.")
    if actual != expected:
        raise RuntimeError(
            f"Контрольная сумма SHA-256 не совпала для {asset_name}: "
            f"ожидалось {expected[:12]}…, получено {actual[:12]}…."
        )
    if api_digest:
        prefix = "sha256:"
        if not str(api_digest).lower().startswith(prefix):
            raise RuntimeError("Неподдерживаемый формат digest от GitHub API.")
        expected_api = str(api_digest)[len(prefix):].strip().lower()
        if actual != expected_api:
            raise RuntimeError("Контрольная сумма SHA-256 не совпала с digest GitHub Release.")
    return actual


def verify_release_signatures(file_path, sums_path, bundle_path=None, env=None):
    methods = ["sha256"]
    cosign = shutil.which("cosign")
    if bundle_path and Path(bundle_path).is_file():
        if cosign:
            cp = subprocess.run(
                [
                    cosign,
                    "verify-blob",
                    "--bundle",
                    str(bundle_path),
                    "--certificate-oidc-issuer",
                    OIDC_ISSUER,
                    "--certificate-identity-regexp",
                    OIDC_IDENTITY_RE,
                    str(sums_path),
                ],
                env=env,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                check=False,
                timeout=30,
            )
            if cp.returncode != 0:
                raise RuntimeError(
                    "Криптографическая подпись Sigstore (Cosign) не прошла проверку: "
                    + (cp.stderr.strip() or cp.stdout.strip())[:200]
                )
            methods.append("cosign-oidc")
        else:
            methods.append("sigstore-bundle-present")
    gh = shutil.which("gh")
    if gh:
        cp = subprocess.run(
            [gh, "attestation", "verify", str(file_path), "--repo", REPO],
            env=env,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            check=False,
            timeout=30,
        )
        if cp.returncode == 0:
            methods.append("gh-attestation")
    return "+".join(methods)


def _curl_path(system=None):
    sys_name = system or platform.system()
    if sys_name == "Windows":
        return shutil.which("curl.exe") or "curl.exe"
    return "/usr/bin/curl" if Path("/usr/bin/curl").exists() else "curl"


def _validate_release_url(url):
    if not isinstance(url, str) or not url.startswith(ALLOWED_DOWNLOAD_PREFIX):
        raise RuntimeError(f"Отклонён недоверенный URL загрузки: {url!r}")
    return url


def fetch_json_https(url, env=None, timeout=12):
    curl = _curl_path()
    if not shutil.which(curl):
        raise RuntimeError("Для проверки обновлений нужен curl 7.70+ в PATH.")
    cp = subprocess.run(
        [
            curl,
            "-q",
            "--silent",
            "--show-error",
            "--fail",
            "--location",
            "--max-redirs",
            "3",
            "--connect-timeout",
            "5",
            "--max-time",
            str(timeout),
            "--max-filesize",
            "2097152",
            "--proto",
            "=https",
            "--proto-redir",
            "=https",
            "--header",
            "Accept: application/vnd.github+json",
            "--user-agent",
            "JackboxClient-Updater/0.6",
            url,
        ],
        env=env,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
        timeout=timeout + 5,
    )
    if cp.returncode != 0:
        raise RuntimeError("Не удалось получить данные релиза GitHub: " + cp.stderr.strip()[:180])
    return json.loads(cp.stdout)


def download_https(url, dest, env=None, timeout=120):
    _validate_release_url(url)
    curl = _curl_path()
    if not shutil.which(curl):
        raise RuntimeError("Для загрузки обновления нужен curl 7.70+ в PATH.")
    cp = subprocess.run(
        [
            curl,
            "-q",
            "--silent",
            "--show-error",
            "--fail",
            "--location",
            "--max-redirs",
            "5",
            "--connect-timeout",
            "10",
            "--max-time",
            str(timeout),
            "--max-filesize",
            str(MAX_DOWNLOAD_BYTES),
            "--proto",
            "=https",
            "--proto-redir",
            "=https",
            "--user-agent",
            "JackboxClient-Updater/0.6",
            "--output",
            str(dest),
            url,
        ],
        env=env,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
        timeout=timeout + 10,
    )
    if cp.returncode != 0:
        raise RuntimeError("Не удалось скачать файл обновления: " + cp.stderr.strip()[:180])
    return Path(dest)


def check_update(
    current_version,
    target="cli",
    fetch_json=None,
    env=None,
    system=None,
    machine=None,
    frozen=None,
):
    fetcher = fetch_json or (lambda url: fetch_json_https(url, env=env))
    release = fetcher(LATEST_RELEASE_URL)
    if not isinstance(release, dict) or release.get("draft") or release.get("prerelease"):
        raise RuntimeError("Последний стабильный релиз на GitHub не найден.")
    tag = str(release.get("tag_name") or "").strip()
    latest_tuple = parse_semver(tag)
    current_tuple = parse_semver(current_version)
    latest_version = ".".join(str(x) for x in latest_tuple)
    expected_asset = platform_asset_name(
        latest_version, target, system=system, machine=machine, frozen=frozen
    )
    assets = {a.get("name"): a for a in release.get("assets") or [] if isinstance(a, dict)}
    target_asset = assets.get(expected_asset)
    sums_asset = assets.get("SHA256SUMS.txt")
    sigstore_asset = assets.get("SHA256SUMS.txt.sigstore.json")
    asset_url = (
        _validate_release_url(target_asset["browser_download_url"])
        if target_asset and target_asset.get("browser_download_url")
        else None
    )
    sums_url = (
        _validate_release_url(sums_asset["browser_download_url"])
        if sums_asset and sums_asset.get("browser_download_url")
        else None
    )
    sigstore_url = (
        _validate_release_url(sigstore_asset["browser_download_url"])
        if sigstore_asset and sigstore_asset.get("browser_download_url")
        else None
    )
    return {
        "current_version": ".".join(str(x) for x in current_tuple),
        "latest_version": latest_version,
        "update_available": latest_tuple > current_tuple,
        "target": target,
        "asset_name": expected_asset,
        "asset_found": target_asset is not None,
        "asset_url": asset_url,
        "asset_size": int(target_asset.get("size") or 0) if target_asset else 0,
        "asset_digest": target_asset.get("digest") if target_asset else None,
        "sums_url": sums_url,
        "sigstore_url": sigstore_url,
        "signed_bundle": sigstore_url is not None,
        "html_url": str(release.get("html_url") or f"https://github.com/{REPO}/releases"),
        "published_at": str(release.get("published_at") or ""),
        "notes": str(release.get("body") or "").strip(),
    }


def _safe_extract_zip(archive_path, dest_dir):
    dest_root = Path(dest_dir).resolve()
    with zipfile.ZipFile(archive_path, "r") as zf:
        for info in zf.infolist():
            member = Path(info.filename)
            if member.is_absolute() or ".." in member.parts:
                raise RuntimeError(f"Небезопасный путь в архиве обновления: {info.filename}")
            target = (dest_root / member).resolve()
            if target != dest_root and dest_root not in target.parents:
                raise RuntimeError(f"Попытка выхода за пределы каталога: {info.filename}")
        zf.extractall(dest_root)
    return dest_root


def _atomic_copy(src, dst, mode=None):
    dst = Path(dst)
    fd, tmp = tempfile.mkstemp(prefix=".jackbox-update-", dir=dst.parent)
    try:
        with os.fdopen(fd, "wb") as out_f, Path(src).open("rb") as in_f:
            shutil.copyfileobj(in_f, out_f)
            out_f.flush()
            os.fsync(out_f.fileno())
        if mode is not None:
            os.chmod(tmp, mode)
        os.replace(tmp, dst)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def _spawn_macos_launcher_swap(staged_app, target_app, stage_root, wait_pid=None):
    helper = Path(stage_root) / "apply_update.sh"
    pid_val = int(wait_pid) if wait_pid else 0
    script = f"""#!/bin/sh
set -eu
PID={pid_val}
TARGET={shlex.quote(str(target_app))}
STAGED={shlex.quote(str(staged_app))}
STAGE_ROOT={shlex.quote(str(stage_root))}
BACKUP="${{TARGET}}.backup-$$"
if [ "$PID" -gt 0 ]; then
  i=0
  while [ "$i" -lt 40 ] && kill -0 "$PID" 2>/dev/null; do
    sleep 0.5
    i=$((i + 1))
  done
fi
if [ -e "$TARGET" ]; then
  mv "$TARGET" "$BACKUP"
fi
if mv "$STAGED" "$TARGET"; then
  rm -rf "$BACKUP"
  /usr/bin/open "$TARGET" || true
else
  if [ -e "$BACKUP" ] && [ ! -e "$TARGET" ]; then
    mv "$BACKUP" "$TARGET" || true
  fi
  exit 1
fi
rm -rf "$STAGE_ROOT" || true
"""
    helper.write_text(script, encoding="utf-8")
    helper.chmod(0o700)
    subprocess.Popen(
        ["/bin/sh", str(helper)],
        start_new_session=True,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )


def _ps_quote(value):
    return "'" + str(value).replace("'", "''") + "'"


def _spawn_windows_launcher_swap(staged_dir, target_dir, stage_root, wait_pid=None):
    helper = Path(stage_root) / "apply_update.ps1"
    pid_val = int(wait_pid) if wait_pid else 0
    exes = sorted(
        p.name
        for p in Path(staged_dir).glob("*.exe")
        if p.name.lower() != "jackboxctl.exe"
    )
    launch_exe = exes[0] if exes else "jackbox_patcher.exe"
    script = f"""$ErrorActionPreference = 'Stop'
$pidToWait = {pid_val}
$staged = {_ps_quote(staged_dir)}
$target = {_ps_quote(target_dir)}
$stageRoot = {_ps_quote(stage_root)}
$backup = "$target.backup"
if ($pidToWait -gt 0) {{
  for ($i = 0; $i -lt 40; $i++) {{
    if (-not (Get-Process -Id $pidToWait -ErrorAction SilentlyContinue)) {{ break }}
    Start-Sleep -Milliseconds 500
  }}
}}
if (Test-Path $backup) {{ Remove-Item -Recurse -Force $backup }}
if (Test-Path $target) {{ Move-Item -Force $target $backup }}
try {{
  Move-Item -Force $staged $target
  if (Test-Path $backup) {{ Remove-Item -Recurse -Force $backup }}
  $exe = Join-Path $target {_ps_quote(launch_exe)}
  if (Test-Path $exe) {{ Start-Process -FilePath $exe -WorkingDirectory $target }}
}} catch {{
  if ((Test-Path $backup) -and (-not (Test-Path $target))) {{
    Move-Item -Force $backup $target
  }}
  throw
}} finally {{
  if (Test-Path $stageRoot) {{ Remove-Item -Recurse -Force $stageRoot -ErrorAction SilentlyContinue }}
}}
"""
    helper.write_text(script, encoding="utf-8")
    flags = getattr(subprocess, "CREATE_NEW_PROCESS_GROUP", 0) | getattr(
        subprocess, "DETACHED_PROCESS", 0
    )
    subprocess.Popen(
        [
            "powershell.exe",
            "-NoProfile",
            "-WindowStyle",
            "Hidden",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            str(helper),
        ],
        creationflags=flags,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )


def apply_update(
    current_version,
    target="cli",
    app_dir=None,
    wait_pid=None,
    fetch_json=None,
    downloader=None,
    env=None,
    system=None,
    machine=None,
    frozen=None,
    exe_path=None,
    source_root=None,
):
    sys_name = system or platform.system()
    is_frozen = getattr(sys, "frozen", False) if frozen is None else bool(frozen)
    info = check_update(
        current_version,
        target=target,
        fetch_json=fetch_json,
        env=env,
        system=sys_name,
        machine=machine,
        frozen=is_frozen,
    )
    if not info["update_available"]:
        return {
            "updated": False,
            "staged_relaunch": False,
            "version": info["current_version"],
            "reason": f"Установлена актуальная версия ({info['current_version']}).",
        }
    if not info["asset_url"] or not info["sums_url"]:
        raise RuntimeError(
            f"В релизе v{info['latest_version']} отсутствует архив {info['asset_name']} "
            "или файл SHA256SUMS.txt."
        )

    dl = downloader or (lambda url, dest: download_https(url, dest, env=env))
    keep_stage = target == "launcher"
    stage_root = Path(tempfile.mkdtemp(prefix="jackbox-update-"))
    try:
        sums_path = stage_root / "SHA256SUMS.txt"
        dl(info["sums_url"], sums_path)
        sums_map = parse_sha256sums(sums_path.read_text(encoding="utf-8"))
        bundle_path = None
        if info["sigstore_url"]:
            bundle_path = stage_root / "SHA256SUMS.txt.sigstore.json"
            dl(info["sigstore_url"], bundle_path)
        archive_path = stage_root / info["asset_name"]
        dl(info["asset_url"], archive_path)

        verified_sha = verify_file_integrity(
            archive_path, info["asset_name"], sums_map, api_digest=info.get("asset_digest")
        )
        verification = verify_release_signatures(
            archive_path, sums_path, bundle_path=bundle_path, env=env
        )
        if info.get("asset_digest"):
            verification += "+github-digest"

        extract_dir = stage_root / "extracted"
        extract_dir.mkdir(parents=True, exist_ok=True)

        if target == "cli":
            _safe_extract_zip(archive_path, extract_dir)
            if is_frozen:
                binary_name = "jackboxctl.exe" if sys_name == "Windows" else "jackboxctl"
                found = next(extract_dir.rglob(binary_name), None)
                if not found:
                    raise RuntimeError(f"В архиве не найден файл {binary_name}.")
                target_exe = Path(exe_path or sys.executable).resolve()
                if sys_name == "Windows":
                    old_exe = target_exe.with_suffix(".exe.old")
                    if old_exe.exists():
                        try:
                            old_exe.unlink()
                        except OSError:
                            pass
                    staged_exe = target_exe.with_suffix(".exe.new")
                    _atomic_copy(found, staged_exe)
                    os.replace(target_exe, old_exe)
                    os.replace(staged_exe, target_exe)
                else:
                    _atomic_copy(found, target_exe, mode=0o755)
            else:
                root = Path(source_root or Path(__file__).resolve().parents[1]).resolve()
                for rel in (
                    "desktop/jackboxctl.py",
                    "desktop/mod_manager.py",
                    "desktop/updater.py",
                    "version.properties",
                ):
                    src = extract_dir / rel
                    if src.is_file():
                        mode = 0o755 if rel.endswith("jackboxctl.py") else 0o644
                        _atomic_copy(src, root / rel, mode=mode)
            return {
                "updated": True,
                "staged_relaunch": False,
                "version": info["latest_version"],
                "sha256": verified_sha,
                "verification": verification,
                "reason": f"Обновлено до версии {info['latest_version']}.",
            }

        if target == "launcher":
            if not app_dir:
                raise ValueError("Для обновления лаунчера необходимо указать --app-dir.")
            target_path = Path(app_dir).resolve()
            if not target_path.exists():
                raise ValueError(f"Каталог приложения не найден: {target_path}")
            if sys_name == "Darwin":
                subprocess.run(
                    ["/usr/bin/ditto", "-x", "-k", str(archive_path), str(extract_dir)],
                    env=env,
                    check=True,
                )
                staged_app = next(extract_dir.rglob("Jackbox Launcher.app"), None)
                if not staged_app:
                    raise RuntimeError("В архиве не найден пакет Jackbox Launcher.app.")
                subprocess.run(
                    ["codesign", "--verify", "--deep", str(staged_app)],
                    env=env,
                    check=True,
                    capture_output=True,
                )
                _spawn_macos_launcher_swap(staged_app, target_path, stage_root, wait_pid=wait_pid)
            elif sys_name == "Windows":
                _safe_extract_zip(archive_path, extract_dir)
                staged_dir = next(
                    (p for p in extract_dir.rglob("Jackbox Launcher") if p.is_dir()), None
                )
                if not staged_dir or not (staged_dir / "jackboxctl.exe").is_file():
                    raise RuntimeError("В архиве не найден каталог Jackbox Launcher.")
                _spawn_windows_launcher_swap(staged_dir, target_path, stage_root, wait_pid=wait_pid)
            else:
                raise ValueError("Автообновление лаунчера поддерживается на Windows и macOS.")
            return {
                "updated": True,
                "staged_relaunch": True,
                "version": info["latest_version"],
                "sha256": verified_sha,
                "verification": verification,
                "reason": f"Обновление {info['latest_version']} проверено и подготовлено к перезапуску.",
            }

        raise ValueError(f"Неизвестная цель обновления: {target}")
    finally:
        if not keep_stage and stage_root.exists():
            shutil.rmtree(stage_root, ignore_errors=True)
