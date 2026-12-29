"""Device-private bindings, immutable revision cache and ancestry tracking."""
from __future__ import annotations

from contextlib import contextmanager
from datetime import datetime
from hashlib import sha256
import json
import os
from pathlib import Path
import tempfile
import threading
from uuid import uuid4

from . import sync_transport as transport
from .project_bundle import pack_project
from .project_io import _write_bytes, atomic_write_text
from .sync_transaction import _install, disk_fingerprint, fingerprint, recover, recovery_pending
from .sync_transport import require_id

# Project folders carry only an opaque device-local key. A downloaded project
# can never supply its own journal, absolute folder, or authorization to publish.
KEY = ".melody-sync-id"
_MUTEX = threading.RLock()


def home() -> Path:
    if override := os.environ.get("MELODY_SYNC_HOME"):
        return Path(override).resolve()
    default = Path(os.environ.get("LOCALAPPDATA") or Path.home() / ".local" / "share")
    return (default / "MelodyNotation" / "sync").resolve()


def exchange_path(root: Path, value) -> Path:
    if not value or not Path(value).is_absolute():
        raise ValueError("请选择共享目录")
    folder = Path(value).resolve()
    if not folder.is_dir():
        raise OSError("共享目录暂时不可用，请检查文件夹或权限")
    for protected in (root, home()):
        if folder.is_relative_to(protected) or protected.is_relative_to(folder):
            raise ValueError("共享目录须与本地工程、同步记录分开存放")
    return folder


def device_path(root: Path, create=False) -> Path | None:
    key = root / KEY
    if not os.path.lexists(key):
        if not create:
            return None
        if root.is_relative_to(home()) or home().is_relative_to(root):
            raise ValueError("工程不能与同步记录目录重叠")
        # Never leave a truncated key in the project after a failed first bind.
        with tempfile.TemporaryDirectory(dir=root, prefix=".melody-key-") as tmp:
            staged = Path(tmp) / "key"
            _write_bytes(staged, uuid4().hex.encode("ascii"))
            _install(staged, key)
    transport.regular_size(key, 32)
    identity = require_id(key.read_text(encoding="ascii"))
    location = sha256(os.path.normcase(str(root)).encode("utf8")).hexdigest()
    cache = home() / f"{location}-{identity}"
    if create:
        cache.mkdir(parents=True, exist_ok=True, mode=0o700)
    return cache if cache.is_dir() else None


@contextmanager
def lock(cache: Path):
    """Serialize foreground checks, background saves and other app instances."""
    with _MUTEX, (cache / "lock").open("a+b") as stream:
        if os.name == "nt":
            import msvcrt
            stream.seek(0)
            msvcrt.locking(stream.fileno(), msvcrt.LK_NBLCK, 1)
        else:
            import fcntl
            fcntl.flock(stream.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield  # file close releases the OS lock, also on process exit


def read_state(cache: Path) -> dict:
    path = cache / "state.json"
    if not path.exists():
        return {"version": 1, "enabled": False, "folder": "", "project_id": "", "channels": {}}
    data = json.loads(path.read_text(encoding="utf8"))
    if data.get("version") != 1:
        raise ValueError("不支持的同步记录版本，请保留本机记录")
    return data


def recover_project(root: Path) -> None:
    cache = device_path(root)
    if cache and recovery_pending(cache):
        with lock(cache):
            recover(root, cache, read_state(cache).get("commit", ""))


class Store:
    def __init__(self, root, cache, state):
        self.root, self.cache, self.state = root, cache, state
        self.pid = require_id(state["project_id"])
        self.channel = state["channels"].setdefault(self.pid, {
            "head": "", "history": {}, "pending": [], "backups": [], "joining": False,
        })
        self.history = self.channel["history"]
        self.pending = self.channel["pending"]
        self.directory = cache / self.pid
        self.directory.mkdir(exist_ok=True)

    @property
    def head(self):
        return self.channel["head"]

    def save(self):
        atomic_write_text(self.cache / "state.json", json.dumps(self.state, ensure_ascii=False))

    def path(self, rev):
        return self.directory / (require_id(rev) + ".melodypack")

    def inspect(self, rev):
        path = self.path(rev)
        if transport.checksum(path) != self.history[rev]["sha256"]:
            raise ValueError(f"本机修订校验失败，请保留备份并检查同步记录：{rev}")
        return transport.verify(path, self.pid, rev)

    def backup(self, rev):
        report = self.inspect(rev)
        items = self.channel["backups"]
        items[:] = [item for item in items if item["revision_id"] != rev]
        items.insert(0, {"revision_id": rev, "name": report["name"],
                         "created": datetime.now().strftime("%Y-%m-%d %H:%M:%S")})

    def remember(self, report, digest, *, shared):
        previous = self.history.get(report["revision_id"], {})
        self.history[report["revision_id"]] = {
            "sha256": digest, "parents": report["parents"], "shared": shared,
            "authored": previous.get("authored", not shared),
        }

    def _capture_id(self, parents, capture):
        contents, directories = capture
        fields = [self.cache.name, self.pid, parents, contents, sorted(directories)]
        return sha256(json.dumps(fields, sort_keys=True).encode("utf8")).hexdigest()[:32]

    def find_interrupted_captures(self):
        """Offer intact local captures that never made it into the outbox.

        Only look on explicit backup requests. Listing works even if there
        is still no room to write state. Never publish these as new edits.
        """
        for path in self.directory.glob("*.melodypack"):
            rev = path.stem
            if rev in self.history or not transport.ID.fullmatch(rev):
                continue
            try:
                digest = transport.checksum(path)
                report = transport.verify(path, self.pid, rev)
                parents = report["parents"]
                if len(parents) > 1 or any(p not in self.history for p in parents):
                    continue
                if rev != self._capture_id(parents, fingerprint(report)):
                    continue
                created = datetime.fromtimestamp(path.stat().st_mtime)
            except (ValueError, OSError, OverflowError):
                # Leave incomplete or foreign files untouched and keep other backups accessible.
                continue
            self.remember(report, digest, shared=False)
            self.history[rev]["interrupted"] = True
            self.channel["backups"].append({
                "revision_id": rev, "name": report["name"] + "（本机未发出）",
                "created": created.strftime("%Y-%m-%d %H:%M:%S"),
            })

    def snapshot(self, root, parents, *, capture=None):
        if capture is not None:
            # A failed queue write can leave a complete, unique private copy.
            # Address only our own capture of this exact tree and parent, never
            # a peer's unregistered package or an unconfirmed merge.
            revision = self._capture_id(parents, capture)
            target = self.path(revision)
            if target.exists():
                digest = transport.checksum(target)
                report = transport.verify(target, self.pid, revision)
                previous = self.history.get(revision)
                if (previous and (not previous.get("interrupted") or previous["sha256"] != digest)
                        or report["parents"] != parents or fingerprint(report) != capture):
                    raise ValueError("待发快照与本地记录不符，请保留原件")
                self.remember(report, digest, shared=False)
                return report
        elif len(parents) == 2:
            # Concurrent confirmations of the same merge must converge. Distinct
            # outcomes or histories still generate separate branches for review.
            parents = sorted(parents)
            contents, directories = disk_fingerprint(root)
            fields = [self.pid, parents, contents, sorted(directories)]
            revision = sha256(json.dumps(fields, sort_keys=True).encode("utf8")).hexdigest()[:32]
        else:
            revision = uuid4().hex
        with tempfile.TemporaryDirectory(dir=self.directory) as tmp:
            archive = pack_project(root, Path(tmp) / "snapshot", {
                "project_id": self.pid, "revision_id": revision, "parents": parents,
                "reproducible": len(parents) == 2,
            })
            report = transport.verify(archive, self.pid, revision)
            if capture is not None and fingerprint(report) != capture:
                raise ValueError("生成待发快照时本地工程已改变，请重新检查")
            target = self.path(revision)
            if target.exists():
                # Retrying a merge after a failed local switch can revisit its ID.
                if transport.verify(target, self.pid, revision) != report:
                    raise ValueError("同一修订对应不同的本地内容，请保留原件")
            else:
                archive.rename(target)
            digest = transport.checksum(target)
        self.remember(report, digest, shared=False)
        return report

    def capture_local(self):
        """Persist a new head and outbox before touching a possibly offline provider."""
        current = disk_fingerprint(self.root)
        if self.head and current == fingerprint(self.inspect(self.head)):
            return
        report = self.snapshot(self.root, [self.head] if self.head else [], capture=current)
        self.channel["head"] = report["revision_id"]
        self.channel.pop("offer", None)
        if not self.channel["joining"]:
            self.pending.append(self.head)
        self.save()

    def _check_directory(self, records, binding):
        # A mount can disappear and leave an unrelated empty directory at
        # exactly the same path. Never send private queued work there.
        if not any(item["shared"] for item in self.history.values()):
            return []
        # The most recent public head is normally sufficient proof. If a
        # provider lost it, validate an older pair before repairing our own
        # publication. Never republish a peer's data on its behalf.
        latest = self.head
        while latest and not self.history[latest]["shared"]:
            latest = next(iter(self.history[latest]["parents"]), "")
        known = [(rev != latest, marker["size"], path, marker["sha256"])
                 for _, rev, path, marker in records
                 if rev in self.history and self.history[rev]["shared"]
                 and marker["sha256"] == self.history[rev]["sha256"]]
        for older, size, path, digest in sorted(known):
            try:
                if (transport.regular_size(path, transport.MAX_TOTAL) != size
                        or transport.checksum(path) != digest):
                    continue
            except PermissionError:
                raise
            except (OSError, ValueError):
                continue
            if older and latest:
                if not self.history[latest]["authored"]:
                    return ["共享目录中的对端版本暂不可用，已保留本地副本"]
                if latest not in self.pending:
                    self.pending.insert(0, latest)
            return []
        error = "所选位置找不到原同步工程，已暂停发送。请恢复原目录或新建独立同步工程"
        if binding:
            raise ValueError(error)
        raise OSError(error)

    def ingest(self, folder, *, binding=False):
        records, issues = transport.markers(folder, self.pid)
        issues.extend(self._check_directory(records, binding))
        for pid, rev, source, marker in records:
            if rev in self.history:
                item = self.history[rev]
                if item["sha256"] != marker["sha256"]:
                    # ZIP compression may differ across zlib builds. Compare
                    # validated manifests before treating two merges as equal.
                    if (len(item["parents"]) != 2
                            or transport.checksum(source) != marker["sha256"]
                            or transport.verify(source, pid, rev) != self.inspect(rev)):
                        raise ValueError(f"发现同一修订的不同内容，已中止自动处理：{rev}")
                    item["shared"] = True
                    if rev in self.pending:
                        self.pending.remove(rev)
                if item["shared"]:
                    continue
            try:
                report = transport.receive(source, marker, self.path(rev), pid, rev)
            except PermissionError:
                raise
            except (OSError, ValueError) as exc:
                issues.append(f"未接收 {source.name} · {exc}")
                continue
            self.remember(report, marker["sha256"], shared=True)
            if rev in self.pending:
                self.pending.remove(rev)
        self._check_graph()
        return issues

    def flush(self, folder):
        while self.pending:
            rev = self.pending[0]
            record = self.history[rev]
            transport.publish(folder, self.path(rev), self.inspect(rev), record["sha256"])
            record["shared"] = True
            self.pending.pop(0)
            self.save()

    def ancestors(self, revision):
        todo, seen = [revision], set()
        while todo:
            item = todo.pop()
            if item not in seen and item in self.history:
                seen.add(item)
                todo.extend(self.history[item]["parents"])
        return seen

    def _check_graph(self):
        # Kahn's algorithm. A missing parent may be in transit and isn't proof
        # of a common version. Reject cycles, including disconnected ones.
        counts = {rev: 0 for rev in self.history}
        for item in self.history.values():
            for parent in item["parents"]:
                if parent in counts:
                    counts[parent] += 1
        leaves = [rev for rev, count in counts.items() if not count]
        while leaves:
            for parent in self.history[leaves.pop()]["parents"]:
                if parent in counts:
                    counts[parent] -= 1
                    if counts[parent] == 0:
                        leaves.append(parent)
        if any(counts.values()):
            raise ValueError("修订历史存在循环，请检查共享目录")

    def tips(self):
        """Return unseen remote branches; a late ancestor never rolls back a head."""
        candidates = {rev for rev, item in self.history.items() if item["shared"]}
        for rev, item in self.history.items():
            if item["shared"]:
                candidates.difference_update(item["parents"])
        return sorted(candidates - self.ancestors(self.head))

    def common(self, incoming):
        shared = self.ancestors(self.head) & self.ancestors(incoming)
        latest = shared - {p for rev in shared for p in self.history[rev]["parents"]}
        return self.inspect(latest.pop()) if len(latest) == 1 else None
