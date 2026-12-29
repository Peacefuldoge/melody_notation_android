"""Immutable exchange over ordinary directories, including Android's private SAF mirror.

A completed transfer is a pair with the same stem. The random transfer suffix
allows retry after a crash without replacing even a partial file. Timestamps,
directory order and the display name are never authorities for revision order.
"""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import stat
import tempfile
from uuid import uuid4

from .project_bundle import MANIFEST, MAX_TOTAL, MUSIC, _json, inspect_bundle

ID = re.compile(r"[0-9a-f]{32}")
MARKER = re.compile(r"melody-([0-9a-f]{32})-([0-9a-f]{32})-[0-9a-f]{32}\.ready")
MAX_MARKER = 4096


def require_id(value: str) -> str:
    if not isinstance(value, str) or not ID.fullmatch(value):
        raise ValueError("同步工程或修订标识无效")
    return value


def regular_size(path: Path, maximum: int) -> int:
    data = path.lstat()
    if (not stat.S_ISREG(data.st_mode) or data.st_size > maximum
            or getattr(data, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT):
        raise ValueError(f"同步文件过大或包含链接：{path.name}")
    return data.st_size


def _transfer(source: Path, target: Path | None = None) -> str:
    """Bound streaming even if a provider grows a file during the read."""
    expected = regular_size(source, MAX_TOTAL)
    digest = hashlib.sha256()
    total = 0
    with source.open("rb") as stream:
        dest = target.open("xb") if target else None
        try:
            while chunk := stream.read(256 * 1024):
                total += len(chunk)
                if total > expected:
                    raise ValueError(f"传输期间文件变化：{source.name}")
                digest.update(chunk)
                if dest:
                    dest.write(chunk)
            if total != expected:
                raise ValueError(f"同步文件未传完：{source.name}")
            if dest:
                dest.flush()
                os.fsync(dest.fileno())
        finally:
            if dest:
                dest.close()
    return digest.hexdigest()


def checksum(path: Path) -> str:
    return _transfer(path)


def verify(path: Path, project: str, revision: str) -> dict:
    """Validate the full bundle, not just the transfer's outer checksum."""
    report = inspect_bundle(path)
    if report["status"] != "ready":
        raise ValueError("；".join(report["issues"]) or "无法打开同步包")
    if report["project_id"] != project or report["revision_id"] != revision:
        raise ValueError("完成标记与工程包标识不符")
    if len(report["parents"]) > 2 or revision in report["parents"]:
        raise ValueError("修订不能以自己为父版本，或有两个以上父版本")
    for parent in report["parents"]:
        require_id(parent)
    for item in report["files"]:
        name = item["path"]
        if name != MANIFEST and Path(name).suffix.lower() not in MUSIC:
            raise ValueError(f"自动同步不接收附件，请另行导入工程包：{name}")
    return report


def markers(folder: Path, project: str = "") -> tuple[list, list[str]]:
    """A marker alone identifies a selectable channel, never an applicable change."""
    records, issues = [], []
    for path in folder.iterdir():
        match = MARKER.fullmatch(path.name)
        if not match or (project and match[1] != project):
            continue
        try:
            regular_size(path, MAX_MARKER)
            with path.open("rb") as stream:
                raw = stream.read(MAX_MARKER + 1)
            if len(raw) > MAX_MARKER:
                raise ValueError("完成标记过大")
            data = _json(raw)
            size, name = data["size"], data["name"]
            if (not isinstance(name, str) or not 1 <= len(name) <= 255
                    or any(ord(c) < 32 for c in name)
                    or type(size) is not int or not 0 < size <= MAX_TOTAL
                    or not re.fullmatch("[0-9a-f]{64}", data["sha256"])):
                raise ValueError("标记格式不正确")
            records.append((match[1], match[2], path.with_suffix(".melodypack"), data))
        except PermissionError:
            # A partial listing is not evidence that this directory is safe to publish to.
            raise
        except (OSError, KeyError, ValueError, TypeError, RecursionError):
            issues.append(f"已忽略不完整的完成标记 {path.name}")
    return sorted(records), issues


def discover(folder: Path) -> list[dict]:
    projects = {}
    for pid, _, _, marker in markers(folder)[0]:
        projects[pid] = marker["name"]
    return [{"name": value, "project_id": key} for key, value in sorted(projects.items())]


def receive(source: Path, marker: dict, cache: Path, project: str, revision: str) -> dict:
    if regular_size(source, MAX_TOTAL) != marker["size"]:
        raise ValueError("同步包大小不符，文件可能尚未传完")
    with tempfile.TemporaryDirectory(dir=cache.parent) as tmp:
        temp = Path(tmp) / "transfer"
        if _transfer(source, temp) != marker["sha256"]:
            raise ValueError("工程包摘要不符，等待重新传输")
        report = verify(temp, project, revision)
        if cache.exists():
            if checksum(cache) != marker["sha256"]:
                raise ValueError("此修订已存在另一份内容")
        else:
            temp.rename(cache)
        return report


def publish(folder: Path, snapshot: Path, report: dict, digest: str) -> None:
    project, revision = report["project_id"], report["revision_id"]
    stem = f"melody-{project}-{revision}-{uuid4().hex}"
    target = folder / (stem + ".melodypack")
    if _transfer(snapshot, target) != digest or checksum(target) != digest:
        raise OSError("写入后校验不符，本地版本保留在队列中")
    encoded = json.dumps({"sha256": digest, "name": report["name"], "size": target.stat().st_size},
                         ensure_ascii=False, separators=(",", ":")).encode("utf8")
    marker = folder / (stem + ".ready")
    with marker.open("xb") as stream:
        stream.write(encoded)
        stream.flush()
        os.fsync(stream.fileno())
    # A provider can accept the write but expose a short marker after close.
    # Do not acknowledge even the first publication until both halves match.
    if regular_size(marker, MAX_MARKER) != len(encoded):
        raise OSError("完成标记写入不完整，已保留待发版本")
    with marker.open("rb") as stream:
        if stream.read(len(encoded) + 1) != encoded:
            raise OSError("完成标记校验不符，已保留待发版本")
