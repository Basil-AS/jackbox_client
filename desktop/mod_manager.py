"""Local, reversible data-file mod installer. Never downloads or executes mods."""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import sys
import tempfile
import zipfile
import unicodedata
from contextlib import contextmanager

# Sources are author pages or community guides, not repack/download mirrors.
CATALOG = [
    dict(id="tmp2-ce-pack6", title="Смертельная вечеринка 2: Community Edition",
         pack="Party Pack 6", appid="1005300", game="TriviaDeath2", language="RU",
         author="Tiny Jack Mods", source="https://tinyjackmods.ru/",
         guide="https://steamcommunity.com/sharedfiles/filedetails/?id=3788025755",
         description="Вопросы сообщества, новые настройки, задания и усложнения мини-игр.",
         notes="Архив только от авторов, после проверки владения. Версия именно для Pack 6; совместимость с WI и macOS проверяется отдельно.", managed=True),
    dict(id="tmp2-ce-starter", title="Смертельная вечеринка 2: Community Edition",
         pack="Party Starter", appid="1755580", game="TriviaDeath2", language="RU",
         author="Tiny Jack Mods", source="https://tinyjackmods.ru/",
         guide="https://steamcommunity.com/app/1755580/guides/",
         description="Отдельная редакция Community Edition для Party Starter.",
         notes="Не используйте архив Pack 6. Получите соответствующую версию у авторов. Совместимость с WI и macOS не проверена.", managed=True),
    dict(id="mp3-bred", title="MP3-БРЕД", pack="Party Pack 2", appid="397460", game="Earwax",
         language="RU", author="Translate Guardians", source="https://www.trgu.ru/mp3",
         guide="https://steamcommunity.com/sharedfiles/filedetails/?id=2870859392",
         description="Мемные звуки, задания, новые режимы и оформление EarWax.",
         notes="Получите архив у авторов. Импорт ограничен папкой Earwax; общие файлы пака не заменяются.", managed=True),
    dict(id="cringe-boat", title="Корабль кринжа", pack="Party Pack 6", appid="1005300", game="Jokeboat",
         language="RU", author="Translate Guardians", source="https://www.trgu.ru/node/jpp6",
         guide="https://www.trgu.ru/node/jpp6", description="Переосмысление Joke Boat с русским юмором.",
         notes="18+. Импорт только файлов Jokeboat; следуйте инструкции автора, если нужны общие файлы пака.", managed=True),
    dict(id="imposters-drawn", title="Импостерс дравун", pack="Party Pack 8", appid="1552350", game="",
         language="RU", author="AE Studios", source="https://steamcommunity.com/sharedfiles/filedetails/?id=3032701863",
         guide="https://steamcommunity.com/sharedfiles/filedetails/?id=3032701863",
         description="Пародийная версия Weapons Drawn.",
         notes="Регистрирует дополнительную игру в меню пака. Пока только ссылка и инструкция автора.", managed=False),
    dict(id="wordspud2", title="Word Spud 2.0", pack="Party Pack 1", appid="331670", game="",
         language="RU", author="Сообщество", source="https://steamcommunity.com/sharedfiles/filedetails/?id=3032325765",
         guide="https://steamcommunity.com/sharedfiles/filedetails/?id=3032325765",
         description="Совместное сочинение смешных историй на основе Word Spud.",
         notes="Добавляет отдельную игру в меню пака; установка по инструкции автора.", managed=False),
    dict(id="forsen", title="Forsen Pack 6", pack="Party Pack 6", appid="1005300", game="",
         language="EN", author="g7eternal", source="https://github.com/g7eternal/jackbox-forsen-pack-6",
         guide="https://github.com/g7eternal/jackbox-forsen-pack-6",
         description="Англоязычный многокомпонентный мемный модпак с новыми вопросами TMP2.",
         notes="Затрагивает несколько игр; используйте инструкцию автора. Совместимость с русификатором не подтверждена.", managed=False),
]
MODS = {item["id"]: item for item in CATALOG}
MAX_FILES = 20000
MAX_FILE = 2 * 1024**3
MAX_TOTAL = 12 * 1024**3
# Data inside one game only. SWF/JS are game-sandbox code; trust the author.
ALLOWED = {".json", ".xml", ".txt", ".csv", ".tsv", ".dat", ".bin", ".swf", ".js", ".css",
           ".html", ".htm", ".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg", ".dds",
           ".mp3", ".ogg", ".wav", ".m4a", ".aac", ".flac", ".mp4", ".webm", ".flv",
           ".ttf", ".otf", ".woff", ".woff2", ".atlas", ".fnt", ".srt", ".vtt",
           ".jet", ".bank", ".usm", ".asset", ".bundle", ".pak", ".po", ".mo", ".lang", ".loc", ".plist", ".ini"}
DEVICES = re.compile(r"^(?:con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³])(?:\.|$)", re.I)
DOCS = re.compile(r"^(?:readme|license|licence|changelog|credits|инструкция|прочти|описание)(?:[._ -].*|$)", re.I)


def entry(mod_id):
    item = MODS.get(mod_id)
    if not item or not item["managed"]:
        raise ValueError("Для этого мода доступна только инструкция автора.")
    return item


def safe_parts(name):
    if not name or "\\" in name or name.startswith("/") or re.match(r"^[A-Za-z]:", name):
        raise ValueError("Недопустимый путь в архиве.")
    parts = name.rstrip("/").split("/")
    for p in parts:
        if (not p or p in (".", "..") or p.endswith((" ", ".")) or DEVICES.match(p)
                or any(c in p for c in '<>:"|?*') or any(ord(c)<32 for c in p)):
            raise ValueError("Недопустимый компонент пути в архиве.")
    return tuple(parts)


def linked(path):
    if path.is_symlink():
        return True
    try:
        s = path.lstat()
        return bool(getattr(s, "st_file_attributes", 0) & 0x400)
    except FileNotFoundError:
        return False


def check_target(item, target):
    target = Path(target).expanduser().absolute()
    if linked(target):
        raise ValueError("Выберите настоящий каталог или .app, не ссылку.")
    if target.is_dir() and target.name.casefold() != item["game"].casefold():
        resources = [target, target/"Contents"/"Resources"]
        resources.extend(p/"Contents"/"Resources" for p in target.glob("*.app") if not linked(p))
        candidates = [p for r in resources for p in (r/"games").glob("*")
                      if p.name.casefold()==item["game"].casefold() and p.is_dir()]
        if len(candidates)!=1:
            raise ValueError("Не удалось однозначно определить папку игры в выбранном паке.")
        target = candidates[0]
    if not target.is_dir() or target.name.casefold() != item["game"].casefold() or target.parent.name.casefold() != "games":
        raise ValueError("Выберите существующую папку games/" + item["game"] + " нужного издания.")
    # Do not silently follow symlinks/junctions within the target installation.
    if any(linked(p) for p in (target,*target.parents)):
        raise ValueError("Ссылки и точки перенаправления в папке игры не поддерживаются.")
    target = target.resolve()
    if not any(p.is_file() for p in target.iterdir()) and not (target/"content").is_dir():
        raise ValueError("Папка не похожа на установленную игру.")
    return target


def dest_path(target, rel):
    parts = safe_parts(rel)
    p = target
    for i, part in enumerate(parts):
        p = p / part
        if linked(p):
            raise ValueError("В целевой папке обнаружена ссылка: " + rel)
        if p.exists():
            if i < len(parts)-1 and not p.is_dir():
                raise ValueError("Конфликт файла и каталога: " + rel)
            if i == len(parts)-1 and not p.is_file():
                raise ValueError("Целевой объект не является обычным файлом: " + rel)
    return p


def digest(path):
    if not path.exists():
        return None
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024*1024), b""):
            h.update(chunk)
    return h.hexdigest()


def write_json(path, obj):
    fd, tmp = tempfile.mkstemp(prefix=".journal-", dir=path.parent)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(obj, f, ensure_ascii=False, sort_keys=True)
            f.flush(); os.fsync(f.fileno())
        os.replace(tmp, path)
    finally:
        if os.path.exists(tmp): os.unlink(tmp)


def atomic_copy(source, target, mode=None):
    target.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(prefix=".jackbox-mod-", dir=target.parent)
    try:
        with source.open("rb") as src, os.fdopen(fd, "wb") as dst:
            shutil.copyfileobj(src, dst, 1024*1024)
            dst.flush(); os.fsync(dst.fileno())
        if mode is not None: os.chmod(tmp, mode)
        os.replace(tmp, target)
    finally:
        if os.path.exists(tmp): os.unlink(tmp)


def state_dir(state, target):
    canonical = unicodedata.normalize("NFC", os.path.normcase(str(target)))
    if sys.platform == "darwin": canonical = canonical.casefold()
    key = hashlib.sha256(canonical.encode("utf-8")).hexdigest()
    return Path(state)/"mods"/key


def get_journal(state, target):
    directory = state_dir(state, target)
    p = directory/"journal.json"
    if not p.exists(): return None
    obj = json.loads(p.read_text(encoding="utf-8"))
    if obj.get("target") != str(target) or obj.get("schema") != 1:
        raise ValueError("Журнал резервной копии не соответствует выбранной папке.")
    return obj


def inventory(state):
    """Discover managed installs (including manually selected folders), without hashing game data."""
    root=Path(state)/"mods"
    if not root.is_dir() or linked(root): return []
    found=[]
    for directory in sorted(root.iterdir()):
        if not directory.is_dir() or linked(directory) or not re.fullmatch(r"[a-f0-9]{64}",directory.name):
            continue
        journal=directory/"journal.json"
        if not journal.is_file() or linked(journal): continue
        try:
            if journal.stat().st_size>32*1024**2: continue
            obj=json.loads(journal.read_text(encoding="utf-8"))
            item=entry(obj["mod"])
            path=Path(obj["target"])
            if not path.is_absolute() or state_dir(state,path)!=directory or obj["schema"]!=1: continue
            if obj["phase"] not in ("installed","pending","disabled") or not isinstance(obj["files"],list): continue
            try:
                check_target(item,path)
                phase=obj["phase"]
            except (OSError,ValueError):
                phase="missing"
            found.append(dict(mod=item["id"],target=str(path),phase=phase,files=len(obj["files"])))
        except (OSError,ValueError,TypeError,KeyError):
            continue
    return found


def collect(source, target, staging):
    """Extract only the selected game subtree, no external paths or executable installers.

    An archive with other game/pack files is rejected rather than silently partially installed.
    An extracted standalone payload folder may be chosen explicitly.
    """
    source = Path(source).expanduser().absolute()
    if linked(source): raise ValueError("Выберите настоящий архив или каталог, не ссылку.")
    entries = []
    z = None
    try:
        if source.is_file() and source.suffix.lower() == ".zip":
            z = zipfile.ZipFile(source)
            for info in z.infolist():
                parts = safe_parts(info.filename)
                mode = info.external_attr >> 16
                kind = stat.S_IFMT(mode)
                if kind not in (0, stat.S_IFREG, stat.S_IFDIR) or info.flag_bits & 1:
                    raise ValueError("ZIP содержит ссылку, специальный или зашифрованный файл.")
                if info.is_dir(): continue
                entries.append((parts, info.file_size, info))
        elif source.is_dir():
            for cur, dirs, names in os.walk(source, followlinks=False):
                for name in dirs + names:
                    if linked(Path(cur)/name):
                        raise ValueError("В исходном каталоге обнаружена ссылка.")
                for name in names:
                    p = Path(cur)/name
                    if not p.is_file():
                        raise ValueError("Специальные файлы в моде не поддерживаются.")
                    entries.append((safe_parts(p.relative_to(source).as_posix()),p.stat().st_size,p))
        else:
            raise ValueError("Выберите ZIP или распакованную папку с файлами мода.")
        if not entries or len(entries)>MAX_FILES or any(size<0 or size>MAX_FILE for _,size,_ in entries) or sum(size for _,size,_ in entries)>MAX_TOTAL:
            raise ValueError("Архив пустой либо превышает ограничения размера/количества файлов.")
        game = target.name.casefold()
        scoped = any(game in [p.casefold() for p in parts[:-1]] for parts,_,_ in entries)
        rows=[]; seen=set(); overlap=False
        for parts,size,item in entries:
            if parts[0] == "__MACOSX" or parts[-1] in (".DS_Store","Thumbs.db"):
                continue
            indices=[i for i,p in enumerate(parts[:-1]) if p.casefold()==game]
            if scoped and not indices:
                if len(parts)==1 and (DOCS.match(parts[-1]) or (game=="jokeboat" and parts[-1].casefold()=="cringboat.txt")): continue
                raise ValueError("Архив меняет другие файлы пака. Выберите отдельную папку игры или следуйте инструкции автора.")
            if len(indices)>1:
                raise ValueError("Неоднозначная вложенность папки игры.")
            rel_parts=parts[indices[0]+1:] if indices else parts
            if not scoped and len(rel_parts)==1 and DOCS.match(rel_parts[-1]): continue
            if not scoped and any(p.casefold()=="games" for p in rel_parts):
                raise ValueError("Не найдена требуемая папка игры в архиве.")
            rel="/".join(rel_parts)
            if PurePosixPath(rel).suffix.lower() not in ALLOWED:
                raise ValueError("Неподдерживаемый тип файла: "+rel)
            key=unicodedata.normalize("NFC",rel).casefold()
            if key in seen: raise ValueError("Дублирование пути (включая регистр): "+rel)
            seen.add(key)
            dst=dest_path(target,rel)
            if rel_parts[-1].casefold()=="jbg.config.jet":
                # Windows/other-store configs contain platform, backend and storefront settings.
                # Retain the game's own config; only the selected server tool may change it.
                continue
            old=digest(dst)
            overlap |= old is not None
            staged=staging.joinpath(*rel_parts)
            staged.parent.mkdir(parents=True,exist_ok=True)
            h=hashlib.sha256(); count=0
            src=z.open(item) if z else item.open("rb")
            with src, staged.open("xb") as out:
                for chunk in iter(lambda:src.read(1024*1024),b""):
                    count+=len(chunk)
                    if count>size or count>MAX_FILE: raise ValueError("Размер файла не совпадает с заявленным.")
                    h.update(chunk);out.write(chunk)
            if count!=size: raise ValueError("Неполный файл в моде.")
            new=h.hexdigest()
            if new!=old:
                rows.append(dict(path=rel, before=old, after=new, size=size,
                                 mode=stat.S_IMODE(dst.stat().st_mode) if old is not None else None))
        if not rows or not overlap:
            raise ValueError("Нет изменяемых файлов или совпадений с установленной игрой.")
        return sorted(rows,key=lambda x:x["path"].casefold())
    finally:
        if z: z.close()


def fingerprint(mod_id,target,rows):
    return hashlib.sha256(json.dumps([mod_id,str(target),rows],sort_keys=True,ensure_ascii=False).encode()).hexdigest()


def preview(mod_id,target,source,state):
    item=entry(mod_id); target=check_target(item,target)
    if get_journal(state,target): raise ValueError("В этой папке уже есть управляемый мод. Сначала восстановите файлы.")
    with tempfile.TemporaryDirectory(prefix="jackbox-mod-") as tmp:
        rows=collect(source,target,Path(tmp))
    return dict(plan=fingerprint(mod_id,target,rows), files=len(rows), bytes=sum(r["size"] for r in rows),
                replace=sum(r["before"] is not None for r in rows), add=sum(r["before"] is None for r in rows),
                paths=[r["path"] for r in rows][:100], target=str(target))


@contextmanager
def exclusive(directory):
    """Kernel lock is released on process exit, including a crash."""
    directory.mkdir(parents=True,exist_ok=True,mode=0o700)
    lock=directory/"lock"
    with lock.open("a+b") as f:
        f.seek(0,os.SEEK_END)
        if f.tell()==0:
            f.write(b"0");f.flush()
        f.seek(0)
        try:
            if os.name=="nt":
                import msvcrt
                msvcrt.locking(f.fileno(),msvcrt.LK_NBLCK,1)
            else:
                import fcntl
                fcntl.flock(f.fileno(),fcntl.LOCK_EX|fcntl.LOCK_NB)
        except OSError as e:
            raise ValueError("Другая операция с модом уже выполняется.") from e
        try:
            yield
        finally:
            f.seek(0)
            if os.name=="nt":
                msvcrt.locking(f.fileno(),msvcrt.LK_UNLCK,1)
            else:
                fcntl.flock(f.fileno(),fcntl.LOCK_UN)


def verify_files(target, rows, pending=False, disabled=False):
    for row in rows:
        cur=digest(dest_path(target,row["path"]))
        allowed=(row["before"],row["after"]) if pending else (row["before"] if disabled else row["after"],)
        if cur not in allowed:
            raise ValueError("Файл изменён после установки; автоматическое восстановление остановлено: "+row["path"])


def rollback(directory,target,obj):
    rows=obj["files"]
    verify_files(target,rows,pending=True)
    # Check every backup before touching anything.
    for row in rows:
        if row["before"] is not None:
            backup=directory/"backup"/row["path"]
            if digest(backup)!=row["before"]:
                raise ValueError("Резервная копия повреждена: "+row["path"])
    for row in reversed(rows):
        dst=dest_path(target,row["path"])
        if digest(dst)==row["before"]: continue
        if row["before"] is None:
            dst.unlink()
        else:
            atomic_copy(directory/"backup"/row["path"],dst,row["mode"])
    (directory/"journal.json").unlink()
    shutil.rmtree(directory/"backup",ignore_errors=True)
    shutil.rmtree(directory/"cache",ignore_errors=True)


def install(mod_id,target,source,state,plan):
    item=entry(mod_id); target=check_target(item,target)
    directory=state_dir(state,target)
    with exclusive(directory):
        if get_journal(state,target): raise ValueError("Сначала восстановите текущий мод.")
        with tempfile.TemporaryDirectory(prefix="jackbox-mod-") as tmp:
            staging=Path(tmp); rows=collect(source,target,staging)
            if fingerprint(mod_id,target,rows)!=plan:
                raise ValueError("Архив или файлы игры изменились. Повторите предварительный просмотр.")
            backup=directory/"backup"
            if backup.exists(): shutil.rmtree(backup)
            backup.mkdir()
            for row in rows:
                dst=dest_path(target,row["path"])
                if digest(dst)!=row["before"]: raise ValueError("Файл игры изменился. Повторите просмотр.")
                if row["before"] is not None:
                    b=backup/row["path"];b.parent.mkdir(parents=True,exist_ok=True)
                    atomic_copy(dst,b,row["mode"])
                    if digest(b)!=row["before"]: raise ValueError("Не удалось создать точную резервную копию.")
            obj=dict(schema=1,target=str(target),mod=mod_id,phase="pending",files=rows)
            write_json(directory/"journal.json",obj)
            try:
                for row in rows:
                    dst=dest_path(target,row["path"])
                    if digest(dst)!=row["before"]: raise ValueError("Файл игры изменился при установке.")
                    atomic_copy(staging/row["path"],dst,row["mode"] if row["mode"] is not None else 0o644)
                verify_files(target,rows)
                obj["phase"]="installed"
                write_json(directory/"journal.json",obj)
            except Exception:
                rollback(directory,target,obj)
                raise
            return dict(status="installed",mod=mod_id,files=len(rows))


def status(mod_id,target,state):
    target=check_target(entry(mod_id),target)
    obj=get_journal(state,target)
    if not obj: return dict(status="not_managed",mod=None,files=0,target=str(target))
    try:
        verify_files(target,obj["files"],pending=obj["phase"]=="pending",disabled=obj["phase"]=="disabled")
        result=obj["phase"]
    except ValueError:
        result="changed"
    return dict(status=result,mod=obj["mod"],files=len(obj["files"]),target=str(target))


def restore(mod_id,target,state):
    target=check_target(entry(mod_id),target)
    directory=state_dir(state,target)
    with exclusive(directory):
        obj=get_journal(state,target)
        if not obj: raise ValueError("Нет резервной копии для этой папки.")
        if obj["mod"]!=mod_id: raise ValueError("Эта папка управляется другим модом.")
        # Installed files must match the installed hashes before restoring.
        verify_files(target,obj["files"],pending=obj["phase"]=="pending",disabled=obj["phase"]=="disabled")
        obj["phase"]="pending";write_json(directory/"journal.json",obj)
        rollback(directory,target,obj)
        return dict(status="restored",mod=mod_id)


def toggle(mod_id,target,state,enable):
    """Switch between the imported mod and the exact pre-import files."""
    target=check_target(entry(mod_id),target)
    directory=state_dir(state,target)
    with exclusive(directory):
        obj=get_journal(state,target)
        required="disabled" if enable else "installed"
        if not obj or obj["mod"]!=mod_id or obj["phase"]!=required:
            raise ValueError("Невозможно переключить мод в текущем состоянии.")
        rows=obj["files"]
        verify_files(target,rows,disabled=enable)
        cache=directory/"cache"
        if not enable:
            # Cache mod bytes before touching the current installation.
            if cache.exists(): shutil.rmtree(cache)
            cache.mkdir()
        for row in rows:
            rel=row["path"]
            backup=directory/"backup"/rel
            cached=cache/rel
            if row["before"] is not None and digest(backup)!=row["before"]:
                raise ValueError("Резервная копия повреждена: "+rel)
            if not enable:
                cached.parent.mkdir(parents=True,exist_ok=True)
                atomic_copy(dest_path(target,rel),cached)
            if digest(cached)!=row["after"]:
                raise ValueError("Кэш мода повреждён: "+rel)
        obj["phase"]="pending"
        write_json(directory/"journal.json",obj)
        for row in rows:
            rel=row["path"]; dst=dest_path(target,rel)
            if digest(dst)!=(row["before"] if enable else row["after"]):
                raise ValueError("Файл изменился при переключении; доступно восстановление из журнала.")
            if enable:
                atomic_copy(cache/rel,dst,row["mode"] if row["mode"] is not None else 0o644)
            elif row["before"] is None:
                dst.unlink()
            else:
                atomic_copy(directory/"backup"/rel,dst,row["mode"])
        verify_files(target,rows,disabled=not enable)
        obj["phase"]="installed" if enable else "disabled"
        write_json(directory/"journal.json",obj)
        return dict(status=obj["phase"],mod=mod_id,files=len(rows),target=str(target))
