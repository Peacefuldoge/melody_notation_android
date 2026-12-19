"""Disk-backed Melody projects and independent in-memory score tabs.

Projects are folders; every *.jianpu is a normal, portable text file. A small
manifest records project identity without hiding musical data in a database.
On Android (or when send2trash is unavailable), deleted files/projects are moved
into a `.trash/<timestamp>_<name>` directory under app storage.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import datetime
import json
import os
from pathlib import Path
import re
import shutil
from typing import Optional

from .core import Score, parse_text, text_from_score

MANIFEST = '.melody-project.json'


class WorkspaceError(ValueError):
    pass


def _soft_trash(target: Path, trash_base: Path | None = None) -> Path:
    """Move a deleted file or directory into `<base>/.trash/<timestamp>_<name>`."""
    base = Path(trash_base).resolve() if trash_base is not None else target.parent.resolve()
    trash_dir = base / '.trash'
    trash_dir.mkdir(parents=True, exist_ok=True)
    stamp = datetime.now().strftime('%Y%m%d_%H%M%S_%f')
    dest = trash_dir / f'{stamp}_{target.name}'
    counter = 1
    while dest.exists():
        dest = trash_dir / f'{stamp}_{counter}_{target.name}'
        counter += 1
    shutil.move(str(target), str(dest))
    return dest


_TRASH_NAME_RE = re.compile(r'^(\d{8}_\d{6}_\d{6})(?:_(\d+))?_(.+)$')


def _parse_trash_entry_name(trash_name: str, entry: Path) -> tuple[str, str]:
    """Return ``(original_name, deleted_at_iso)`` for an entry in `.trash/`."""
    m = _TRASH_NAME_RE.match(trash_name)
    if m:
        raw_ts, _, orig = m.groups()
        try:
            dt = datetime.strptime(raw_ts, '%Y%m%d_%H%M%S_%f')
            return orig, dt.strftime('%Y-%m-%d %H:%M:%S')
        except ValueError:
            pass
    try:
        mtime = datetime.fromtimestamp(entry.stat().st_mtime).strftime('%Y-%m-%d %H:%M:%S')
    except OSError:
        mtime = ''
    return trash_name, mtime


def _trash_item_kind(entry: Path) -> str:
    if entry.is_dir():
        return 'project' if (entry / MANIFEST).is_file() else 'folder'
    ext = entry.suffix.lower()
    if ext == '.jianpu':
        return 'jianpu'
    if ext == '.drum':
        return 'drum'
    if ext == '.mtrack':
        return 'mtrack'
    return 'folder' if entry.is_dir() else 'jianpu'


def _path_size_bytes(entry: Path) -> int:
    try:
        if entry.is_file() and not entry.is_symlink():
            return entry.stat().st_size
        if entry.is_dir() and not entry.is_symlink():
            total = 0
            for child in entry.rglob('*'):
                if child.is_file() and not child.is_symlink():
                    try:
                        total += child.stat().st_size
                    except OSError:
                        pass
            return total
    except OSError:
        pass
    return 0


def _resolve_trash_entry(storage_root: str | Path, trash_name: str) -> tuple[Path, Path]:
    """Safely resolve a single direct child inside `<storage_root>/.trash/`."""
    name = str(trash_name or '').strip()
    if not name or name in ('.', '..') or '/' in name or '\\' in name:
        raise WorkspaceError('无效的回收站项目名称')
    root = Path(storage_root).expanduser().resolve()
    trash_dir = (root / '.trash').resolve()
    if not trash_dir.is_dir():
        raise WorkspaceError('回收站为空或不存在')
    entry = trash_dir / name
    if entry.is_symlink():
        raise WorkspaceError('不支持操作回收站中的符号链接')
    resolved = entry.resolve()
    if resolved.parent != trash_dir or not resolved.exists():
        raise WorkspaceError(f'找不到回收站项目：{name}')
    return root, resolved


def _unique_destination(parent: Path, original_name: str, is_file: bool) -> Path:
    dest = parent / original_name
    if not dest.exists():
        return dest
    if is_file:
        p = Path(original_name)
        stem, suffix = p.stem, p.suffix
    else:
        stem, suffix = original_name, ''
    counter = 1
    while True:
        candidate = parent / f'{stem} ({counter}){suffix}'
        if not candidate.exists():
            return candidate
        counter += 1


def list_trash_items(storage_root: str | Path) -> list[dict]:
    """List soft-deleted projects, folders, and documents in `<storage_root>/.trash/`."""
    root = Path(storage_root).expanduser().resolve()
    trash_dir = root / '.trash'
    if not trash_dir.is_dir():
        return []
    items = []
    for entry in trash_dir.iterdir():
        if entry.is_symlink():
            continue
        original_name, deleted_at = _parse_trash_entry_name(entry.name, entry)
        items.append({
            'trash_name': entry.name,
            'original_name': original_name,
            'kind': _trash_item_kind(entry),
            'deleted_at': deleted_at,
            'size_bytes': _path_size_bytes(entry),
            'full_path': str(entry.resolve()),
        })
    items.sort(key=lambda item: (item['deleted_at'], item['trash_name']), reverse=True)
    return items


def restore_trash_entry(
    storage_root: str | Path,
    trash_name: str,
    target_project_root: str | Path | None = None,
) -> dict:
    """Restore a trashed project into storage_root or a file/folder into target_project_root."""
    root, entry = _resolve_trash_entry(storage_root, trash_name)
    kind = _trash_item_kind(entry)
    original_name, _ = _parse_trash_entry_name(entry.name, entry)
    clean_name = validate_name(original_name)

    if kind == 'project':
        dest_parent = root
    else:
        if not target_project_root or not str(target_project_root).strip():
            raise WorkspaceError('还原文档或文件夹需要指定目标工程目录')
        dest_parent = Path(target_project_root).expanduser().resolve()
        if not dest_parent.is_dir():
            raise WorkspaceError(f'目标工程目录不存在：{dest_parent}')

    dest = _unique_destination(dest_parent, clean_name, is_file=entry.is_file())
    shutil.move(str(entry), str(dest))

    # If a restored project was renamed due to collision, sync its manifest name.
    if kind == 'project' and dest.name != clean_name:
        manifest = dest / MANIFEST
        if manifest.is_file():
            try:
                data = json.loads(manifest.read_text(encoding='utf-8'))
                if isinstance(data, dict):
                    data['name'] = dest.name
                    manifest.write_text(
                        json.dumps(data, ensure_ascii=False, indent=2) + '\n',
                        encoding='utf-8',
                    )
            except (OSError, ValueError, TypeError):
                pass

    return {
        'restored_path': str(dest),
        'kind': kind,
        'name': dest.name,
    }


def delete_trash_entry(storage_root: str | Path, trash_name: str) -> dict:
    """Permanently delete a single item from `<storage_root>/.trash/`."""
    _, entry = _resolve_trash_entry(storage_root, trash_name)
    if entry.is_dir():
        shutil.rmtree(entry)
    else:
        entry.unlink()
    return {'deleted_trash_name': str(trash_name)}


def empty_trash_dir(storage_root: str | Path) -> dict:
    """Permanently remove all entries inside `<storage_root>/.trash/`."""
    root = Path(storage_root).expanduser().resolve()
    trash_dir = root / '.trash'
    if not trash_dir.is_dir():
        return {'removed_count': 0}
    removed = 0
    for entry in list(trash_dir.iterdir()):
        if entry.is_symlink() or entry.is_file():
            entry.unlink()
        elif entry.is_dir():
            shutil.rmtree(entry)
        removed += 1
    return {'removed_count': removed}


@dataclass
class ScoreTab:
    score_model: Score
    path: Optional[Path] = None
    is_sample: bool = False
    label: str = '未命名'
    modified: bool = False
    selected: tuple[int, int] | None = None
    slur_anchor: tuple[int, int] | None = None
    undo_stack: list[Score] = field(default_factory=list)
    redo_stack: list[Score] = field(default_factory=list)
    source_text: str = ''
    source_dirty: bool = False
    instrument: str = 'piano'
    speed_label: str = '1.00×'
    scroll_y: float = 0.0

    @property
    def dirty(self) -> bool:
        return self.modified or self.source_dirty

    @property
    def title(self) -> str:
        return self.path.name if self.path else self.label


class ProjectWorkspace:
    def __init__(self, root: Path):
        root = Path(root).expanduser().resolve()
        if not root.is_dir():
            raise WorkspaceError(f'项目目录不存在：{root}')
        self.root = root

    @classmethod
    def create(cls, parent: Path, name: str) -> 'ProjectWorkspace':
        clean = validate_name(name)
        parent = Path(parent).expanduser().resolve()
        if not parent.is_dir():
            raise WorkspaceError('请选择已存在的父目录')
        project = parent / clean
        if project.exists():
            raise FileExistsError(f'已存在同名文件夹：{project}')
        project.mkdir()
        (project / MANIFEST).write_text(
            json.dumps({'format': 'melody-notation-project', 'version': 1, 'name': clean},
                       ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        return cls(project)

    @property
    def name(self) -> str:
        manifest = self.root / MANIFEST
        if manifest.is_file():
            try:
                return str(json.loads(manifest.read_text(encoding='utf-8')).get('name') or self.root.name)
            except (ValueError, OSError, TypeError):
                pass
        return self.root.name

    def resolve(self, relative: str | Path) -> Path:
        raw = Path(relative)
        if raw.is_absolute():
            raise WorkspaceError('请使用项目内部的相对路径')
        resolved = (self.root / raw).resolve()
        if resolved == self.root or not resolved.is_relative_to(self.root):
            raise WorkspaceError('路径必须位于当前项目内部')
        return resolved

    def list_scores(self) -> list[Path]:
        return sorted((p for p in self.root.rglob('*.jianpu')
                       if p.is_file() and not p.is_symlink() and p.resolve().is_relative_to(self.root)
                       and not any(part.startswith('.') for part in p.relative_to(self.root).parts)),
                      key=lambda p: str(p.relative_to(self.root)).casefold())

    def list_assets(self) -> list[Path]:
        """All visible project documents: notation, drum patterns and arrangements."""
        return sorted((p for p in self.root.rglob('*')
                       if p.is_file() and p.suffix.lower() in ('.jianpu', '.drum', '.mtrack')
                       and not p.is_symlink() and p.resolve().is_relative_to(self.root)
                       and not any(part.startswith('.') for part in p.relative_to(self.root).parts)),
                      key=lambda p: str(p.relative_to(self.root)).casefold())

    def new_asset(self, relative: str, kind: str) -> Path:
        """Create a .drum/.mtrack safely, without overwriting existing files."""
        from .drums import default_drum_pattern
        from .arrangement import Arrangement
        if kind not in ('drum', 'mtrack'):
            raise WorkspaceError('只支持 drum 或 mtrack')
        path = self.resolve(relative)
        if path.suffix.lower() != '.' + kind:
            raise WorkspaceError(f'文件后缀必须是 .{kind}')
        validate_name(path.stem)
        if path.exists():
            raise FileExistsError(f'同名文件已存在：{path.name}')
        if not path.parent.is_dir():
            raise WorkspaceError('上级目录不存在')
        data = (default_drum_pattern(path.stem).to_dict() if kind == 'drum' else
                Arrangement(path.stem).to_dict())
        with path.open('x', encoding='utf-8') as f:
            json.dump(data, f, ensure_ascii=False, indent=2)
            f.write('\n')
        return path

    def list_dirs(self) -> list[Path]:
        return sorted((p for p in self.root.rglob('*')
                       if p.is_dir() and not p.is_symlink() and p.resolve().is_relative_to(self.root)
                       and not any(part.startswith('.') for part in p.relative_to(self.root).parts)),
                      key=lambda p: str(p.relative_to(self.root)).casefold())

    def new_folder(self, relative: str) -> Path:
        p = self.resolve(relative)
        validate_name(p.name)
        if p.exists():
            raise FileExistsError(f'文件夹已存在：{p.name}')
        if not p.parent.is_dir():
            raise WorkspaceError('请先建立上级子项目')
        p.mkdir()
        return p

    def new_score(self, relative: str, text: str) -> Path:
        p = self.resolve(relative)
        if p.suffix.lower() != '.jianpu':
            raise WorkspaceError('新乐谱必须使用 .jianpu 扩展名')
        validate_name(p.stem)
        if p.exists():
            raise FileExistsError(f'乐谱已存在：{p.name}')
        if not p.parent.is_dir():
            raise WorkspaceError('请选择存在的项目或子文件夹')
        score = parse_text(text, strict=False)
        with p.open('x', encoding='utf-8') as f:
            f.write(text_from_score(score))
        return p

    def rename(self, relative: str | Path, new_name: str) -> Path:
        current = self.resolve(relative)
        if not current.exists() or current.is_symlink():
            raise WorkspaceError('找不到需要重命名的项目项')
        new_name = validate_name(new_name)
        if current.is_file():
            ext = current.suffix.lower()
            if ext not in ('.jianpu', '.drum', '.mtrack'):
                raise WorkspaceError('只能重命名 Melody 文档')
            if not new_name.lower().endswith(ext):
                new_name += ext
        destination = self.resolve(current.relative_to(self.root).parent / new_name)
        if destination.exists():
            raise FileExistsError('目标名称已存在')
        updates = []
        if current.is_dir() or current.suffix.lower() in ('.jianpu', '.drum'):
            from .arrangement import Arrangement
            for arr_file in self.root.rglob('*.mtrack'):
                if arr_file.is_symlink() or not arr_file.is_file():
                    continue
                arr = Arrangement.load(arr_file)
                touched = False
                for track in arr.tracks:
                    for clip in track.clips:
                        source = (self.root / clip.source).resolve()
                        if source == current or (current.is_dir() and source.is_relative_to(current)):
                            replaced = (destination / source.relative_to(current) if current.is_dir() else destination)
                            clip.source = replaced.relative_to(self.root).as_posix()
                            touched = True
                if touched:
                    new_arr_file = (destination / arr_file.relative_to(current) if
                                    current.is_dir() and arr_file.is_relative_to(current) else arr_file)
                    updates.append((new_arr_file, arr))
        current.rename(destination)
        for arr_file, arr in updates:
            arr.save(arr_file)
        return destination

    def delete(self, relative: str | Path) -> Path:
        """Move one project document/subfolder into soft-trash under app storage."""
        raw = Path(relative)
        if raw.is_absolute() or not raw.parts or raw == Path('.'):
            raise WorkspaceError('只能删除当前项目内部的文件或子文件夹')
        candidate = self.root
        for component in raw.parts:
            candidate = candidate / component
            if candidate.is_symlink():
                raise WorkspaceError('为了安全，不支持从项目树删除符号链接')
        target = self.resolve(raw)
        if not target.exists():
            raise WorkspaceError('要删除的项目项已不存在')
        if not (target.is_file() and target.suffix.lower() in ('.jianpu', '.drum', '.mtrack')
                or target.is_dir()):
            raise WorkspaceError('只能删除 Melody 文件或项目子文件夹')
        _soft_trash(target, trash_base=self.root.parent)
        return target

    def delete_project(self) -> Path:
        """Move a Melody-created project directory into soft-trash."""
        manifest = self.root / MANIFEST
        if manifest.is_symlink() or not manifest.is_file():
            raise WorkspaceError('该目录没有有效的 Melody 项目标识，不能在软件内删除整个目录')
        try:
            data = json.loads(manifest.read_text(encoding='utf-8'))
        except (OSError, ValueError, TypeError) as exc:
            raise WorkspaceError('项目标识无效，已阻止整项目删除') from exc
        if not isinstance(data, dict) or data.get('format') != 'melody-notation-project':
            raise WorkspaceError('项目标识无效，已阻止整项目删除')
        if self.root == Path(self.root.anchor):
            raise WorkspaceError('不能删除磁盘根目录')
        _soft_trash(self.root, trash_base=self.root.parent)
        try:
            forget_project(self.root)
        except OSError:
            pass
        return self.root


def validate_name(name: str) -> str:
    name = name.strip()
    if (not name or name in ('.', '..') or len(name) > 120
        or any(c in name for c in '/\\:*?"<>|') or name.endswith(('.', ' '))):
        raise WorkspaceError('名称不能留空，也不能包含 Windows 文件名禁用字符')
    return name


def recent_projects_file() -> Path:
    override = os.environ.get('MELODY_RECENT_PROJECTS_FILE')
    if override:
        return Path(override).expanduser()
    base = Path(os.environ.get('APPDATA') or (Path.home() / '.config'))
    return base / 'MelodyNotation' / 'recent-projects.json'


def load_recent_projects(limit: int = 12) -> list[Path]:
    try:
        content = json.loads(recent_projects_file().read_text(encoding='utf-8'))
        if not isinstance(content, list):
            return []
    except (OSError, ValueError, TypeError):
        return []
    seen: set[Path] = set()
    result = []
    for raw in content:
        if not isinstance(raw, str):
            continue
        path = Path(raw).expanduser().resolve()
        if path.is_dir() and path not in seen:
            seen.add(path)
            result.append(path)
        if len(result) >= limit:
            break
    return result


def remember_project(path: Path, limit: int = 12) -> list[Path]:
    path = Path(path).expanduser().resolve()
    items = [path] + [p for p in load_recent_projects(limit) if p != path]
    items = items[:limit]
    target = recent_projects_file()
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps([str(p) for p in items], ensure_ascii=False, indent=2),
                      encoding='utf-8')
    return items


def forget_project(path: Path) -> list[Path]:
    """Remove an entry from the recent-projects history without deleting files."""
    path = Path(path).expanduser().resolve()
    items = [p for p in load_recent_projects() if p != path]
    target = recent_projects_file()
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_text(json.dumps([str(p) for p in items], ensure_ascii=False, indent=2),
                      encoding='utf-8')
    return items
