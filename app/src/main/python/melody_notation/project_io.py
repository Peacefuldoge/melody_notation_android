"""Lossless schema guards and same-filesystem writes shared by both applications."""
from __future__ import annotations

import json
import os
from pathlib import Path
import shutil
import tempfile


class UnsupportedDocument(ValueError):
    """The original must remain untouched and may only be transferred as bytes."""


def _keys(data: dict, fields: set[str], location: str) -> None:
    if not isinstance(data, dict):
        raise ValueError(f'{location} 必须是 JSON 对象')
    extra = data.keys() - fields
    if extra:
        raise UnsupportedDocument(f'{location} 含未知字段 {", ".join(sorted(extra))}，只读，请保留原件')


def check_arrangement_keys(data: dict, *, bridge: bool = False) -> None:
    fields = {'format', 'version', 'title', 'bpm', 'tracks'}
    clip_fields = {'source', 'start_beat', 'trim_start', 'trim_end', 'gain', 'reversed'}
    # UI annotations belong to the bridge response, never to an on-disk document.
    if bridge:
        fields.update({'total_beats', 'file_path', 'arr_json', 'track_index'})
        clip_fields.update({'source_beats', 'effective_beats', 'missing'})
    _keys(data, fields, '多轨工程')
    for i, track in enumerate(data.get('tracks', []), 1):
        _keys(track, {'name', 'kind', 'instrument', 'muted', 'solo', 'clips'}, f'音轨 {i}')
        for j, clip in enumerate(track.get('clips', []), 1):
            _keys(clip, clip_fields, f'音轨 {i} 的片段 {j}')


def check_drum_keys(data: dict) -> None:
    fields = {'format', 'version', 'title', 'bpm', 'bars', 'kit', 'hits'}
    if data.get('version') == 2:
        fields.update({'tracks', 'next_track_number'})
        for i, track in enumerate(data.get('tracks', []), 1):
            _keys(track, {'name', 'id', 'sound'}, f'鼓轨 {i}')
    else:
        _keys(data['hits'], {'kick', 'snare', 'hihat'}, '旧版鼓轨')
    _keys(data, fields, '鼓点')


def _write_bytes(path: Path, content: bytes) -> None:
    with path.open('xb') as stream:
        stream.write(content)
        stream.flush()
        os.fsync(stream.fileno())


def atomic_write_text(path: Path, text: str) -> Path:
    """Flush a sibling temporary file before replacing the destination."""
    path = Path(path)
    if path.is_symlink():
        raise ValueError(f'不能写入符号链接：{path}')
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='.melody-save-', dir=path.parent) as directory:
        staged = Path(directory) / 'document'
        _write_bytes(staged, text.encode('utf-8'))
        if path.exists():
            shutil.copymode(path, staged)
        os.replace(staged, path)
    return path


def remap_sources(arrangement, root: Path, old: Path, new: Path) -> bool:
    """Remap one model, including snapshots used for undo, even after the move."""
    touched = False
    for track in arrangement.tracks:
        for clip in track.clips:
            source = (root / clip.source).resolve()
            if not source.is_relative_to(root):
                raise ValueError(f'片段来源超出项目：{clip.source}')
            if source.is_relative_to(old):
                clip.source = (new / source.relative_to(old)).relative_to(root).as_posix()
                touched = True
    return touched


def rename_with_references(root: Path, old: Path, new: Path) -> Path:
    """Prepare all references and byte backups before changing any live path."""
    from .arrangement import Arrangement
    from .drums import DrumPattern

    if new.exists() or new.is_symlink():
        raise FileExistsError(f'目标名称已存在：{new.name}')

    folder = old.is_dir()
    if not folder and old.suffix.lower() == '.mtrack':
        Arrangement.load(old)
        return old.rename(new)

    # A renamed folder can itself contain both source files and arrangements.
    drums = old.rglob('*') if folder else (old,)
    for drum in drums:
        if drum.suffix.lower() == '.drum' and drum.is_file() and not drum.is_symlink():
            DrumPattern.load(drum)
        elif drum.suffix.lower() == '.staff' and drum.is_file() and not drum.is_symlink():
            from .staff import StaffScore
            StaffScore.load(drum, strict=False)

    updates = []
    for path in root.rglob('*'):
        if path.suffix.lower() != '.mtrack' or not path.is_file() or path.is_symlink():
            continue
        if not path.resolve().is_relative_to(root):
            raise ValueError(f'音轨工程超出项目：{path}')
        original = path.read_bytes()
        arr = Arrangement.from_dict(json.loads(original.decode('utf-8')))
        if remap_sources(arr, root, old, new):
            arr.validate()
            target = new / path.relative_to(old) if folder and path.is_relative_to(old) else path
            content = json.dumps(arr.to_dict(), ensure_ascii=False, indent=2) + '\n'
            updates.append((path, target, original, content.encode('utf-8')))
    if not updates:
        return old.rename(new)

    staging = Path(tempfile.mkdtemp(prefix='.melody-rename-', dir=root))
    keep_backup = False
    try:
        journal = {'old': old.relative_to(root).as_posix(), 'new': new.relative_to(root).as_posix(),
                   'backups': {}}
        for i, (path, target, original, content) in enumerate(updates):
            backup, staged = staging / f'{i}.original', staging / f'{i}.new'
            _write_bytes(backup, original)
            _write_bytes(staged, content)
            shutil.copymode(path, backup)
            shutil.copymode(path, staged)
            journal['backups'][backup.name] = path.relative_to(root).as_posix()
        _write_bytes(staging / 'journal.json', json.dumps(journal).encode('utf-8'))
        if new.exists() or new.is_symlink():
            raise FileExistsError(f'目标名称已存在：{new.name}')
        old.rename(new)
        written = []
        try:
            for i, (_, target, original, _) in enumerate(updates):
                if target.read_bytes() != original:
                    raise OSError(f'编排已被其他程序修改：{target.name}')
                os.replace(staging / f'{i}.new', target)
                written.append((i, target))
        except BaseException:
            try:
                for i, target in reversed(written):
                    os.replace(staging / f'{i}.original', target)
                new.rename(old)
            except OSError as exc:
                keep_backup = True
                raise OSError(f'重命名回退未完成，请保留恢复目录：{staging}') from exc
            raise
        return new
    finally:
        if not keep_backup:
            shutil.rmtree(staging)
