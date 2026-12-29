"""Portable, lossless Melody projects. All entry names are project-relative POSIX paths."""
from __future__ import annotations

import hashlib
import json
import math
import os
from pathlib import Path
import shutil
import stat
import struct
import tempfile
import unicodedata
import uuid
import zipfile
import zlib

from .arrangement import Arrangement
from .core import parse_text
from .drums import DrumPattern
from .project_io import UnsupportedDocument
from .workspace import MANIFEST

try:
    from .staff import StaffScore
except ModuleNotFoundError as exc:
    if exc.name != __package__ + ".staff":
        raise
    StaffScore = None


MAX_TOTAL = 64 * 1024 * 1024
MAX_FILE = 8 * 1024 * 1024
MAX_ITEMS = 2048
MUSIC = {".jianpu", ".drum", ".mtrack", ".staff"}
ATTACHMENTS = {".wav", ".mid", ".midi", ".png", ".jpg", ".jpeg", ".pdf"}
RESERVED = {"nul", "con", "prn", "aux", "conin$", "conout$"} | {
    prefix + digit for prefix in ("com", "lpt") for digit in "0123456789¹²³"
}


def _check(condition, message):
    if not condition:
        raise ValueError(message)


def _portable(name):
    _check(isinstance(name, str) and len(name) <= 1024, "文件路径无效或过长")
    parts = name.split("/")
    _check(len(parts) <= 32, f"目录层数超限 {name}")
    for part in parts:
        if (not part or part.endswith((".", " ")) or len(part.encode("utf8")) > 255
                or (part.startswith(".") and name != MANIFEST)
                or any(c in '<>:"\\|?*' or ord(c) < 32 for c in part)
                or part.split(".", 1)[0].rstrip().casefold() in RESERVED):
            raise ValueError(f"不支持的工程路径 {name}")
    return parts


def _check_tree(files, directories):
    """Include implicit directories, so A/x and a/y also collide on Windows."""
    _check(len(files) + len(directories) <= MAX_ITEMS, "工程包条目过多")
    seen = {}
    for name in [*directories, *files]:
        parts = _portable(name)
        for end in range(1, len(parts) + 1):
            prefix = "/".join(parts[:end])
            key = unicodedata.normalize("NFC", prefix).casefold()
            _check(seen.setdefault(key, prefix) == prefix, f"路径重名 {prefix}")
            if end < len(parts) or name in directories:
                _check(prefix not in files, f"文件与目录重名 {prefix}")
    _check(MANIFEST in files, f"缺少 {MANIFEST}")
    for name in files:
        _check(name == MANIFEST or Path(name).suffix.lower() in MUSIC | ATTACHMENTS,
               f"不支持的附件 {name}")


def _json(content):
    def unique(pairs):
        obj = dict(pairs)
        _check(len(obj) == len(pairs), "JSON 字段重复")
        return obj

    obj = json.loads(content.decode("utf-8"), object_pairs_hook=unique)
    _check(isinstance(obj, dict), "需要 JSON 对象")
    return obj


def _verify_clips(data, lengths, drafts):
    """Read the raw paths even for muted/solo tracks and unsupported extensions."""
    for i, track in enumerate(data.get("tracks", []), 1):
        expected = {"melody": ".jianpu", "drum": ".drum", "staff": ".staff"}.get(track.get("kind", "melody"))
        for j, clip in enumerate(track.get("clips", []), 1):
            source = clip["source"]
            _portable(source)
            where = f"音轨 {i} 片段 {j} ({source})"
            _check(source in lengths, f"{where} 缺少素材")
            if source in drafts:
                raise ValueError(f"{where} 引用的简谱尚未完成 · {drafts[source]}")
            _check(expected is None or Path(source).suffix.lower() == expected, f"{where} 素材类型不匹配")
            length = lengths[source]
            start, end = clip.get("trim_start", 0), clip.get("trim_end")
            for key in ("trim_start", "start_beat", "gain"):
                value = clip.get(key, 0)
                _check(math.isfinite(value) and value >= 0, f"{where} {key} 无效")
            if end is not None:
                _check(math.isfinite(end) and start < end, f"{where} 裁剪范围无效")
            if length is not None:
                _check(start < length and (end is None or end <= length + 1e-6),
                       f"{where} 裁剪超过素材的 {length:g} 拍")


class _Project:
    """Parse one asset at a time without retaining an uncompressed project in memory."""
    def __init__(self):
        self.name = ""
        self.lengths = {}
        self.drafts = {}
        self.features = set()
        self.issues = []

    def visit(self, path, content):
        suffix = Path(path).suffix.lower()
        if suffix in ATTACHMENTS:
            return
        if suffix in {".jianpu", ".drum", ".staff"}:
            self.lengths[path] = None
        try:
            if suffix == ".jianpu":
                score = parse_text(content.decode("utf8"), strict=False)
                # A standalone draft is portable. Arrangement playback requires
                # strict timing, including after a muted track is unmuted.
                issues = score.validate()
                if issues:
                    self.drafts[path] = issues[0]
                self.lengths[path] = sum(n.beats for bar in score.measures for n in bar)
                return
            data = _json(content)
            if path == MANIFEST:
                self.name = data["name"]
                _check(isinstance(self.name, str) and len(_portable(self.name)) == 1, "无效项目名称")
                if (data.get("format") != "melody-notation-project" or data.get("version") != 1
                        or data.keys() - {"format", "version", "name"}):
                    raise UnsupportedDocument("工程清单包含未支持的格式、版本或字段")
            elif suffix == ".drum":
                self.lengths[path] = DrumPattern.from_dict(data).beats
            elif suffix == ".staff":
                self.features.add("staff.v1")
                if StaffScore is None or data.get("version") != 1 or data.get("format") != "melody-staff":
                    raise UnsupportedDocument("此版本不支持该五线谱")
                score = StaffScore.from_dict(data, strict=True)
                self.lengths[path] = score.measure_count * score.beats_per_bar
            elif suffix == ".mtrack":
                if data.get("version") == 1:
                    _verify_clips(data, self.lengths, self.drafts)
                Arrangement.from_dict(data)
        except UnsupportedDocument as exc:
            self.issues.append(f"{path} · {exc}")
        except (KeyError, ValueError, TypeError, IndexError, AttributeError, ArithmeticError) as exc:
            raise ValueError(f"{path} · {exc}") from exc


def _assets_first(name):
    return (Path(name).suffix.lower() == ".mtrack", name)


def list_attachments(root: Path) -> list[str]:
    """Return only opt-in media. Never add a sidecar or credential by default."""
    available = []
    _inventory(Path(root), set(), available)
    return sorted(available)


def _inventory(root, attachments, available=None):
    files, directories = {}, set()
    _check(root.is_dir() and not root.is_symlink(), "请选择工程目录")

    def scan(folder, hidden=False):
        for path in folder.iterdir():
            name = path.relative_to(root).as_posix()
            if path.name in {".trash", ".git"}:
                continue
            if path.name.casefold() == MANIFEST and name != MANIFEST:
                raise ValueError(f"工程中存在嵌套项目，请分别打包：{name}")
            excluded = hidden or (path.name.startswith(".") and name != MANIFEST) or path.name == "__pycache__"
            info = path.lstat()
            if stat.S_ISLNK(info.st_mode) or getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
                raise ValueError(f"工程包含链接 {name}")
            if excluded:
                if stat.S_ISDIR(info.st_mode):
                    scan(path, hidden=True)
                elif path.suffix.lower() in MUSIC:
                    raise ValueError(f"隐藏路径含有乐谱，请先移动或改名：{name}")
                continue
            if stat.S_ISDIR(info.st_mode):
                _portable(name)
                directories.add(name)
                scan(path)
            elif name == MANIFEST or path.suffix.lower() in MUSIC or name in attachments:
                _check(stat.S_ISREG(info.st_mode) and info.st_size <= MAX_FILE, f"文件类型无效或过大 {name}")
                files[name] = info.st_size
            elif available is not None and path.suffix.lower() in ATTACHMENTS:
                available.append(name)
            _check(len(files) + len(directories) <= MAX_ITEMS, "工程包条目过多")

    scan(root)
    _check_tree(files, directories)
    _check(attachments <= files.keys(), "找不到选定的附件")
    _check(sum(files.values()) <= MAX_TOTAL, "工程包文件总量超限")
    return files, directories


def _read_source(root, name):
    path = root / name
    _check(not path.is_symlink() and path.resolve().is_relative_to(root), f"非法工程链接 {name}")
    with path.open("rb") as stream:
        content = stream.read(MAX_FILE + 1)
    _check(len(content) <= MAX_FILE, f"文件过大 {name}")
    return content


def _record(path, content):
    return {"path": path, "size": len(content), "sha256": hashlib.sha256(content).hexdigest()}


def pack_project(root: Path, output: Path, metadata: dict | None = None) -> Path:
    """Pack an existing project without rewriting its files or any previous archive."""
    root, output = Path(root).absolute(), Path(output)
    if os.path.lexists(output):
        raise FileExistsError(output)
    metadata = metadata or {}
    attachments = set(metadata.get("attachments", ()))
    sizes, directories = _inventory(root, attachments)
    project, files = _Project(), []
    # Do not stage in a newly created subdirectory of the project being scanned.
    with tempfile.TemporaryFile() as staging:
        with zipfile.ZipFile(staging, "w", compression=zipfile.ZIP_DEFLATED) as archive:
            def add_entry(name, content):
                if metadata.get("reproducible"):
                    # A simultaneous merge on two devices should transfer the
                    # same bytes, regardless of local clock or ZIP host OS.
                    entry = zipfile.ZipInfo(name)
                    entry.create_system = 3
                    archive.writestr(entry, content, compress_type=zipfile.ZIP_DEFLATED)
                else:
                    archive.writestr(name, content)

            for name in sorted(sizes, key=_assets_first):
                content = _read_source(root, name)
                _check(len(content) == sizes[name], f"打包时文件已变化 {name}")
                project.visit(name, content)
                files.append(_record(name, content))
                add_entry("project/" + name, content)
            header = {
                "format": "melody-project-bundle", "version": 1,
                "project_id": metadata.get("project_id") or uuid.uuid4().hex,
                "revision_id": metadata.get("revision_id") or uuid.uuid4().hex,
                "parents": metadata.get("parents", []),
                "required_features": sorted(project.features),
                "directories": sorted(directories), "files": files,
            }
            encoded = json.dumps(header, ensure_ascii=False).encode("utf8")
            _check(len(encoded) <= MAX_FILE and sum(sizes.values()) + len(encoded) <= MAX_TOTAL,
                   "工程清单或文件总量超限")
            add_entry("bundle.json", encoded)
        _check(staging.tell() <= MAX_TOTAL, "压缩包过大")
        _check(_inventory(root, attachments) == (sizes, directories), "打包期间工程目录已变化")
        for item in files:
            name = item["path"]
            _check(_record(name, _read_source(root, name)) == item, f"打包期间文件已变化 {name}")
        staging.seek(0)
        with output.open("xb") as target:
            try:
                shutil.copyfileobj(staging, target)
                target.flush()
                os.fsync(target.fileno())
            except BaseException:
                target.close()
                output.unlink()
                raise
    return output


def _read_member(archive, name):
    # Limit actual decompression as well as declared sizes in the ZIP directory.
    with archive.open(name) as stream:
        content = stream.read(MAX_FILE + 1)
    _check(len(content) == archive.getinfo(name).file_size, f"文件大小不符 {name}")
    return content


def _read_archive(path, stage=None):
    _check(path.is_file() and path.stat().st_size <= MAX_TOTAL, "工程包不存在或超过大小限制")
    with zipfile.ZipFile(path) as archive:
        entries = archive.infolist()
        _check(len(entries) <= MAX_ITEMS + 1, "工程包条目过多")
        _check(sum(item.file_size for item in entries) <= MAX_TOTAL, "解压后总大小超限")
        names = set()
        for item in entries:
            name = item.orig_filename
            _check(name == item.filename and name not in names, f"重复或非法路径 {name}")
            names.add(name)
            _check(item.file_size <= MAX_FILE and not item.flag_bits & 1, f"文件过大或已加密 {name}")
            _check(item.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED), "压缩方式不支持")
            _check(stat.S_IFMT(item.external_attr >> 16) in (0, stat.S_IFREG)
                   and not item.external_attr & (stat.FILE_ATTRIBUTE_REPARSE_POINT | stat.FILE_ATTRIBUTE_DIRECTORY),
                   f"不允许链接或特殊条目 {name}")
            _check(name == "bundle.json" or name.startswith("project/"), f"未知条目 {name}")
            if name != "bundle.json":
                _portable(name[8:])
        _check("bundle.json" in names, "缺少 bundle.json")
        header = _json(_read_member(archive, "bundle.json"))
        _check(header.get("format") == "melody-project-bundle", "无法识别的工程包")
        files = header["files"]
        directories = header.get("directories", [])
        features = header["required_features"]
        for key in ("project_id", "revision_id"):
            _check(isinstance(header[key], str) and header[key].strip(), "工程标识无效")
        for seq in (directories, features, header["parents"]):
            _check(isinstance(seq, list) and all(isinstance(i, str) for i in seq)
                   and len(seq) == len(set(seq)), "清单列表无效或重复")
        records = {entry["path"]: entry for entry in files}
        _check(len(records) == len(files) and {"project/" + n for n in records} == names - {"bundle.json"},
               "文件清单与工程包内容不符")
        _check_tree(records, set(directories))
        project = _Project()
        fields = {"format", "version", "project_id", "revision_id", "parents",
                  "required_features", "files", "directories"}
        if header.get("version") != 1 or header.keys() - fields:
            project.issues.append("工程包包含未支持的版本或字段")
        for name in sorted(records, key=_assets_first):
            content = _read_member(archive, "project/" + name)
            _check(_record(name, content) == records[name], f"文件大小或校验值不符 {name}")
            project.visit(name, content)
            if stage is not None:
                target = stage / name
                target.parent.mkdir(parents=True, exist_ok=True)
                with target.open("xb") as stream:
                    stream.write(content)
        if stage is not None:
            for directory in directories:
                (stage / directory).mkdir(parents=True, exist_ok=True)
        project.features.update(features)
        unknown = project.features - ({"staff.v1"} if StaffScore is not None else set())
        if unknown:
            project.issues.append("缺少功能 " + ", ".join(sorted(unknown)))
        return {
            "name": project.name, "status": "read_only" if project.issues else "ready",
            "issues": project.issues, "required_features": sorted(project.features), "files": files,
            "directories": directories,
            "project_id": header["project_id"], "revision_id": header["revision_id"], "parents": header["parents"],
        }


def inspect_bundle(path: Path) -> dict:
    """Verify structure, file digests and references without extracting to disk."""
    try:
        return _read_archive(Path(path))
    except (OSError, ValueError, KeyError, TypeError, AttributeError, RuntimeError,
            ArithmeticError, EOFError, IndexError, struct.error, zlib.error, zipfile.BadZipFile) as exc:
        return {"name": "", "status": "blocked", "issues": [str(exc)], "files": [],
                "required_features": [], "directories": [], "project_id": "", "revision_id": "", "parents": []}


def import_project_copy(path: Path, destination: Path) -> Path:
    """Validate and stage a new independent copy. Never merge into an existing project."""
    path, destination = Path(path), Path(destination)
    if os.path.lexists(destination):
        raise FileExistsError(destination)
    for parent in destination.resolve().parents:
        _check(not (parent / MANIFEST).is_file(), f"不能创建嵌套项目，请选择其他位置：{parent}")
    _portable(destination.name)
    report = inspect_bundle(path)
    if report["status"] != "ready":
        raise ValueError("\n".join(report["issues"]))
    with tempfile.TemporaryDirectory(prefix=".melody-import-", dir=destination.parent) as tmp:
        stage = Path(tmp) / "project"
        stage.mkdir()
        _check(_read_archive(path, stage) == report, "导入期间工程包已变化")
        if os.path.lexists(destination):
            raise FileExistsError(destination)
        stage.rename(destination)
    return destination
