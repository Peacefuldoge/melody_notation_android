"""User-authorized shared-folder synchronization for Qt and Android.

Publishing is automatic after binding. Receiving never applies a proposal:
only a matching preview token, explicit confirmation and a clean editor can
authorize a switch. Standalone bundle imports have no binding.
"""
from __future__ import annotations

from contextlib import contextmanager
import errno
from hashlib import sha256
import json
from pathlib import Path
import tempfile
from uuid import uuid4
from zipfile import ZipFile

from . import sync_transaction as transaction
from . import sync_transport as transport
from .project_bundle import _read_member, import_project_copy, pack_project
from .sync_plan import plan_sync
from .sync_store import Store, device_path, exchange_path, lock, read_state, recover_project

__all__ = ["plan_sync", "sync_command", "recover_project"]


def _result(state=None, **fields):
    state = state or {}
    pid = state.get("project_id", "")
    channel = state.get("channels", {}).get(pid, {})
    enabled = state.get("enabled", False)
    pending = len(channel.get("pending", []))
    # Reading local state cannot certify delivery or remote freshness.
    status, message = "disabled", "未启用同步"
    if enabled:
        status, message = "idle", "已启用同步"
        if pending:
            status, message = "queued", f"有 {pending} 个本地版本等待发送"
        elif channel.get("offer"):
            message = "有变更待核对，请重新检查"
    result = dict(enabled=enabled, folder=state.get("folder", ""), project_id=pid,
                  status=status, pending=pending, token="", message=message, backup="",
                  revision_id=channel.get("head", ""), incoming_id="", added=[], changed=[],
                  deleted=[], conflicts=[], directory_added=[], directory_deleted=[])
    result.update(fields)
    return result


def _delta(plan):
    return {k: plan[k] for k in ("added", "deleted", "changed", "directory_added", "directory_deleted")}


@contextmanager
def _assemble(store, incoming, plan):
    """Materialize only verified sources. Revalidate the composite, including muted clips."""
    with tempfile.TemporaryDirectory(dir=store.directory) as tmp:
        project = Path(tmp) / "merged"
        project.mkdir()
        for name in plan["directories"]:
            (project / name).mkdir(parents=True, exist_ok=True)
        with ZipFile(store.path(store.head)) as local, ZipFile(store.path(incoming)) as other:
            for name, origin in plan["sources"].items():
                source = local if origin == "local" else other
                target = project / name
                target.parent.mkdir(parents=True, exist_ok=True)
                with target.open("xb") as output:
                    output.write(_read_member(source, "project/" + name))
        yield project


def _plan(store, incoming, restore=False):
    local = store.inspect(store.head)
    other = store.inspect(incoming)
    base = local if restore else store.common(incoming)
    plan = plan_sync(base, local, other)
    if restore:
        plan["status"] = "restore"
    if plan["status"] == "merge":
        try:
            with _assemble(store, incoming, plan) as tree:
                # Packing validates trim ranges, references and the combined size.
                pack_project(tree, tree.parent / "validated.melodypack")
        except ValueError as exc:
            plan = plan_sync(None, local, other)
            plan["reason"] = f"合并后无法完整打开，请保留双方工程。{exc}"
    return plan


def _token(store, rev, plan):
    # Include the channel, immutable versions and exact reviewed decisions.
    identity = json.dumps([store.pid, store.head, rev, plan], sort_keys=True).encode("utf8")
    return sha256(identity).hexdigest()


def _proposal(store, rev, *, restore=False):
    plan = _plan(store, rev, restore)
    status = plan["status"]
    message = {"incoming": "收到新版本，确认后才会更新本机工程",
               "merge": "双方修改可以合并，请核对差异",
               "restore": "恢复前将备份当前工程，请核对差异",
               "conflict": plan["reason"]}.get(status)
    if not message:
        raise ValueError("此版本已处理，请重新检查")
    token = _token(store, rev, plan)
    store.channel["offer"] = {"token": token, "incoming": rev, "restore": restore}
    store.save()
    return _result(store.state, status=status, message=message, incoming_id=rev, token=token,
                   conflicts=plan["conflicts"], **_delta(plan))


def _retry_message(exc: OSError) -> str:
    if exc.errno in (errno.ENOSPC, getattr(errno, "EDQUOT", errno.ENOSPC)) or getattr(exc, "winerror", 0) in (39, 112):
        cause = "存储空间不足，请检查设备可用空间和共享目录配额"
    elif exc.errno == errno.EROFS:
        cause = "共享目录为只读，请恢复写入权限"
    elif isinstance(exc, PermissionError):
        cause = "无法访问同步文件，请检查读写权限和目录授权"
    else:
        cause = "暂时离线"
    return f"{cause}。保留本地版本并等待重试。{exc}"


def _refresh(store, issues=None):
    store.capture_local()
    try:
        folder = exchange_path(store.root, store.state["folder"])
        if str(folder) != store.state["folder"]:
            raise OSError("共享目录路径已变更，请重新选择")
        if issues is None:
            issues = store.ingest(folder)
        store.flush(folder)
    except OSError as exc:
        store.save()
        return _result(store.state, status="queued" if store.pending else "warning",
                       message=_retry_message(exc))
    tips = store.tips()
    if tips:
        report = _proposal(store, tips[0])
        if len(tips) > 1:
            report["message"] += f"。有 {len(tips)} 个分支待核对，将逐一处理"
    else:
        store.channel.pop("offer", None)
        store.save()
        report = _result(store.state, message="已启用同步" if issues else "已同步")
    if issues:
        report["message"] = f"{issues[0]}（共 {len(issues)} 项）。" + report["message"]
        if not tips:
            report["status"] = "warning"
    return report


def _bind(root, cache, state, folder, project_id=""):
    if state["enabled"]:
        raise ValueError("请先停用原同步目录再重新绑定")
    # Joining a project is opt-in. Do not publish the user's unrelated local
    # project just because its folder happens to have the same name.
    pid = transport.require_id(project_id) if project_id else uuid4().hex
    state.update(project_id=pid, folder=str(folder), enabled=True)
    store = Store(root, cache, state)
    issues = store.ingest(folder, binding=True)
    if not store.head and project_id:
        tips = store.tips()
        if not tips:
            raise ValueError(issues[0] if issues else "未找到该工程的完整版本，请等待传输完成")
        local = transaction.disk_fingerprint(root)
        identical = [rev for rev in tips if transaction.fingerprint(store.inspect(rev)) == local]
        if identical:
            store.channel["head"] = identical[0]
        else:
            store.channel["joining"] = True
    store.channel.pop("offer", None)
    return _refresh(store, issues)


def _commit(store, before, target, incoming, *, queue, backup_other):
    def advance(txn):
        if backup_other:
            store.backup(incoming)
        store.backup(before["revision_id"])
        store.channel.update(head=target["revision_id"], joining=False)
        store.channel.pop("offer", None)
        if queue:
            store.pending.append(store.head)
        store.state["commit"] = txn
        store.save()

    transaction.switch(store.root, store.cache, before, target, store.path(target["revision_id"]),
                       advance, lambda: read_state(store.cache).get("commit", ""))


def _apply(store, offer, *, resolution="merge", confirmed=False, dirty=(), recording=False):
    if confirmed is not True or dirty or recording:
        raise ValueError("请先保存草稿、结束录音并明确确认后再应用")
    incoming, restore = offer["incoming"], offer["restore"]
    if not store.state["enabled"] and not restore:
        raise ValueError("同步已停用")
    before = store.inspect(store.head)
    if transaction.disk_fingerprint(store.root) != transaction.fingerprint(before):
        raise ValueError("本地工程已改变，请重新预览")
    plan = _plan(store, incoming, restore)
    if _token(store, incoming, plan) != offer["token"]:
        raise ValueError("预览已过期，请重新检查")
    status = plan["status"]
    allowed = {"incoming": ("merge",), "merge": ("merge",), "conflict": ("local", "incoming"),
               "restore": ("restore",)}
    if resolution not in allowed.get(status, ()):
        raise ValueError("请根据预览选择处理方式，冲突不能自动合并")
    joining = store.channel["joining"]
    take_remote = status == "incoming" or (joining and resolution == "incoming")
    if take_remote:
        target = store.inspect(incoming)
    else:
        if status == "conflict":
            # Both full versions remain recoverable even after a whole-side choice.
            plan["sources"] = {}
            selected = before if resolution == "local" else store.inspect(incoming)
            plan["directories"] = selected["directories"]
            for item in selected["files"]:
                plan["sources"][item["path"]] = resolution
        parents = [store.head] if restore else ([incoming] if joining else [store.head, incoming])
        with _assemble(store, incoming, plan) as tree:
            target = store.snapshot(tree, parents)
    changes = _delta(plan_sync(before, before, target))
    _commit(store, before, target, incoming, queue=not take_remote, backup_other=status == "conflict")
    return _result(store.state, status="applied", message="已更新本机工程，原版已备份",
                   backup=before["revision_id"], **changes)


def _execute(store, action, token="", **options):
    channel, state = store.channel, store.state
    if action == "disable":
        state["enabled"] = False
        channel.pop("offer", None)
        store.save()
        return _result(state, message="同步已停用，本地版本和待发队列已保留")
    if action == "refresh":
        return _refresh(store) if state["enabled"] else _result(state)
    if action in ("backups", "preview_backup"):
        store.find_interrupted_captures()
    if action == "backups":
        return _result(state, backups=channel["backups"])
    if action == "preview_backup":
        rev = transport.require_id(options.get("revision_id"))
        if not any(v["revision_id"] == rev for v in channel["backups"]):
            raise ValueError("没有这份备份")
        store.capture_local()
        return _proposal(store, rev, restore=True)
    offer = channel.get("offer")
    if not token or not offer or token != offer["token"]:
        raise ValueError("预览已过期，请重新检查")
    if action == "copy":
        rev = offer["incoming"]
        store.inspect(rev)
        destination = Path(options["destination"]).resolve()
        if destination.is_relative_to(Path(state["folder"])) or destination.is_relative_to(store.cache):
            raise ValueError("请在共享目录和同步记录以外另存副本")
        path = import_project_copy(store.path(rev), destination)
        return _result(state, status="copied", path=str(path), message=f"已另存为 {path.name}")
    if action == "apply":
        return _apply(store, offer, **options)
    raise ValueError(f"未知同步操作：{action}")


def sync_command(root: str | Path, action: str, **options) -> dict:
    """One common command interface for a desktop folder or a private Android mirror."""
    root = Path(root).resolve()
    if not root.is_dir():
        raise ValueError("工程目录不存在")
    if action in ("discover", "bind"):
        folder = exchange_path(root, options.get("folder"))
        if action == "discover":
            return _result(projects=transport.discover(folder))
    cache = device_path(root, create=action == "bind")
    if not cache:
        if action in ("status", "refresh", "disable", "backups"):
            return _result(backups=[])
        raise ValueError("请先绑定共享目录")
    if action == "status":
        return _result(read_state(cache))
    with lock(cache):
        state = read_state(cache)
        transaction.recover(root, cache, state.get("commit", ""))
        if action == "bind":
            return _bind(root, cache, state, folder, options.get("project_id", ""))
        if not state["project_id"]:
            if action in ("refresh", "disable", "backups"):
                return _result(backups=[])
            raise ValueError("请先绑定共享目录")
        return _execute(Store(root, cache, state), action, **options)
