"""Reversible server configuration for explicitly selected native game installations."""
from __future__ import annotations

import base64
import hashlib
import json
from pathlib import Path
import stat

from mod_manager import linked, exclusive, write_json
from jackboxctl import atomic_write, BACKENDS


def sha(data):
    return hashlib.sha256(data).hexdigest()


def bundle_root(raw):
    root = Path(raw).expanduser().absolute()
    if not root.is_dir() or any(linked(p) for p in (root, *root.parents)):
        raise ValueError("Выберите существующую папку игры или .app без ссылок.")
    return root.resolve()


def configs(root):
    resources = [root, root/"Contents"/"Resources"]
    resources += [p/"Contents"/"Resources" for p in root.glob("*.app") if not linked(p)]
    files = []
    for resource in resources:
        for path in (resource/"games").glob("*/jbg.config.jet"):
            if not path.is_file() or any(linked(p) for p in (path, *path.parents)):
                raise ValueError("Конфигурация игры содержит ссылку или специальный файл.")
            files.append(path)
    return sorted(set(files))


def decode(data):
    if len(data)>1024*1024:
        raise ValueError("Слишком большая конфигурация.")
    def pairs(items):
        result = {}
        for k,v in items:
            if k in result:
                raise ValueError("Дублирование ключа JSON.")
            result[k]=v
        return result
    obj = json.loads(data.decode("utf-8-sig"), object_pairs_hook=pairs)
    if not isinstance(obj,dict) or not isinstance(obj.get("serverUrl"),str):
        raise ValueError("Нет однозначного serverUrl в JSON-конфигурации.")
    return obj


def read_config(path):
    if path.stat().st_size>1024*1024:
        raise ValueError("Слишком большая конфигурация.")
    return path.read_bytes()


def get_state(root, state):
    directory = state/"native-servers"/sha(str(root).encode())
    journal = directory/"journal.json"
    records = json.loads(journal.read_text(encoding="utf-8")) if journal.exists() else {}
    return directory,journal,records


def safe_saved(root, rel):
    path = root/rel
    if not path.is_file() or path.is_absolute() and not path.is_relative_to(root) or any(linked(p) for p in (path,*path.parents)):
        raise ValueError("Сохранённая конфигурация недоступна.")
    # Reject traversal and journal paths outside the supported installation layout.
    if Path(rel).is_absolute() or ".." in Path(rel).parts or path not in configs(root):
        raise ValueError("Некорректный путь в журнале.")
    return path


def status(raw, state, mode):
    root=bundle_root(raw)
    _,_,records=get_state(root,state)
    rows=[]
    for path in configs(root):
        rel=path.relative_to(root).as_posix()
        data=read_config(path)
        try:
            actual=decode(data)["serverUrl"]
        except (ValueError,UnicodeError):
            actual="Неподдерживаемая конфигурация"
        rec=records.get(rel)
        changed=bool(rec and sha(data)!=rec["applied"])
        rows.append(dict(game=path.parent.name,path=rel,actual=actual,
                         configured=actual==BACKENDS.get(mode) and not changed,
                         managed=bool(rec),changed=changed))
    return dict(target=str(root),total=len(rows),configured=sum(r["configured"] for r in rows),games=rows,
                missing=sorted(set(records)-{r["path"] for r in rows}))


def operation(raw,state,mode,restore=False,preview=False,expected=None):
    root=bundle_root(raw)
    directory,journal,_=get_state(root,state)
    def prepare():
        _,_,records=get_state(root,state)
        paths=[safe_saved(root,rel) for rel in records] if restore else configs(root)
        if not paths:
            raise ValueError("Не найдено конфигураций games/*/jbg.config.jet.")
        next_records=dict(records)
        changes=[]
        for path in paths:
            rel=path.relative_to(root).as_posix()
            previous=read_config(path)
            record=records.get(rel)
            if record and sha(previous)!=record["applied"]:
                raise ValueError(path.parent.name+": конфигурация изменена вне лаунчера; запись отменена.")
            if restore:
                replacement=base64.b64decode(record["original"],validate=True)
                del next_records[rel]
            else:
                obj=decode(previous)
                if obj["serverUrl"]==BACKENDS[mode]:
                    continue
                obj["serverUrl"]=BACKENDS[mode]
                replacement=(json.dumps(obj,ensure_ascii=False,indent=2)+"\n").encode()
                next_records[rel]=dict(original=record["original"] if record else base64.b64encode(previous).decode(),
                                       applied=sha(replacement))
            changes.append((path,previous,replacement,stat.S_IMODE(path.stat().st_mode)))
        plan=sha(json.dumps([(p.relative_to(root).as_posix(),sha(a),sha(b)) for p,a,b,_ in changes],sort_keys=True).encode())
        return records,next_records,changes,plan
    def report(changes,plan):
        return dict(plan=plan,target=str(root),files=len(changes),
                    games=[dict(game=p.parent.name,before=decode(a)["serverUrl"],after=decode(b)["serverUrl"]) for p,a,b,_ in changes])
    if preview:
        _,_,changes,plan=prepare()
        return report(changes,plan)
    if not expected:
        raise ValueError("Сначала выполните предварительный просмотр.")
    with exclusive(directory):
        records,next_records,changes,plan=prepare()
        if plan!=expected:
            raise ValueError("Конфигурации изменились после просмотра.")
        # Persist an independent byte-exact recovery file before each transaction.
        if changes:
            recovery=directory/"recovery.json"
            if recovery.exists():
                raise ValueError("Есть незавершённая операция; сохраните журнал и восстановите файлы вручную.")
            write_json(recovery,dict(previous=records,files={p.relative_to(root).as_posix():base64.b64encode(a).decode() for p,a,_,_ in changes}))
            written=[]
            try:
                for path,previous,replacement,modebits in changes:
                    if read_config(path)!=previous:
                        raise ValueError("Файл изменился после предварительного просмотра.")
                    atomic_write(path,replacement,modebits)
                    written.append((path,previous,replacement,modebits))
                    if read_config(path)!=replacement:
                        raise ValueError("Проверка записанного файла не удалась.")
                write_json(journal,next_records)
            except Exception:
                for path,previous,replacement,modebits in reversed(written):
                    if read_config(path)!=replacement:
                        raise ValueError("Файл изменён во время отката. Резервная копия сохранена.")
                    atomic_write(path,previous,modebits)
                recovery.unlink()
                raise
            recovery.unlink()
        return report(changes,plan)
