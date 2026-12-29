"""Crash recovery for a confirmed project update.

The journal lives in device-private storage. Only managed files change. Each
original is parked on the same filesystem before installing any replacement,
and an immutable whole-project backup is retained separately. The atomic write
of the channel state (including the transaction ID) is the commit point.
"""
from __future__ import annotations

import errno
import json
import os
from pathlib import Path
import stat
from uuid import uuid4
from zipfile import ZipFile

from .project_bundle import _inventory, _portable, _read_member, _read_source, _record
from .project_io import _write_bytes, atomic_write_text
from .sync_transport import checksum, require_id


def files(report):
    return {item["path"]: item["sha256"] for item in report["files"]}


def fingerprint(report):
    return files(report), set(report["directories"])


def disk_fingerprint(root):
    entries, dirs = _inventory(root, set())
    return {name: _record(name, _read_source(root, name))["sha256"] for name in entries}, dirs


def _check_link(path):
    if os.path.lexists(path):
        meta = path.lstat()
        if stat.S_ISLNK(meta.st_mode) or getattr(meta, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
            raise ValueError(f"拒绝写入链接：{path.name}")


def _live(root, name):
    current = root
    for part in _portable(name):
        current = current / part
        _check_link(current)
    return current


def _install(staged, destination):
    """Never overwrite a path concurrently created by another editor."""
    if os.name == "nt":
        # Unlike POSIX rename, MoveFile on Windows fails if destination exists.
        staged.rename(destination)
    else:
        _install_posix(staged, destination)


def _install_posix(staged, destination):
    try:
        os.link(staged, destination)
    except OSError as exc:
        if exc.errno not in {errno.EACCES, errno.EPERM, errno.EOPNOTSUPP, errno.ENOSYS}:
            raise
        # Android may forbid link(2) even in the app's own filesystem.
        # Java NIO without REPLACE_EXISTING fails if the target is occupied.
        try:
            from java.io import File
            from java.nio.file import Files
        except ImportError:
            raise exc
        Files.move(File(str(staged)).toPath(), File(str(destination)).toPath())
    else:
        staged.unlink()


def _cleanup(work, entries):
    # Nothing else, even in our own staging directory, may be removed.
    _check_link(work)
    for i in range(len(entries)):
        for suffix in ("new", "old", "undo"):
            (work / f"{i}.{suffix}").unlink(missing_ok=True)
    if work.exists():
        work.rmdir()


def _undo(root, work, journal):
    """Idempotent if power is lost again while rolling back."""
    # Park ALL installations before restoring ANY original. On a case-insensitive
    # volume X and x can denote two successive files but never coexist.
    for i, (name, old, new) in reversed(list(enumerate(journal["entries"]))):
        undo = work / f"{i}.undo"
        if not new or undo.exists():
            continue
        live = _live(root, name)
        parked, staged = work / f"{i}.old", work / f"{i}.new"
        _check_link(parked)
        _check_link(staged)
        if old and not parked.exists():
            # Never moved, or already restored by an earlier recovery attempt.
            continue
        if not live.exists() or (staged.exists() and not os.path.samefile(staged, live)):
            continue
        if checksum(live) != new:
            raise ValueError(f"回退期间文件有新修改，请保留 {name} 和 {work}")
        live.rename(undo)
    for name in sorted(journal["created_dirs"], reverse=True):
        folder = _live(root, name)
        if folder.is_dir() and not any(folder.iterdir()):
            folder.rmdir()
    for name in sorted(journal["removed_dirs"]):
        _live(root, name).mkdir(exist_ok=True)
    for i, (name, old, _) in enumerate(journal["entries"]):
        parked = work / f"{i}.old"
        if not old or not parked.exists():
            continue
        _check_link(parked)
        live = _live(root, name)
        if live.exists():
            # A POSIX process may have exited between link() and unlink().
            if os.path.samefile(parked, live):
                continue
            raise ValueError(f"回退期间发现外部写入，请保留 {name} 和 {work}")
        _install(parked, live)


def recovery_pending(cache: Path) -> bool:
    return (cache / "journal.json").exists() or (cache / "rollback.json").exists()


def recover(root: Path, cache: Path, commit: str) -> bool:
    path = cache / "journal.json"
    restored = cache / "rollback.json"
    if restored.exists():
        if path.exists():
            raise ValueError(f"存在两份同步恢复记录，请保留工程与备份：{cache}")
        path = restored
    elif not path.exists():
        return False
    _check_link(path)
    journal = json.loads(path.read_text(encoding="utf8"))
    txn = require_id(journal["id"])
    work = root / (".melody-apply-" + txn)
    _check_link(work)
    if path != restored and txn != commit and journal["prepared"]:
        if not work.is_dir():
            raise ValueError(f"缺少同步回退目录，请保留工程与备份：{cache}")
        _undo(root, work, journal)
        # Mark rollback complete before cleanup, even when the failed commit
        # left no space for a second copy of the journal. If rename itself
        # fails, the original journal still permits another recovery attempt.
        path.rename(restored)
        path = restored
    _cleanup(work, journal["entries"])
    path.unlink()
    return True


def switch(root: Path, cache: Path, before: dict, after: dict, archive: Path,
           commit, current_commit) -> None:
    """Install verified bytes, then advance the head in one private-state commit."""
    old, old_dirs = fingerprint(before)
    new, new_dirs = fingerprint(after)
    if old.keys() & new_dirs or new.keys() & old_dirs:
        raise ValueError("文件与目录类型发生变化，请另存工程副本")
    entries = [(p, old.get(p), new.get(p)) for p in sorted(old.keys() | new.keys())
               if old.get(p) != new.get(p)]
    txn = uuid4().hex
    work = root / (".melody-apply-" + txn)
    journal = {"id": txn, "prepared": False, "entries": entries,
               "created_dirs": sorted(new_dirs - old_dirs),
               "removed_dirs": sorted(old_dirs - new_dirs)}
    path = cache / "journal.json"
    if recovery_pending(cache) or os.path.lexists(work):
        raise ValueError("上次同步仍需恢复")
    atomic_write_text(path, json.dumps(journal))
    try:
        work.mkdir()
        with ZipFile(archive) as source:
            for i, (name, _, digest) in enumerate(entries):
                if digest:
                    staged = work / f"{i}.new"
                    _write_bytes(staged, _read_member(source, "project/" + name))
                    if checksum(staged) != digest:
                        raise ValueError(f"待写入内容已变化：{name}")
        if disk_fingerprint(root) != (old, old_dirs):
            raise ValueError("本地文件在预览后有变动，请重新检查")
        journal["prepared"] = True
        atomic_write_text(path, json.dumps(journal))
        for i, (name, expected, _) in enumerate(entries):
            if expected:
                parked = work / f"{i}.old"
                _live(root, name).rename(parked)
                if checksum(parked) != expected:
                    raise ValueError(f"文件在确认后被修改：{name}")
        for name in reversed(journal["removed_dirs"]):
            _live(root, name).rmdir()  # fail closed if the folder contains private data
        for name in journal["created_dirs"]:
            _live(root, name).mkdir()
        for i, (name, _, digest) in enumerate(entries):
            if digest:
                _install(work / f"{i}.new", _live(root, name))
        if disk_fingerprint(root) != (new, new_dirs):
            raise ValueError("写入后项目与预览不一致")
        commit(txn)
    except Exception:
        recover(root, cache, current_commit())
        raise
    recover(root, cache, txn)
