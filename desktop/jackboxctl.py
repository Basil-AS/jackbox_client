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
from pathlib import Path
import plistlib
import re
import shutil
import stat
import platform
import statistics
import subprocess
import sys
import tempfile
import zipfile
from dataclasses import dataclass

def release_version():
    root = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parents[1]))
    for line in (root / "version.properties").read_text(encoding="utf-8").splitlines():
        if line.startswith("versionName="):
            return line.split("=", 1)[1]
    raise RuntimeError("Missing versionName")

VERSION = release_version()
SYSTEM = platform.system()
WINDOWS = SYSTEM == "Windows"

def steam_dir():
    override = os.environ.get("JACKBOX_STEAM_DIR")
    if override:
        return Path(override).expanduser()
    if WINDOWS:
        try:
            import winreg
            with winreg.OpenKey(winreg.HKEY_CURRENT_USER, r"Software\Valve\Steam") as key:
                return Path(winreg.QueryValueEx(key, "SteamPath")[0])
        except OSError:
            return Path(os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)")) / "Steam"
    if SYSTEM == "Darwin":
        return Path.home() / "Library/Application Support/Steam"
    candidates = [Path(os.environ.get("XDG_DATA_HOME", str(Path.home()/".local/share")))/"Steam",
                  Path.home()/".steam/steam",
                  Path.home()/".var/app/com.valvesoftware.Steam/.local/share/Steam",
                  Path.home()/"snap/steam/common/.local/share/Steam"]
    return next((p for p in candidates if (p/"steamapps").is_dir()), candidates[0])

STEAM = steam_dir()
STATE = (Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "JackboxCTL"
         if WINDOWS else Path.home() / "Library/Application Support/JackboxCTL"
         if SYSTEM == "Darwin" else Path(os.environ.get("XDG_STATE_HOME", str(Path.home()/".local/state"))) / "jackboxctl")
BACKENDS = {
    "klucva": "jb-ecast.klucva.ru",
    "rujackbox": "server.rujackbox.loamfy.com",
    "klucva-port": "jb-ecast.klucva.ru:38203",
    "official": "ecast.jackboxgames.com",
    "official-legacy": "blobcast.jackboxgames.com",
}
BACKEND_LABELS = {
    "klucva": "Клюква",
    "rujackbox": "RuJackbox",
    "official": "Официальный Ecast",
    "klucva-port": "Клюква :38203",
    "official-legacy": "Официальный Blobcast",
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
CONTROLLER_LABELS = {
    "WI": "What If?",
    "RU": "Jackbox.RU",
    "The Box": "The Box",
    "TrGu": "Translate Guardians",
    "Official": "Jackbox Games",
}
COMPATIBLE_CONTROLLERS = {
    "klucva": ["WI", "RU", "The Box", "TrGu"],
    "rujackbox": ["WI", "RU"],
    "klucva-port": [],
    "official": ["Official"],
    "official-legacy": ["Official"],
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


def external_env():
    env = os.environ.copy()
    if getattr(sys, "frozen", False):
        for name in ("LD_LIBRARY_PATH", "DYLD_LIBRARY_PATH"):
            original = env.pop(name + "_ORIG", None)
            if original is None:
                env.pop(name, None)
            else:
                env[name] = original
    return env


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
            "--user-agent", "JackboxCTL/0.1 (connectivity check)",
            "--dump-header", str(headers_path), "--output", str(body_path),
            "--write-out", "%{json}",
        ]
        if follow:
            args += ["--location", "--max-redirs", "3"]
        if origin:
            args += ["--header", "Origin: " + origin]
        args += ["https://" + host + path]
        try:
            cp = subprocess.run(args, env=external_env(), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout + 2)
            data = json.loads(cp.stdout)
        except (OSError, ValueError, subprocess.TimeoutExpired) as e:
            return {"ok": False, "error": str(e), "code": 0}
        code = int(data.get("response_code", data.get("http_code", 0)))
        ctype = str(data.get("content_type") or "").lower()
        body_json = None
        if body_path.exists() and body_path.stat().st_size <= 2_097_152:
            if "json" in ctype or path != "/":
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


def scan(samples=3, timeout=3, backends_only=False):
    if not shutil.which(CURL):
        raise RuntimeError("Нужен curl 7.70+ в PATH.")
    targets = []
    if not backends_only:
        for name, host in CONTROLLERS.items():
            targets.append(("controller", name, host, "/", "http"))
        for name, host in CATALOGS.items():
            targets.append(("catalog", name, host, "/", "http"))
    for name, host in BACKENDS.items():
        if backends_only and name.startswith("official"):
            continue
        targets.append(("backend", name, host, "/", "http"))
        if name != "official-legacy":
            targets.append(("backend", name, host, API_PATH, "api"))
        if name != "official":
            targets.append(("backend", name, host, LEGACY_PATH, "api"))

    def check(t):
        group, name, host, path, kind = t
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


def _clean_metric(value):
    return None if value is None or (isinstance(value, float) and not math.isfinite(value)) else round(value)


def ranked_servers(rows):
    items = []
    for bid, label in BACKEND_LABELS.items():
        host = BACKENDS[bid]
        api_probes = [
            row_data(rows, "backend", bid, path)
            for path in (API_PATH, LEGACY_PATH)
        ]
        api_probes = [p for p in api_probes if p is not None]
        http_probe = row_data(rows, "backend", bid, "/")
        if not api_probes and http_probe is None:
            continue
        stable_api = [p for p in api_probes if p["good"] == p["n"] and p["n"] > 0]
        api_ok = bool(stable_api)
        https_ok = bool(http_probe and http_probe["good"] == http_probe["n"] and http_probe["n"] > 0)
        if stable_api:
            rep = min(stable_api, key=lambda p: p["score"])
            status = "API стабилен"
            tier = 0
        elif https_ok:
            rep = http_probe
            status = "Только HTTPS"
            tier = 1
        else:
            all_probes = api_probes + ([http_probe] if http_probe else [])
            partial = [p for p in all_probes if p["good"] > 0]
            if partial:
                rep = min(partial, key=lambda p: p["score"])
                status = "Нестабильно"
                tier = 2
            else:
                rep = all_probes[0]
                status = "Недоступен"
                tier = 3
        items.append((
            (tier, 1 if bid == "klucva-port" else 0, rep["score"]),
            {
                "id": bid,
                "label": label,
                "host": host,
                "p50": _clean_metric(rep["median"]),
                "p95": _clean_metric(rep["p95"]),
                "good": rep["good"],
                "n": rep["n"],
                "api_verified": api_ok,
                "available": api_ok or https_ok,
                "official": bid.startswith("official"),
                "status": status,
            },
        ))
    items.sort(key=lambda pair: pair[0])
    result = []
    for idx, (_, entry) in enumerate(items, 1):
        entry["rank"] = idx
        result.append(entry)
    return result


def ranked_controllers(rows, selected_backend):
    compatible_ids = set(COMPATIBLE_CONTROLLERS.get(selected_backend, []))
    items = []
    for cid, label in CONTROLLER_LABELS.items():
        host = CONTROLLERS[cid]
        probe = row_data(rows, "controller", cid, "/")
        if probe is None:
            continue
        stable = probe["good"] == probe["n"] and probe["n"] > 0
        tier = 0 if stable else (1 if probe["good"] > 0 else 2)
        compat = cid in compatible_ids
        status = "Стабильно" if stable else ("Нестабильно" if probe["good"] > 0 else "Недоступен")
        items.append((
            (tier, probe["score"]),
            {
                "id": cid,
                "label": label,
                "host": host,
                "p50": _clean_metric(probe["median"]),
                "p95": _clean_metric(probe["p95"]),
                "good": probe["good"],
                "n": probe["n"],
                "available": stable,
                "compatible": compat,
                "official": cid == "Official",
                "status": status,
                "_score": probe["score"],
            },
        ))
    items.sort(key=lambda pair: pair[0])
    result = []
    for idx, (_, entry) in enumerate(items, 1):
        entry["rank"] = idx
        result.append(entry)
    best = None
    compat_stable = [e for e in result if e["available"] and e["compatible"]]
    if compat_stable:
        fastest = compat_stable[0]
        wi = next((e for e in compat_stable if e["id"] == "WI"), None)
        best = wi if wi and wi["_score"] <= fastest["_score"] + 150 else fastest
    elif selected_backend != "klucva-port":
        stable_any = [e for e in result if e["available"]]
        if stable_any:
            best = stable_any[0]
    cleaned = [{k: v for k, v in e.items() if k != "_score"} for e in result]
    best_clean = {k: v for k, v in best.items() if k != "_score"} if best else None
    return cleaned, best_clean


def show(rows, details=False):
    name, confidence = select_backend(rows)
    servers = ranked_servers(rows)
    controllers, best_ctrl = ranked_controllers(rows, name)
    best_srv = next((s for s in servers if s["id"] == name), None) if name else None

    print("=== ЛУЧШИЙ СЕРВЕР ===")
    if best_srv:
        print(f"  {best_srv['label']} ({best_srv['host']}) · {fmt(best_srv['p50'])} мс · {best_srv['status']} ({best_srv['good']}/{best_srv['n']})")
        print("  Параметр Steam: -jbg.config serverUrl=" + BACKENDS[name])
    else:
        print("  Нет доступного альтернативного сервера —", confidence)

    print("\n=== ЛУЧШИЙ КОНТРОЛЛЕР ===")
    if best_ctrl:
        print(f"  {best_ctrl['label']} ({best_ctrl['host']}) · {fmt(best_ctrl['p50'])} мс · {best_ctrl['status']} ({best_ctrl['good']}/{best_ctrl['n']})")
    elif name == "klucva-port":
        print("  Контроллер для альтернативного порта не подтверждён: выберите вручную.")
    else:
        print("  Нет стабильного контроллера.")

    print("\n=== ТОП ИГРОВЫХ СЕРВЕРОВ ===")
    for s in servers:
        print(f"  #{s['rank']} {s['label']:<22} {s['host']:<28} {fmt(s['p50']):>4} мс  {s['status']} ({s['good']}/{s['n']})")

    print("\n=== ТОП КОНТРОЛЛЕРОВ ===")
    for c in controllers:
        tag = "совместим" if c["compatible"] else ("официальный" if c["official"] else "")
        print(f"  #{c['rank']} {c['label']:<22} {c['host']:<18} {fmt(c['p50']):>4} мс  {c['status']} ({c['good']}/{c['n']}) {tag}".rstrip())

    if details:
        print("\n=== ПОДРОБНЫЕ ПРОБЫ (TTFB, мс) ===")
        print(f"{'Сервис':<22} {'проба':<7} {'OK':<5} {'HTTP':<13} {'DNS':>5} {'TCP':>5} {'TLS':>5} {'p50':>5} {'p95':>5}  IP")
        for (group, srv_name, host, path, kind), s in rows.items():
            label = "legacy" if path == LEGACY_PATH else "api" if path == API_PATH else "HTTPS"
            print(f"{srv_name:<22} {label:<7} {s['good']}/{s['n']:<3} {s['codes']:<13} "
                  f"{fmt(s['dns']):>5} {fmt(s['tcp']):>5} {fmt(s['tls']):>5} "
                  f"{fmt(s['median']):>5} {fmt(s['p95']):>5}  {s['ip']}")
    print("\nРекомендованный backend:", name or "нет", "—", confidence)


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
        raise ValueError("Expected VDF object")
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
            raise ValueError("Not a VDF block: " + key)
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
        p = subprocess.run(["tasklist", "/FO", "CSV", "/NH"], env=external_env(), capture_output=True, text=True, errors="replace", check=False)
        if p.returncode != 0:
            raise RuntimeError("Не удалось проверить процессы Steam; закройте Steam и повторите.")
        if re.search(r'(?im)^"(?:steam|steamwebhelper)\.exe",', p.stdout):
            raise RuntimeError("Полностью закройте Steam (Steam → Exit), затем повторите.")
        return
    if SYSTEM == "Linux" and Path("/proc").is_dir():
        for entry in Path("/proc").iterdir():
            if not entry.name.isdigit():
                continue
            try:
                comm = (entry / "comm").read_text(encoding="utf-8", errors="replace").strip()
            except OSError:
                continue
            if comm in ("steam", "steamwebhelper"):
                raise RuntimeError("Полностью закройте Steam (Steam → Quit Steam), затем повторите.")
        return
    for name in ("steam_osx", "steam", "Steam", "steamwebhelper"):
        p = subprocess.run(["pgrep", "-x", name], env=external_env(), capture_output=True, check=False)
        if p.returncode == 0:
            raise RuntimeError("Полностью закройте Steam (Steam → Quit Steam), затем повторите.")
        if p.returncode != 1:
            raise RuntimeError("Не удалось проверить процессы Steam.")


def _unique_paths(paths):
    seen = set()
    result = []
    for p in paths:
        real = os.path.realpath(str(p))
        if real not in seen:
            seen.add(real)
            result.append(p)
    return result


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
    for folder in _unique_paths(roots):
        for manifest in folder.glob("appmanifest_*.acf"):
            try:
                app = value(parse(read_vdf(manifest)), "AppState")
                name = value(app, "name")
                match = re.fullmatch(r"The Jackbox Party Pack(?: ([0-9]+))?", name or "")
                appid = value(app, "appid")
                if not appid or not appid.isdigit():
                    continue
                if match:
                    games[int(match.group(1) or "1")] = (appid, name)
                elif name in ("The Jackbox Party Starter", "The Jackbox Naughty Pack", "The Jackbox Survey Scramble",
                              "Jackbox Survey Scramble", "Drawful 2", "Quiplash", "Quiplash 2 InterLASHional"):
                    # Non-numbered titles use a stable, noncolliding selector.
                    games[-int(appid)] = (appid, name)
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


SERVER_OPT = re.compile(r'(?<!\S)-jbg\.config\s+(?:"serverUrl=[^"]*"|serverUrl=(?:"[^"]*"|\S+))', re.I)


def base_options(old):
    base = SERVER_OPT.sub("", old or "").strip()
    if "%command%" in base.lower():
        raise ValueError("Уже используется сторонний wrapper; автоматическое изменение отменено.")
    if "serverurl=" in base.lower():
        raise ValueError("Неоднозначный существующий serverUrl; исправьте вручную.")
    return base


def desired_options(mode, old):
    base = base_options(old)
    if mode == "auto":
        # Steam on macOS doesn't provide a shell; invoke Python directly.
        if '"' in sys.executable or '"' in str(Path(__file__).resolve()):
            raise ValueError("Unsupported quote in executable path")
        prefix = (f'"{sys.executable}" _wrap %command%' if getattr(sys, "frozen", False)
                  else f'"{sys.executable}" "{Path(__file__).resolve()}" _wrap %command%')
        return (prefix + " " + base).strip()
    if mode == "official":
        return base
    return (base + " -jbg.config serverUrl=" + BACKENDS[mode]).strip()


def steam_status(mode, account=None):
    """Read actual launch options, without changing Steam or exposing other flags."""
    games = installed()
    if not games:
        return {"mode": mode, "total": 0, "configured": 0, "games": []}
    account, path = config_for(account)
    root = parse(read_vdf(path))
    state_path = STATE / f"steam-{account}.json"
    state = json.loads(state_path.read_text(encoding="utf-8")) if state_path.exists() else {}
    rows = []
    for number, (appid, name) in sorted(games.items()):
        node = get_node(root, APPS_PATH + (appid,))
        current = value(node, "LaunchOptions") if node else None
        current = current or ""
        matches = list(SERVER_OPT.finditer(current))
        servers = [re.split("serverUrl=",m.group(),maxsplit=1,flags=re.I)[-1].strip('"') for m in matches]
        wrapper = "%command%" in current.lower()
        record = state.get(appid)
        managed = record is not None and (current == (record["applied"] or ""))
        drift = record is not None and not managed
        ambiguous = len(servers)>1 or "serverurl=" in SERVER_OPT.sub("",current).lower()
        if ambiguous:
            actual = "Неоднозначно"
        elif wrapper:
            actual = "Автоматически" if managed and "_wrap" in current else "Сторонний wrapper"
        elif servers:
            actual = servers[0]
        else:
            actual = "Без переопределения"
        configured = not drift and not ambiguous and (
            (mode=="auto" and wrapper and managed and "_wrap" in current) or
            (mode=="official" and not wrapper and not servers) or
            (mode in BACKENDS and mode!="official" and not wrapper and servers==[BACKENDS[mode]])
        )
        rows.append(dict(number=number,name=name,actual=actual,configured=configured,managed=managed,changed=drift))
    return dict(mode=mode,total=len(rows),configured=sum(r["configured"] for r in rows),games=rows)


def timestamp():
    return dt.datetime.now().strftime("%Y%m%d-%H%M%S-%f")


def store_state(path, obj):
    atomic_write(path, json.dumps(obj, ensure_ascii=False, indent=2).encode())


def apply(mode, args, restore=False):
    if not args.dry_run:
        steam_closed()
    account, path = config_for(args.account)
    old_bytes = path.read_bytes()
    text = old_bytes.decode("utf-8")
    initial = text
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
    if not argv:
        raise ValueError("Steam did not expand %command%. Switch back to static mode.")
    mode, why = select_backend(scan(2, 2.5, True), require_api=True)
    private_dir(STATE)
    with (STATE/"launch.log").open("a", encoding="utf-8") as f:
        print(dt.datetime.now().isoformat(timespec="seconds"), mode, why, file=f)
    if not mode:
        raise RuntimeError("Все альтернативные backend недоступны; игра не запущена.")
    # Use the exact Steam-provided command. For an app bundle, resolve its
    # declared executable rather than guessing which binary is the launcher.
    argv = list(argv)
    first = Path(argv[0])
    if first.is_dir() and first.suffix == ".app":
        with (first/"Contents/Info.plist").open("rb") as f:
            executable = plistlib.load(f)["CFBundleExecutable"]
        argv[0] = str(first/"Contents/MacOS"/executable)
    argv += ["-jbg.config", "serverUrl="+BACKENDS[mode]]
    if WINDOWS:
        sys.exit(subprocess.call(argv, env=external_env()))
    os.execvpe(argv[0], argv, external_env())


def room_test(code, backend, timeout, controller=None):
    if not re.fullmatch(r"[A-Z]{4}", code.upper()):
        raise ValueError("Нужен четырёхбуквенный код вашей комнаты.")
    host = BACKENDS[backend]
    names = ("Official",) if backend.startswith("official") else ("WI", "RU", "The Box", "TrGu")
    if controller is not None:
        if controller not in CONTROLLERS or controller.startswith("Unverified"):
            raise ValueError("Контроллер не поддерживается.")
        names=(controller,)
    for name in names:
        origin = "https://" + CONTROLLERS[name]
        r = request(host, ("/room/" if backend == "official-legacy" else "/api/v2/rooms/")+code.upper(), timeout, origin=origin)
        body = r.get("body")
        info = body.get("body", body) if isinstance(body, dict) else {}
        room_ok = (r.get("ok") and r.get("code") == 200 and isinstance(info, dict)
                   and str(info.get("code", "")).upper() == code.upper())
        cors = r.get("cors", "")
        print(f"{name:<10} HTTP {r.get('code',0)}  room={'yes' if room_ok else 'not confirmed'}  "
              f"CORS={'yes' if cors in ('*', origin) else 'not confirmed'}")
    print("Это прямой API/CORS-тест; не подтверждает браузерный WebSocket или игровой ввод.")


def report_json(rows):
    backend, reason = select_backend(rows, require_api=True)
    candidates = {"klucva": ["WI", "RU", "The Box", "TrGu"],
                  "rujackbox": ["WI", "RU"], "klucva-port": []}.get(backend, [])
    servers = ranked_servers(rows)
    controllers, best_ctrl = ranked_controllers(rows, backend)
    best_srv = next((s for s in servers if s["id"] == backend), None) if backend else None
    def clean(value):
        return None if isinstance(value, float) and not math.isfinite(value) else value
    return {
        "backend": backend,
        "reason": reason,
        "controllers": candidates,
        "best_server": best_srv,
        "best_controller": best_ctrl,
        "ranked_servers": servers,
        "ranked_controllers": controllers,
        "rows": [{"group": k[0], "name": k[1], "host": k[2], "path": k[3], "kind": k[4],
                  **{key: clean(value) for key, value in v.items()}}
                 for k, v in rows.items()],
    }

def mod_targets(item):
    """Discover only known Steam manifest IDs; non-Steam installs use folder picker."""
    if not item["managed"]:
        return []
    roots=[STEAM/"steamapps"]
    libraries=roots[0]/"libraryfolders.vdf"
    if libraries.exists():
        try:
            node=value(parse(read_vdf(libraries)),"libraryfolders")
            if isinstance(node,Node):
                for e in node.entries:
                    if isinstance(e.value,Node):
                        path=value(e.value,"path")
                        if path: roots.append(Path(path)/"steamapps")
        except (OSError,ValueError,TypeError):
            pass
    results=[]
    for root in _unique_paths(roots):
        manifest=root/("appmanifest_"+item["appid"]+".acf")
        try:
            app=value(parse(read_vdf(manifest)),"AppState")
            name=value(app,"installdir")
            if not name or Path(name).name!=name or any(c in name for c in "/\\:") or name in (".","..") or value(app,"appid")!=item["appid"]:
                continue
            folder=root/"common"/name
            resources=[folder,folder/"Contents"/"Resources"]
            resources.extend(p/"Contents"/"Resources" for p in folder.glob("*.app") if p.is_dir())
            for resource in resources:
                games=resource/"games"
                if not games.is_dir(): continue
                for target in games.iterdir():
                    if target.is_dir() and target.name.casefold()==item["game"].casefold():
                        results.append(str(target.resolve()))
        except (OSError,ValueError,TypeError,AttributeError):
            continue
    return list(dict.fromkeys(results))


def manage_mods(args):
    import mod_manager as mods
    if args.action=="catalog":
        installed=mods.inventory(STATE)
        return [dict(item,targets=list(dict.fromkeys(mod_targets(item)+[
            row["target"] for row in installed if row["mod"]==item["id"] and row["phase"]!="missing"
        ])), installations=[row for row in installed if row["mod"]==item["id"]]) for item in mods.CATALOG]
    if args.action=="inventory":
        return mods.inventory(STATE)
    item=mods.entry(args.mod_id)
    selected=mods.check_target(item,args.target)
    for other in mods.CATALOG:
        if other["managed"] and other["appid"]!=item["appid"] and other["game"].casefold()==item["game"].casefold():
            if str(selected) in mod_targets(other):
                raise ValueError("Выбран каталог другой Steam-редакции; проверьте Pack 6 / Party Starter.")
    if args.action=="plan":
        return mods.preview(args.mod_id,selected,args.source,STATE)
    if args.action=="install":
        return mods.install(args.mod_id,selected,args.source,STATE,args.plan)
    if args.action=="status":
        return mods.status(args.mod_id,selected,STATE)
    if args.action in ("enable","disable"):
        return mods.toggle(args.mod_id,selected,STATE,args.action=="enable")
    if args.action=="restore":
        return mods.restore(args.mod_id,selected,STATE)
    raise ValueError("Неизвестная операция")


def run_update(args):
    import updater as upd
    if args.check and not args.apply:
        data = upd.check_update(VERSION, target=args.target, env=external_env())
        if args.json:
            print(json.dumps(data, ensure_ascii=False, allow_nan=False))
            return
        print(f"Текущая версия: {data['current_version']}")
        print(f"Последняя версия на GitHub: {data['latest_version']}")
        if data["update_available"]:
            print(f"Доступно обновление: {data['asset_name']}")
            print(f"Страница релиза: {data['html_url']}")
            print("Выполните `jackboxctl update` для загрузки, проверки подписи и установки.")
        else:
            print("Установлена актуальная версия.")
        return
    data = upd.apply_update(
        VERSION,
        target=args.target,
        app_dir=args.app_dir,
        wait_pid=args.wait_pid,
        env=external_env(),
    )
    if args.json:
        print(json.dumps(data, ensure_ascii=False, allow_nan=False))
        return
    print(data["reason"])
    if data.get("updated"):
        print(f"SHA-256: {data['sha256']}")
        print(f"Проверка: {data['verification']}")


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
    s.add_argument("--json", action="store_true", help="Machine-readable diagnostics")
    s.add_argument("--backends-only", action="store_true", help="Faster launch preflight (alternative backends only)")
    s.add_argument("--details", action="store_true", help="Show raw per-probe DNS/TCP/TLS table")
    s = sub.add_parser("set", help="Batch set Steam launch options")
    s.add_argument("mode", choices=["klucva", "rujackbox", "klucva-port", "official", "best", "auto"])
    for s in (s, sub.add_parser("restore", help="Restore only managed launch options")):
        s.add_argument("--pack", type=int, action="append")
        s.add_argument("--account")
        s.add_argument("--dry-run", action="store_true")
    r = sub.add_parser("room", help="Read-only lookup of YOUR room")
    r.add_argument("code")
    r.add_argument("--backend", choices=list(BACKENDS), required=True)
    r.add_argument("--timeout", type=float, default=3)
    r.add_argument("--controller", choices=["WI","RU","The Box","TrGu","Official"], help="Check only this controller origin")
    sub.add_parser("packs",help="Installed Steam Party Packs as JSON")
    ss = sub.add_parser("steam-status",help="Read actual Steam launch options")
    ss.add_argument("mode", choices=["klucva","rujackbox","klucva-port","official","auto"])
    ss.add_argument("--account")
    ns = sub.add_parser("native", help="Native game server configuration (selected folder or .app)")
    ns.add_argument("action", choices=["status","plan","apply","plan-restore","restore"])
    ns.add_argument("--target",required=True)
    ns.add_argument("--mode",choices=list(BACKENDS),default="official")
    ns.add_argument("--plan")
    mod = sub.add_parser("mods", help="Local reversible game modifications")
    actions=mod.add_subparsers(dest="action",required=True)
    actions.add_parser("catalog",help="Catalog, Steam targets and managed installations")
    actions.add_parser("inventory",help="Local installation journals, including manually selected folders")
    for action in ("plan","install","status","restore","enable","disable"):
        m=actions.add_parser(action)
        m.add_argument("mod_id")
        m.add_argument("--target",required=True,help="Existing games/<game> directory")
        if action in ("plan","install"):
            m.add_argument("--source",required=True,help="Local ZIP or extracted game folder")
        if action=="install":
            m.add_argument("--plan",required=True,help="Exact preview fingerprint; close the game before installing")
    u = sub.add_parser("update", help="Check or install verified updates from GitHub Releases")
    u.add_argument("--check", action="store_true", help="Only check for updates without downloading")
    u.add_argument("--apply", action="store_true", help="Download, verify and apply update")
    u.add_argument("--target", choices=["cli", "launcher"], default="cli")
    u.add_argument("--app-dir", help="Installed launcher directory (.app on macOS or folder on Windows)")
    u.add_argument("--wait-pid", type=int, help="PID to wait for before swapping launcher files")
    u.add_argument("--json", action="store_true", help="Machine-readable output")
    args = p.parse_args()
    if getattr(args, "timeout", 3) < 1 or getattr(args, "timeout", 3) > 10:
        p.error("--timeout must be 1–10 seconds")
    if args.cmd == "test":
        rows = scan(args.samples, args.timeout,args.backends_only)
        if args.json:
            print(json.dumps(report_json(rows), ensure_ascii=False, allow_nan=False))
        else:
            show(rows, details=args.details)
    elif args.cmd == "set":
        apply(args.mode, args)
    elif args.cmd == "restore":
        apply(None, args, restore=True)
    elif args.cmd == "room":
        room_test(args.code, args.backend, args.timeout,args.controller)
    elif args.cmd == "steam-status":
        print(json.dumps(steam_status(args.mode,args.account),ensure_ascii=False))
    elif args.cmd == "packs":
        print(json.dumps([{"number":n,"name":v[1]} for n,v in sorted(installed().items())],ensure_ascii=False))
    elif args.cmd == "native":
        import native_servers as native
        result = native.status(args.target,STATE,args.mode) if args.action=="status" else native.operation(
            args.target,STATE,args.mode,restore=args.action in ("plan-restore","restore"),
            preview=args.action in ("plan","plan-restore"),expected=args.plan)
        print(json.dumps(result,ensure_ascii=False))
    elif args.cmd == "mods":
        print(json.dumps(manage_mods(args),ensure_ascii=False,allow_nan=False))
    elif args.cmd == "update":
        run_update(args)


if __name__ == "__main__":
    if WINDOWS and hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    try:
        main()
    except (ValueError, RuntimeError, OSError, KeyError, zipfile.BadZipFile) as e:
        print("JackboxCTL:", e, file=sys.stderr)
        sys.exit(1)
