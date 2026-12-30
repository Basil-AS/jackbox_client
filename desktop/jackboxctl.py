#!/usr/bin/env python3
"""Jackbox network probe and reversible Steam launch-option manager (Windows/macOS/Linux).
No third-party Python packages; uses the operating system curl.
"""
from __future__ import annotations

import argparse
import concurrent.futures as cf
import datetime as dt
import json
import math
import os
import platform
import plistlib
import re
import shutil
import stat
import statistics
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path

DEFAULT_VERSION = "0.3.0"


def resolve_version() -> str:
    props = Path(__file__).resolve().parents[1] / "version.properties"
    try:
        for line in props.read_text(encoding="utf-8").splitlines():
            if line.startswith("versionName="):
                val = line.split("=", 1)[1].strip()
                if val:
                    return val
    except OSError:
        pass
    return DEFAULT_VERSION


VERSION = resolve_version()
WINDOWS = platform.system() == "Windows"
MACOS = platform.system() == "Darwin"
LINUX = platform.system() == "Linux"


def linux_steam_candidates(home: Path, env=None) -> list[Path]:
    env = env if env is not None else os.environ
    xdg_data = Path(env.get("XDG_DATA_HOME") or (home / ".local/share")).expanduser()
    return [
        xdg_data / "Steam",
        home / ".steam/debian-installation",
        home / ".steam/steam",
        home / ".steam/root",
        home / ".var/app/com.valvesoftware.Steam/.local/share/Steam",
        home / "snap/steam/common/.local/share/Steam",
    ]


def active_linux_steam_dirs(home: Path | None = None, env=None) -> list[Path]:
    home = home or Path.home()
    seen: set[Path] = set()
    found: list[Path] = []
    for cand in linux_steam_candidates(home, env):
        if not cand.exists():
            continue
        if not ((cand / "userdata").is_dir() or (cand / "steamapps").is_dir()):
            continue
        try:
            resolved = cand.resolve()
        except OSError:
            resolved = cand
        if resolved in seen:
            continue
        seen.add(resolved)
        found.append(cand)
    return found


def steam_dir(system: str | None = None, home: Path | None = None, env=None) -> Path:
    env = env if env is not None else os.environ
    override = env.get("JACKBOX_STEAM_DIR")
    if override:
        return Path(override).expanduser()
    system = system or platform.system()
    home = home or Path.home()
    if system == "Windows":
        try:
            import winreg
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Valve\Steam") as key:
                return Path(winreg.QueryValueEx(key, "SteamPath")[0])
        except OSError:
            return Path(env.get("ProgramFiles(x86)", r"C:\Program Files (x86)")) / "Steam"
    if system == "Darwin":
        return home / "Library/Application Support/Steam"
    active = active_linux_steam_dirs(home, env)
    if active:
        return active[0]
    candidates = linux_steam_candidates(home, env)
    for cand in candidates:
        if cand.exists():
            return cand
    return candidates[0]


def state_dir(system: str | None = None, home: Path | None = None, env=None) -> Path:
    env = env if env is not None else os.environ
    override = env.get("JACKBOX_STATE_DIR")
    if override:
        return Path(override).expanduser()
    system = system or platform.system()
    home = home or Path.home()
    if system == "Windows":
        return Path(env.get("LOCALAPPDATA", str(home))) / "JackboxCTL"
    if system == "Darwin":
        return home / "Library/Application Support/JackboxCTL"
    xdg_state = Path(env.get("XDG_STATE_HOME") or (home / ".local/state")).expanduser()
    return xdg_state / "jackboxctl"


STEAM = steam_dir()
STATE = state_dir()
BACKENDS = {
    "klucva": "jb-ecast.klucva.ru",
    "rujackbox": "server.rujackbox.loamfy.com",
    "klucva-port": "jb-ecast.klucva.ru:38203",
    "official": "ecast.jackboxgames.com",
    "official-legacy": "blobcast.jackboxgames.com",
}
CONTROLLERS = {
    "WI": "jackbox.fun",
    "RU": "jackbox.ru",
    "The Box": "jackbox.su",
    "TrGu": "jack.trgu.ru",
    "Official": "jackbox.tv",
    "Unverified 1": "jb.klucva.tv",
    "Unverified 2": "jackbox.website",
}
COMPATIBLE_CONTROLLERS = {
    "klucva": ("WI", "RU", "The Box", "TrGu"),
    "rujackbox": ("WI", "RU"),
    "klucva-port": (),
    "official": ("Official",),
    "official-legacy": ("Official",),
}
INVALID_CODE = "0000"  # not a normal four-letter game code; never enumerate rooms
API_PATH = "/api/v2/rooms/" + INVALID_CODE
LEGACY_PATH = "/room/" + INVALID_CODE
CURL = (shutil.which("curl.exe") or "curl.exe") if WINDOWS else (
    "/usr/bin/curl" if Path("/usr/bin/curl").exists() else "curl")
CATALOGS = {"What If? catalog": "whatif.one", "The Box catalog": "the.jackbox.su",
            "TrGu catalog": "trgu.ru"}


def private_dir(path):
    path.mkdir(parents=True, exist_ok=True, mode=0o700)
    path.chmod(0o700)


def atomic_write(path, data, mode=0o600):
    path = Path(path)
    fd, tmp = tempfile.mkstemp(prefix=".jackboxctl-", dir=path.parent)
    try:
        with os.fdopen(fd, "wb") as file:
            file.write(data)
            file.flush()
            os.fsync(file.fileno())
        os.chmod(tmp, mode)
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp):
            os.unlink(tmp)


def request(host, path, timeout, origin=None, follow=False):
    """Cold HTTPS GET, TLS verification on. Return timings and bounded JSON only."""
    with tempfile.TemporaryDirectory() as temp:
        body_path = Path(temp) / "body"
        headers_path = Path(temp) / "headers"
        args = [
            CURL, "-q", "--silent", "--show-error",
            "--connect-timeout", str(min(2, timeout)),
            "--max-time", str(timeout), "--max-filesize", "2097152",
            "--proto", "=https", "--proto-redir", "=https",
            "--user-agent", f"JackboxCTL/{VERSION} (connectivity check)",
            "--dump-header", str(headers_path), "--output", str(body_path),
            "--write-out", "%{json}",
        ]
        if follow:
            args += ["--location", "--max-redirs", "3"]
        if origin:
            args += ["--header", "Origin: " + origin]
        args += ["https://" + host + path]
        try:
            cp = subprocess.run(
                args, check=False, capture_output=True, text=True,
                encoding="utf-8", errors="replace", timeout=timeout + 2,
            )
            data = json.loads(cp.stdout)
        except (OSError, ValueError, subprocess.TimeoutExpired) as e:
            return {"ok": False, "error": str(e), "code": 0}
        code = int(data.get("response_code", data.get("http_code", 0)))
        ctype = str(data.get("content_type") or "").lower()
        body_json = None
        if body_path.exists() and body_path.stat().st_size <= 2_097_152 and ("json" in ctype or path != "/"):
            try:
                body_json = json.loads(body_path.read_bytes())
            except (ValueError, UnicodeError):
                pass
        headers = headers_path.read_text(errors="replace") if headers_path.exists() else ""
        cors = re.findall(r"(?im)^access-control-allow-origin:\s*([^\r\n]+)", headers)
        return {
            "ok": cp.returncode == 0,
            "code": code,
            "ip": data.get("remote_ip") or "",
            "dns": 1000 * float(data.get("time_namelookup") or 0),
            "tcp": 1000 * max(0, float(data.get("time_connect") or 0)
                              - float(data.get("time_namelookup") or 0)),
            "tls": 1000 * max(0, float(data.get("time_appconnect") or 0)
                              - float(data.get("time_connect") or 0)),
            "ttfb": 1000 * float(data.get("time_starttransfer") or 0),
            "total": 1000 * float(data.get("time_total") or 0),
            "type": ctype,
            "json": isinstance(body_json, dict),
            "body": body_json,
            "cors": cors[-1].strip() if cors else "",
            "err": cp.stderr.strip()[:160],
        }


def accepted(sample, kind):
    if not sample.get("ok"):
        return False
    if kind == "api":
        # A JSON rejection to an intentionally invalid room code is useful,
        # but does not prove that room creation or game WebSockets work.
        return sample["code"] in (200, 400, 404, 422) and (
            sample.get("json")
        )
    return 200 <= sample["code"] < 300


def summarize(samples, kind):
    good = [s for s in samples if accepted(s, kind)]
    times = sorted(s["ttfb"] for s in good)
    med = statistics.median(times) if times else float("inf")
    p95 = times[max(0, math.ceil(.95 * len(times)) - 1)] if times else float("inf")
    failures = len(samples) - len(good)
    return {
        "n": len(samples), "good": len(good), "median": med, "p95": p95,
        "max": max(times) if times else float("inf"),
        "dns": statistics.median(s["dns"] for s in good) if good else None,
        "tcp": statistics.median(s["tcp"] for s in good) if good else None,
        "tls": statistics.median(s["tls"] for s in good) if good else None,
        "score": med + .5 * (p95-med) + 1000 * failures / len(samples) if good else float("inf"),
        "codes": "/".join(str(s.get("code", 0)) for s in samples),
        "ip": next((s.get("ip") for s in reversed(samples) if s.get("ip")), ""),
    }


def scan(samples=3, timeout=3, backends_only=False, include_official=False):
    if not shutil.which(CURL):
        raise RuntimeError("Нужен curl 7.70+ в PATH.")
    targets = []
    if not backends_only:
        for name, host in CONTROLLERS.items():
            targets.append(("controller", name, host, "/", "http"))
        for name, host in CATALOGS.items():
            targets.append(("catalog", name, host, "/", "http"))
    for name, host in BACKENDS.items():
        if backends_only and name.startswith("official") and not (include_official and name == "official"):
            continue
        targets.append(("backend", name, host, "/", "http"))
        if name != "official-legacy":
            targets.append(("backend", name, host, API_PATH, "api"))
        if name != "official":
            targets.append(("backend", name, host, LEGACY_PATH, "api"))

    def check(t):
        group, _name, host, path, kind = t
        results = [request(host, path, timeout, follow=group != "backend")
                   for _ in range(samples)]
        return t, summarize(results, kind)

    with cf.ThreadPoolExecutor(max_workers=12) as pool:
        return dict(pool.map(check, targets))


def row_data(rows, group, name, path):
    return next((v for k, v in rows.items() if k[:2] == (group, name) and k[3] == path), None)


def select_backend(rows, require_api=False):
    # Prefer 443 services with known controller integration. The alternate
    # port is a last resort: individual controllers may not support it.
    def tier(names):
        candidates = []
        for name in names:
            api = row_data(rows, "backend", name, API_PATH)
            legacy = row_data(rows, "backend", name, LEGACY_PATH)
            root = row_data(rows, "backend", name, "/")
            for confidence, result in ((0, api), (0, legacy), (1, root)):
                if require_api and confidence != 0:
                    continue
                if result and result["good"] == result["n"]:
                    candidates.append((confidence, result["score"], name, result))
                    break
        return sorted(candidates)
    main = tier(("klucva", "rujackbox"))
    port = tier(("klucva-port",))
    # If only a transport-level check passed on port 443, prefer an API-level
    # pass on the alternate port only when no 443 API check succeeded.
    pool = sorted(main + port, key=lambda x: (x[0], x[2] == "klucva-port", x[1]))
    if not pool:
        return None, "ни один резерв не прошёл все пробы"
    best = pool[0]
    # Avoid switching off WI-recommended primary for insignificant differences.
    primary = next((c for c in pool if c[2] == "klucva" and c[0] == best[0]), None)
    if primary and primary[1] <= best[1] * 1.25 + 40:
        best = primary
    confidence = "API отвечает" if best[0] == 0 else "только HTTPS; работоспособность комнаты не подтверждена"
    if best[2] == "klucva-port":
        confidence += "; проверьте поддержку порта контроллером"
    return best[2], confidence


def fmt(value):
    return "—" if value is None or not math.isfinite(value) else f"{value:.0f}"


def select_controller(rows, backend_name) -> str | None:
    allowed = COMPATIBLE_CONTROLLERS.get(backend_name, ())
    confirmed = []
    for controller in allowed:
        s = row_data(rows, "controller", controller, "/")
        if s and s["good"] == s["n"]:
            confirmed.append((s["score"], controller))
    if not confirmed:
        return None
    confirmed.sort()
    wi = next((c for c in confirmed if c[1] == "WI"), None)
    if wi and wi[0] <= confirmed[0][0] + 150:
        return "WI"
    return confirmed[0][1]


def official_pair_status(rows) -> tuple[bool, str]:
    off_ctrl = row_data(rows, "controller", "Official", "/")
    ctrl_ok = bool(off_ctrl and off_ctrl["good"] == off_ctrl["n"])
    off_api = row_data(rows, "backend", "official", API_PATH)
    off_root = row_data(rows, "backend", "official", "/")
    leg_api = row_data(rows, "backend", "official-legacy", LEGACY_PATH)
    if ctrl_ok and off_api and off_api["good"] == off_api["n"]:
        return True, "доступна (ecast.jackboxgames.com + jackbox.tv; переопределение Steam не требуется / set official)"
    if ctrl_ok and leg_api and leg_api["good"] == leg_api["n"]:
        return True, "доступен только Blobcast (blobcast.jackboxgames.com + jackbox.tv; старые выпуски)"
    if ctrl_ok and off_root and off_root["good"] == off_root["n"]:
        return False, "только HTTPS без подтверждения API комнаты"
    return False, "недоступна или нестабильна в текущей сети"


def show(rows):
    print("TTFB: время до первого байта, мс. HTTP/API — разные пробы.")
    print(f"{'Сервис':<22} {'проба':<7} {'OK':<5} {'HTTP':<13} {'DNS':>5} {'TCP':>5} {'TLS':>5} {'p50':>5} {'p95':>5}  IP")
    for (group, name, host, path, kind), s in rows.items():
        label = "legacy" if path == LEGACY_PATH else "api" if path == API_PATH else "HTTPS"
        print(f"{name:<22} {label:<7} {s['good']}/{s['n']:<3} {s['codes']:<13} "
              f"{fmt(s['dns']):>5} {fmt(s['tcp']):>5} {fmt(s['tls']):>5} "
              f"{fmt(s['median']):>5} {fmt(s['p95']):>5}  {s['ip']}")
    name, confidence = select_backend(rows)
    confirmed = []
    for controller in COMPATIBLE_CONTROLLERS.get(name, ()):
        s = row_data(rows, "controller", controller, "/")
        if s and s["good"] == s["n"]:
            confirmed.append((s["score"], controller))
    if confirmed:
        confirmed.sort()
        print(f"\nБыстрее по HTTPS: {CONTROLLERS[confirmed[0][1]]}")
        chosen = select_controller(rows, name)
        if chosen:
            print(f"Рекомендованный контроллер: {CONTROLLERS[chosen]} (совместимость комнаты надо подтвердить)")
    if name == "klucva-port":
        print("Контроллер для альтернативного порта не подтверждён: выберите вручную.")
    print("Рекомендованный backend:", name or "нет", "—", confidence)
    if name:
        print("Параметр Steam: -jbg.config serverUrl=" + BACKENDS[name])
    _, official_msg = official_pair_status(rows)
    print("Официальная связка:", official_msg)


# Lossless, small KeyValues text parser. It edits token ranges rather than
# serializing all Steam settings, preserving comments, casing and other keys.
TOKEN = re.compile(r'\s+|//[^\r\n]*|"(?:(?:\\.)|[^"\\])*"|[{}]|[^\s{}"]+')
@dataclass
class Entry:
    key: str
    start: int
    end: int
    value: object
    value_start: int
    value_end: int

@dataclass
class Node:
    entries: list
    close: int


def unquote(raw):
    if raw.startswith('"'):
        return re.sub(r'\\(["\\])', r'\1', raw[1:-1])
    return raw


def quote(text):
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"') + '"'


def parse(text):
    tokens = []
    pos = 0
    if text.startswith("\ufeff"):
        pos = 1
    while pos < len(text):
        m = TOKEN.match(text, pos)
        if not m:
            raise ValueError(f"Unrecognized VDF token at {pos}")
        raw = m.group()
        if not raw.isspace() and not raw.startswith("//"):
            tokens.append((raw, m.start(), m.end()))
        pos = m.end()
    def node(i, nested):
        entries = []
        while i < len(tokens):
            key, start, end = tokens[i]
            if key == "}":
                if not nested:
                    raise ValueError("Unexpected }")
                return Node(entries, start), i+1, end
            if key == "{" or i+1 >= len(tokens):
                raise ValueError("Malformed VDF key")
            raw, vs, ve = tokens[i+1]
            if raw == "{":
                value, i, ve = node(i+2, True)
            elif raw != "}":
                value, i = unquote(raw), i+2
            else:
                raise ValueError("Missing VDF value")
            entries.append(Entry(unquote(key), start, ve, value, vs, ve))
        if nested:
            raise ValueError("Unclosed VDF block")
        return Node(entries, len(text)), i, len(text)
    return node(0, False)[0]


def lookup(node, key):
    if not isinstance(node, Node):
        raise ValueError("Expected VDF object")  # noqa: TRY004
    matches = [e for e in node.entries if e.key.casefold() == key.casefold()]
    if len(matches) > 1:
        raise ValueError("Ambiguous VDF key: " + key)
    return matches[0] if matches else None


def value(node, key):
    e = lookup(node, key)
    return e.value if e else None


def get_node(root, keys):
    for k in keys:
        root = value(root, k)
        if not isinstance(root, Node):
            return None
    return root


APPS_PATH = ("UserLocalConfigStore", "Software", "Valve", "Steam", "apps")


def edit(text, keys, new):
    # Reparse after each edit; no unrelated setting is re-rendered.
    root = parse(text)
    parent = root
    for i, key in enumerate(keys[:-1]):
        e = lookup(parent, key)
        if e is None:
            if new is None:
                return text
            # Add any missing intermediate blocks.
            inner = quote(keys[-1]) + "\t\t" + quote(new)
            for k in reversed(keys[i:-1]):
                inner = quote(k) + "\n{\n" + inner + "\n}"
            return text[:parent.close] + "\n" + inner + "\n" + text[parent.close:]
        if not isinstance(e.value, Node):
            raise ValueError("Not a VDF block: " + key)  # noqa: TRY004
        parent = e.value
    e = lookup(parent, keys[-1])
    if e:
        if isinstance(e.value, Node):
            raise ValueError("Expected a VDF string")
        if new is None:
            return text[:e.start] + text[e.end:]
        return text[:e.value_start] + quote(new) + text[e.value_end:]
    if new is None:
        return text
    return text[:parent.close] + "\n\t" + quote(keys[-1]) + "\t\t" + quote(new) + "\n" + text[parent.close:]


def read_vdf(path):
    # read_bytes avoids CRLF normalization
    return path.read_bytes().decode("utf-8")


def steam_closed():
    if WINDOWS:
        p = subprocess.run(["tasklist", "/FO", "CSV", "/NH"], check=False, capture_output=True, text=True, errors="replace")
        if p.returncode != 0:
            raise RuntimeError("Не удалось проверить процессы Steam; закройте Steam и повторите.")
        if re.search(r'(?im)^"(?:steam|steamwebhelper)\.exe",', p.stdout):
            raise RuntimeError("Полностью закройте Steam (Steam → Exit), затем повторите.")
        return
    hint = "Steam → Quit Steam" if MACOS else "Steam → Exit / Выход"
    steam_names = ("steam_osx", "steam", "Steam", "steamwebhelper")
    if LINUX and Path("/proc").is_dir():
        uid = os.getuid() if hasattr(os, "getuid") else None
        inspected = 0
        try:
            for entry in Path("/proc").iterdir():
                if not entry.name.isdigit():
                    continue
                try:
                    if uid is not None and entry.stat().st_uid != uid:
                        continue
                    comm = (entry / "comm").read_text(encoding="utf-8", errors="replace").strip()
                except OSError:
                    continue
                inspected += 1
                if comm in steam_names:
                    raise RuntimeError(f"Полностью закройте Steam ({hint}), затем повторите.")
        except OSError:
            inspected = 0
        if inspected > 0:
            return
    for name in steam_names:
        cmd = ["pgrep", "-u", str(os.getuid()), "-x", name] if hasattr(os, "getuid") else ["pgrep", "-x", name]
        try:
            p = subprocess.run(cmd, check=False, capture_output=True)
        except FileNotFoundError as exc:
            raise RuntimeError("Не удалось проверить процессы Steam (pgrep не найден).") from exc
        if p.returncode == 0:
            raise RuntimeError(f"Полностью закройте Steam ({hint}), затем повторите.")
        if p.returncode != 1:
            raise RuntimeError("Не удалось проверить процессы Steam.")


def installed():
    roots = [STEAM / "steamapps"]
    libraries = roots[0] / "libraryfolders.vdf"
    if libraries.exists():
        node = value(parse(read_vdf(libraries)), "libraryfolders")
        if isinstance(node, Node):
            for e in node.entries:
                if isinstance(e.value, Node):
                    path = value(e.value, "path")
                    if path:
                        roots.append(Path(path)/"steamapps")
    games = {}
    for folder in dict.fromkeys(roots):
        for manifest in folder.glob("appmanifest_*.acf"):
            try:
                app = value(parse(read_vdf(manifest)), "AppState")
                name = value(app, "name")
                match = re.fullmatch(r"The Jackbox Party Pack(?: ([0-9]+))?", name or "")
                if match:
                    n = int(match.group(1) or "1")
                    appid = value(app, "appid")
                    if appid and appid.isdigit():
                        games[n] = (appid, name)
            except (OSError, ValueError, TypeError):
                continue
    return games


def config_for(account):
    configs = {p.parent.parent.name: p for p in (STEAM/"userdata").glob("*/config/localconfig.vdf")
               if p.parent.parent.name.isdigit()}
    if account:
        if account not in configs:
            raise ValueError("Steam account ID not found in userdata")
        return account, configs[account]
    if len(configs) == 1:
        return next(iter(configs.items()))
    try:
        node = value(parse(read_vdf(STEAM/"config/loginusers.vdf")), "users")
        recent = [str(int(e.key)-76561197960265728) for e in node.entries
                  if isinstance(e.value, Node) and value(e.value, "MostRecent") == "1"]
        recent = [a for a in recent if a in configs]
        if len(recent) == 1:
            return recent[0], configs[recent[0]]
    except (OSError, ValueError, AttributeError):
        pass
    raise ValueError("Не удалось однозначно определить аккаунт. Используйте --account ACCOUNT_ID.")


SERVER_OPT = re.compile(r'(?<!\S)-jbg\.config\s+(?:"serverUrl=[^"]*"|serverUrl=(?:"[^"]*"|\S+))', re.IGNORECASE)


def base_options(old):
    base = SERVER_OPT.sub("", old or "").strip()
    if "%command%" in base.lower():
        raise ValueError("Уже используется сторонний wrapper; автоматическое изменение отменено.")
    if "serverurl=" in base.lower():
        raise ValueError("Неоднозначный существующий serverUrl; исправьте вручную.")
    return base


def desired_options(mode, old):
    base = base_options(old)
    if mode in ("auto", "auto-official"):
        # Steam on macOS doesn't provide a shell; invoke Python directly.
        if '"' in sys.executable or '"' in str(Path(__file__).resolve()):
            raise ValueError("Unsupported quote in executable path")
        flag = " --prefer-official" if mode == "auto-official" else ""
        prefix = f'"{sys.executable}" "{Path(__file__).resolve()}" _wrap{flag} %command%'
        return (prefix + " " + base).strip()
    if mode == "official":
        return base
    return (base + " -jbg.config serverUrl=" + BACKENDS[mode]).strip()


def timestamp():
    return dt.datetime.now().strftime("%Y%m%d-%H%M%S-%f")


def store_state(path, obj):
    atomic_write(path, json.dumps(obj, ensure_ascii=False, indent=2).encode())


def apply(mode, args, restore=False):
    if not args.dry_run:
        steam_closed()
    if LINUX and not os.environ.get("JACKBOX_STEAM_DIR") and STEAM == steam_dir():
        dirs = [d for d in active_linux_steam_dirs()
                if list((d / "userdata").glob("*/config/localconfig.vdf"))]
        if len(dirs) > 1:
            raise ValueError(
                "Найдено несколько установок Steam (например, нативная и Flatpak/Snap). "
                "Укажите нужную через JACKBOX_STEAM_DIR."
            )
    account, path = config_for(args.account)
    old_bytes = path.read_bytes()
    text = old_bytes.decode("utf-8")
    root = parse(text)
    steam_node = get_node(root, APPS_PATH[:-1])
    if steam_node is None:
        raise ValueError("Unexpected Steam localconfig.vdf structure; no changes made.")
    games = installed()
    if not restore and not games:
        raise ValueError("Не найдено установленных Party Pack в Steam.")
    if not args.dry_run:
        private_dir(STATE)
    state_path = STATE / f"steam-{account}.json"
    state = json.loads(state_path.read_text(encoding="utf-8")) if state_path.exists() else {}
    ids = {app: name for n, (app, name) in games.items() if not args.pack or n in args.pack}
    if restore:
        ids = {app: rec.get("name", app) for app, rec in state.items()
               if not args.pack or app in ids}
    if not ids:
        raise ValueError("Нет игр для изменения.")
    if mode == "best":
        mode, why = select_backend(scan(2, 3, True), require_api=True)
        if mode is None:
            raise RuntimeError(why)
        print(f"Выбран {mode}: {why}")
    for appid, name in ids.items():
        keys = APPS_PATH+(appid, "LaunchOptions")
        node = get_node(parse(text), keys[:-1])
        current = value(node, keys[-1]) if node is not None else None
        if current is not None and not isinstance(current, str):
            raise ValueError("Unexpected LaunchOptions")
        rec = state.get(appid)
        if rec is not None and current != rec["applied"]:
            raise ValueError(f"{name}: параметры изменились вне JackboxCTL. Не перезаписываю.")
        if restore:
            rec = state[appid]
            target = rec["original"]
            del state[appid]
        else:
            original = rec["original"] if rec is not None else current
            target = desired_options(mode, original)
            state[appid] = {"name": name, "original": original, "applied": target}
        text = edit(text, keys, target)
        print(f"{name}: {target if target else '(пусто)'}")
    # Verify parser accepts all edited content before write.
    parse(text)
    if args.dry_run:
        print("Dry run: файл Steam не изменён.")
        return
    if path.read_bytes() != old_bytes:
        raise RuntimeError("Steam config changed while editing; no changes written.")
    steam_closed()
    backup = STATE / f"localconfig-{account}-{timestamp()}.vdf"
    atomic_write(backup, old_bytes)
    # Store restoration data then atomically replace config. Recover state
    # if replacement fails.
    prev_state = state_path.read_bytes() if state_path.exists() else None
    store_state(state_path, state)
    try:
        atomic_write(path, text.encode("utf-8"), stat.S_IMODE(path.stat().st_mode))
    except BaseException:
        if prev_state is None:
            state_path.unlink(missing_ok=True)
        else:
            atomic_write(state_path, prev_state)
        raise
    print("Готово. Резервная копия конфига сохранена локально. Можно открыть Steam.")


def wrap(argv):
    # Run only when explicitly set as launch options.
    argv = list(argv)
    prefer_official = False
    if argv and argv[0] == "--prefer-official":
        prefer_official = True
        argv.pop(0)
    if not argv:
        raise ValueError("Steam did not expand %command%. Switch back to static mode.")
    rows = scan(2, 2.5, backends_only=True, include_official=prefer_official)
    mode = None
    why = ""
    if prefer_official:
        off_api = row_data(rows, "backend", "official", API_PATH)
        if off_api and off_api["good"] == off_api["n"]:
            mode, why = "official", "API отвечает"
    if mode is None:
        mode, why = select_backend(rows, require_api=True)
    private_dir(STATE)
    with (STATE/"launch.log").open("a", encoding="utf-8") as f:
        print(dt.datetime.now().isoformat(timespec="seconds"), mode, why, file=f)
    if not mode:
        raise RuntimeError("Все альтернативные backend недоступны; игра не запущена.")
    # Use the exact Steam-provided command. For an app bundle, resolve its
    # declared executable rather than guessing which binary is the launcher.
    first = Path(argv[0])
    if first.is_dir() and first.suffix == ".app":
        with (first/"Contents/Info.plist").open("rb") as f:
            executable = plistlib.load(f)["CFBundleExecutable"]
        argv[0] = str(first/"Contents/MacOS"/executable)
    if mode != "official":
        argv += ["-jbg.config", "serverUrl="+BACKENDS[mode]]
    if WINDOWS:
        sys.exit(subprocess.call(argv))
    os.execvp(argv[0], argv)


def room_test(code, backend, timeout):
    if not re.fullmatch(r"[A-Z]{4}", code.upper()):
        raise ValueError("Нужен четырёхбуквенный код вашей комнаты.")
    host = BACKENDS[backend]
    for name in ("WI", "RU", "The Box", "TrGu"):
        origin = "https://" + CONTROLLERS[name]
        r = request(host, "/api/v2/rooms/"+code.upper(), timeout, origin=origin)
        body = r.get("body")
        info = body.get("body", body) if isinstance(body, dict) else {}
        room_ok = (r.get("ok") and r.get("code") == 200 and isinstance(info, dict)
                   and str(info.get("code", "")).upper() == code.upper())
        cors = r.get("cors", "")
        print(f"{name:<10} HTTP {r.get('code',0)}  room={'yes' if room_ok else 'not confirmed'}  "
              f"CORS={'yes' if cors in ('*', origin) else 'not confirmed'}")
    print("Это прямой API/CORS-тест; не подтверждает браузерный WebSocket или игровой ввод.")


def main():
    if len(sys.argv) > 1 and sys.argv[1] == "_wrap":
        wrap(sys.argv[2:])
        return
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--version", action="version", version=VERSION)
    sub = p.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("test", help="Network probes")
    s.add_argument("--samples", type=int, choices=range(1,11), default=3)
    s.add_argument("--timeout", type=float, default=3)
    set_parser = sub.add_parser("set", help="Batch set Steam launch options")
    set_parser.add_argument("mode", choices=["klucva", "rujackbox", "klucva-port", "official", "best", "auto", "auto-official"])
    for parser in (set_parser, sub.add_parser("restore", help="Restore only managed launch options")):
        parser.add_argument("--pack", type=int, action="append")
        parser.add_argument("--account")
        parser.add_argument("--dry-run", action="store_true")
    r = sub.add_parser("room", help="Read-only lookup of YOUR room")
    r.add_argument("code")
    r.add_argument("--backend", choices=list(BACKENDS), required=True)
    r.add_argument("--timeout", type=float, default=3)
    args = p.parse_args()
    if getattr(args, "timeout", 3) < 1 or getattr(args, "timeout", 3) > 10:
        p.error("--timeout must be 1–10 seconds")
    if args.cmd == "test":
        show(scan(args.samples, args.timeout))
    elif args.cmd == "set":
        apply(args.mode, args)
    elif args.cmd == "restore":
        apply(None, args, restore=True)
    elif args.cmd == "room":
        room_test(args.code, args.backend, args.timeout)


if __name__ == "__main__":
    if WINDOWS and hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
        sys.stderr.reconfigure(errors="replace")
    try:
        main()
    except (ValueError, RuntimeError, OSError, KeyError) as e:
        print("JackboxCTL:", e, file=sys.stderr)
        sys.exit(1)
