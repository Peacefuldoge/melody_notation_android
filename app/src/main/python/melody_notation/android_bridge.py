"""Single JSON bridge API called by Kotlin via Chaquopy.

Every public function returns a JSON string:
    {"ok": true, "data": ...}  or  {"ok": false, "error": "..."}
except ``render_single_note_pcm`` and ``render_drum_hit_pcm``, which return raw
16-bit mono PCM bytes at 22050 Hz for low-latency Android AudioTrack playback.
"""
from __future__ import annotations

from copy import deepcopy
import json
from pathlib import Path
import threading
import wave

from .core import (
    KEYS,
    Note,
    ORNAMENTS,
    Score,
    blank_score_text,
    parse_text,
    text_from_score,
)
from .editing import (
    DURATIONS,
    add_slur,
    clear_slur,
    delete_note,
    existing_slurs,
    reflow_measures,
    smart_insert_note,
    update_note,
)
from .midi import INSTRUMENTS, export_midi
from .audio import SAMPLE_RATE, _tone, export_audio
from .png import SCORE_THEMES, export_png, render_score
from .drums import (
    DRUM_KITS,
    DRUM_LABELS,
    DRUM_VOICES,
    KIT_LABELS,
    DrumPattern,
    export_drum_audio,
    export_drum_midi,
    render_drum_hit,
    sample_drum_pattern,
)
from .arrangement import (
    Arrangement,
    Clip,
    Track,
    add_clip,
    export_arrangement_audio,
    export_arrangement_midi,
    find_project_root,
    resolve_source,
    source_beats,
)
from .staff import StaffScore
from .staff_convert import jianpu_to_staff
from .staff_mobile import append_recording, apply_edit, staff_payload, staff_preview
from .staff_render import export_staff_png
from .timeline_ops import split_clip
from .project_io import atomic_write_text, check_arrangement_keys
from .preview_engine import render_preview
from .performance import PerformanceSession
from .audio_to_score import transcribe_wav_to_jianpu
from .vision import transcribe_image
from .workspace import (
    MANIFEST,
    ProjectWorkspace,
    WorkspaceError,
    delete_trash_entry,
    empty_trash_dir,
    list_trash_items,
    restore_trash_entry,
    validate_name,
)
from .wav_io import float_to_pcm16_bytes
from . import harmony

INSTRUMENT_LABELS = {
    'piano': '钢琴 Piano',
    'music_box': '八音盒 Music Box',
    'guitar': '吉他 Guitar',
    'violin': '小提琴 Violin',
    'strings': '弦乐合奏 Strings',
    'flute': '长笛 Flute',
    'clarinet': '单簧管 Clarinet',
    'gameboy': 'Game Boy 8-bit',
}

_RECORDING_LOCK = threading.Lock()
_RECORDING_SESSIONS: dict[str, PerformanceSession] = {}
_MAX_RECORDING_SESSIONS = 16


def _ok(data: dict) -> str:
    return json.dumps({'ok': True, 'data': data}, ensure_ascii=False)


def _err(exc: Exception | str) -> str:
    return json.dumps({'ok': False, 'error': str(exc)}, ensure_ascii=False)


def _samples_dir() -> Path:
    return Path(__file__).resolve().parent / 'samples'


def _read_sample(filename: str) -> str:
    path = _samples_dir() / filename
    return path.read_text(encoding='utf-8')


def _doc_kind(path: Path) -> str:
    if path.is_dir():
        return 'folder'
    ext = path.suffix.lower()
    if ext == '.jianpu':
        return 'jianpu'
    if ext == '.drum':
        return 'drum'
    if ext == '.mtrack':
        return 'mtrack'
    if ext == '.staff':
        return 'staff'
    return 'unknown'


def _discover_projects(storage_root: Path) -> list[dict]:
    if not storage_root.is_dir():
        return []
    projects = []
    for entry in sorted(storage_root.iterdir(), key=lambda p: p.name.casefold()):
        if not entry.is_dir() or entry.is_symlink() or entry.name.startswith('.'):
            continue
        if (entry / ".melody-sync-id").is_file():
            # A failed switch may have temporarily parked the manifest. Recovery
            # errors must reach the UI rather than silently hiding the project.
            from .sync_store import recover_project
            recover_project(entry.resolve())
        manifest = entry / MANIFEST
        if not manifest.is_file():
            continue
        try:
            ws = ProjectWorkspace(entry)
            projects.append({
                'name': ws.name,
                'path': str(ws.root),
                'doc_count': len(ws.list_assets()),
            })
        except Exception:
            continue
    return projects


def _invalid_bars(score: Score) -> list[int]:
    result = []
    for i, bar in enumerate(score.measures, 1):
        if bar and abs(sum(n.beats for n in bar) - score.beats_per_bar) > 1e-5:
            result.append(i)
    return result


def _score_payload(score: Score, source_text: str, file_path: str | None = None) -> dict:
    measures_json = []
    current_key = score.key
    note_count = 0
    for bi, bar in enumerate(score.measures, 1):
        current_key = score.key_changes.get(bi, current_key)
        bar_items = []
        for ni, n in enumerate(bar, 1):
            note_count += 1
            try:
                pitch = n.midi_pitch(current_key)
            except ValueError:
                pitch = None
            bar_items.append({
                'bar': bi,
                'index': ni,
                'degree': n.degree,
                'octave': n.octave,
                'beats': n.beats,
                'accidental': n.accidental,
                'dotted': n.dotted,
                'token': n.token,
                'slur_start': n.slur_start,
                'slur_end': n.slur_end,
                'ornament': n.ornament,
                'midi_pitch': pitch,
            })
        measures_json.append(bar_items)

    payload = {
        'source_text': source_text,
        'title': score.title,
        'key': score.key,
        'bpm': score.bpm,
        'numerator': score.numerator,
        'denominator': score.denominator,
        'beats_per_bar': score.beats_per_bar,
        'key_changes': {str(k): v for k, v in sorted(score.key_changes.items())},
        'measures': measures_json,
        'bar_beats': [round(sum(n.beats for n in bar), 4) for bar in score.measures],
        'invalid_bars': _invalid_bars(score),
        'issues': score.validate(strict=False),
        'note_count': note_count,
        'bar_count': len(score.measures),
    }
    if file_path is not None:
        payload['file_path'] = str(Path(file_path))
    return payload


def _drum_payload(pattern: DrumPattern, file_path: str | None = None) -> dict:
    canonical = pattern.to_dict()
    payload = {
        **canonical,
        'steps': pattern.steps,
        'beats': pattern.beats,
        'drum_json': json.dumps(canonical, ensure_ascii=False, indent=2),
    }
    if file_path is not None:
        payload['file_path'] = str(Path(file_path))
    return payload


def _parse_arrangement_json(arr_json: str) -> Arrangement:
    raw = json.loads(arr_json)
    check_arrangement_keys(raw, bridge=True)
    cleaned_tracks = []
    for t in raw.get('tracks', []):
        cleaned_clips = []
        for c in t.get('clips', []):
            cleaned_clips.append({
                'source': c['source'],
                'start_beat': float(c.get('start_beat', 0.0)),
                'trim_start': float(c.get('trim_start', 0.0)),
                'trim_end': None if c.get('trim_end') is None else float(c['trim_end']),
                'reversed': bool(c.get('reversed', False)),
                'gain': float(c.get('gain', 1.0)),
            })
        cleaned_tracks.append({
            'name': t['name'],
            'kind': t.get('kind', 'melody'),
            'instrument': t.get('instrument', 'piano'),
            'muted': bool(t.get('muted', False)),
            'solo': bool(t.get('solo', False)),
            'clips': cleaned_clips,
        })
    canonical = {
        'format': raw.get('format', 'melody-mtrack'),
        'version': raw.get('version', 1),
        'title': raw.get('title', '新音轨工程'),
        'bpm': int(raw.get('bpm', 120)),
        'tracks': cleaned_tracks,
    }
    return Arrangement.from_dict(canonical)


def _arrangement_payload(arr: Arrangement, arr_path: str | None = None) -> dict:
    canonical = arr.to_dict()
    enriched_tracks = []
    total_beats = 0.0
    for track in arr.tracks:
        enriched_clips = []
        for clip in track.clips:
            missing = False
            src_len = None
            if arr_path:
                try:
                    resolved = resolve_source(arr_path, clip.source)
                    src_len = float(source_beats(resolved))
                except Exception:
                    missing = True
            if src_len is None:
                src_len = float(clip.trim_end) if clip.trim_end is not None else 4.0
            end_beat = src_len if clip.trim_end is None else float(clip.trim_end)
            effective_beats = max(0.0, round(end_beat - clip.trim_start, 4))
            total_beats = max(total_beats, round(clip.start_beat + effective_beats, 4))
            enriched_clips.append({
                'source': clip.source,
                'start_beat': clip.start_beat,
                'trim_start': clip.trim_start,
                'trim_end': clip.trim_end,
                'reversed': clip.reversed,
                'gain': clip.gain,
                'source_beats': src_len,
                'effective_beats': effective_beats,
                'missing': missing,
            })
        enriched_tracks.append({
            'name': track.name,
            'kind': track.kind,
            'instrument': track.instrument,
            'muted': track.muted,
            'solo': track.solo,
            'clips': enriched_clips,
        })

    payload = {
        'format': canonical['format'],
        'version': canonical['version'],
        'title': arr.title,
        'bpm': arr.bpm,
        'tracks': enriched_tracks,
        'total_beats': total_beats,
        'arr_json': json.dumps(canonical, ensure_ascii=False, indent=2),
    }
    if arr_path is not None:
        payload['file_path'] = str(Path(arr_path))
    return payload


# =============================================================================
# 1. Project & Workspace
# =============================================================================

def ensure_default_project(storage_root: str) -> str:
    try:
        root = Path(storage_root).expanduser().resolve()
        root.mkdir(parents=True, exist_ok=True)
        existing = _discover_projects(root)
        if existing:
            return _ok({
                'created': False,
                'project': existing[0],
                'projects': existing,
            })

        ws = ProjectWorkspace.create(root, '我的第一份工程')
        ws.new_folder('第一乐章')
        ws.new_folder('节奏')

        sample_map = [
            ('第一乐章/像素冒险.jianpu', 'chiptune_ornaments.jianpu'),
            ('第一乐章/荒.jianpu', 'huang.jianpu'),
            ('第一乐章/月光.jianpu', 'yueguang.jianpu'),
        ]
        for rel_dst, sample_name in sample_map:
            sample_file = _samples_dir() / sample_name
            if sample_file.is_file():
                ws.new_score(rel_dst, sample_file.read_text(encoding='utf-8'))

        sample_drum_pattern('原声鼓', 'acoustic').save(ws.root / '节奏' / '原声鼓.drum')
        sample_drum_pattern('电子鼓', 'electronic').save(ws.root / '节奏' / '电子鼓.drum')
        sample_drum_pattern('像素鼓', 'gameboy').save(ws.root / '节奏' / '像素鼓.drum')

        arr = Arrangement(
            title='合奏示例',
            bpm=132,
            tracks=[
                Track(
                    name='像素主旋律',
                    kind='melody',
                    instrument='gameboy',
                    clips=[Clip(source='第一乐章/像素冒险.jianpu', start_beat=0.0)],
                ),
                Track(
                    name='像素鼓点',
                    kind='drum',
                    instrument='piano',
                    clips=[
                        Clip(source='节奏/像素鼓.drum', start_beat=0.0),
                        Clip(source='节奏/像素鼓.drum', start_beat=8.0),
                    ],
                ),
            ],
        )
        arr.save(ws.root / '合奏示例.mtrack')

        projects = _discover_projects(root)
        return _ok({
            'created': True,
            'project': projects[0],
            'projects': projects,
        })
    except Exception as exc:
        return _err(exc)


def list_projects(storage_root: str) -> str:
    try:
        root = Path(storage_root).expanduser().resolve()
        root.mkdir(parents=True, exist_ok=True)
        return _ok({'projects': _discover_projects(root)})
    except Exception as exc:
        return _err(exc)


def create_project(storage_root: str, name: str) -> str:
    try:
        root = Path(storage_root).expanduser().resolve()
        root.mkdir(parents=True, exist_ok=True)
        ws = ProjectWorkspace.create(root, name)
        return _ok({
            'name': ws.name,
            'path': str(ws.root),
            'doc_count': 0,
        })
    except Exception as exc:
        return _err(exc)


def configure_sync_home(root: str) -> str:
    """Keep journals, history and the outbox in Android's no-backup directory."""
    import os
    try:
        location = Path(root)
        if not location.is_absolute():
            raise ValueError("需要本机同步记录的绝对路径")
        os.environ["MELODY_SYNC_HOME"] = str(location.resolve())
        return _ok({})
    except Exception as exc:
        return _err(exc)


def project_sync_command(root: str, action: str, options_json: str = "{}") -> str:
    try:
        from .project_sync import sync_command
        options = json.loads(options_json)
        if not isinstance(options, dict):
            raise ValueError("同步操作参数必须是对象")
        return _ok(sync_command(root, action, **options))
    except Exception as exc:
        return _err(exc)


def inspect_project_bundle(path: str) -> str:
    from .project_bundle import inspect_bundle
    try:
        return _ok(inspect_bundle(Path(path)))
    except Exception as exc:
        return _err(exc)


def export_project_bundle(root: str, output: str, include_attachments: bool = False) -> str:
    from .project_bundle import pack_project, inspect_bundle, list_attachments
    try:
        optional = list_attachments(Path(root))
        archive = pack_project(Path(root), Path(output), {'attachments': optional if include_attachments else []})
        info = inspect_bundle(archive)
        if optional and not include_attachments:
            info['excluded_attachments'] = optional
        return _ok(info)
    except Exception as exc:
        return _err(exc)


def import_project_bundle(path: str, destination: str) -> str:
    from .project_bundle import import_project_copy
    try:
        folder = import_project_copy(Path(path), Path(destination))
        ws = ProjectWorkspace(folder)
        return _ok({'name': ws.name, 'path': str(ws.root), 'doc_count': len(ws.list_assets())})
    except Exception as exc:
        return _err(exc)


def list_project_tree(project_root: str) -> str:
    try:
        ws = ProjectWorkspace(Path(project_root))
        items = []
        for folder in ws.list_dirs():
            rel = folder.relative_to(ws.root).as_posix()
            parent = folder.parent.relative_to(ws.root).as_posix() if folder.parent != ws.root else ''
            items.append({
                'relative_path': rel,
                'name': folder.name,
                'kind': 'folder',
                'parent_path': parent,
                'depth': len(folder.relative_to(ws.root).parts) - 1,
                'full_path': str(folder),
            })
        for asset in ws.list_assets():
            rel = asset.relative_to(ws.root).as_posix()
            parent = asset.parent.relative_to(ws.root).as_posix() if asset.parent != ws.root else ''
            items.append({
                'relative_path': rel,
                'name': asset.name,
                'kind': _doc_kind(asset),
                'parent_path': parent,
                'depth': len(asset.relative_to(ws.root).parts) - 1,
                'full_path': str(asset),
            })
        # Sort hierarchically: by parent path, folders before files, then name
        items.sort(key=lambda x: (x['parent_path'].casefold(), 0 if x['kind'] == 'folder' else 1, x['name'].casefold()))
        return _ok({
            'project_name': ws.name,
            'project_root': str(ws.root),
            'items': items,
        })
    except Exception as exc:
        return _err(exc)


def create_document(project_root: str, relative_path: str, kind: str) -> str:
    try:
        kind = str(kind).strip().lower()
        if kind not in ('jianpu', 'drum', 'mtrack', 'staff'):
            raise WorkspaceError(f'不支持的文档类型：{kind}')
        rel = str(relative_path).strip().replace('\\', '/')
        if not rel.lower().endswith('.' + kind):
            rel = f'{rel}.{kind}'
        ws = ProjectWorkspace(Path(project_root))
        if kind == 'jianpu':
            stem = Path(rel).stem
            created = ws.new_score(rel, blank_score_text(stem))
        else:
            created = ws.new_asset(rel, kind)
        return _ok({
            'relative_path': created.relative_to(ws.root).as_posix(),
            'name': created.name,
            'kind': kind,
            'full_path': str(created),
        })
    except Exception as exc:
        return _err(exc)


def create_folder(project_root: str, relative_path: str) -> str:
    try:
        ws = ProjectWorkspace(Path(project_root))
        created = ws.new_folder(relative_path)
        return _ok({
            'relative_path': created.relative_to(ws.root).as_posix(),
            'name': created.name,
            'kind': 'folder',
            'full_path': str(created),
        })
    except Exception as exc:
        return _err(exc)


def rename_item(project_root: str, relative_path: str, new_name: str) -> str:
    try:
        ws = ProjectWorkspace(Path(project_root))
        old_rel = Path(relative_path).as_posix()
        renamed = ws.rename(relative_path, new_name)
        return _ok({
            'old_relative_path': old_rel,
            'relative_path': renamed.relative_to(ws.root).as_posix(),
            'name': renamed.name,
            'kind': _doc_kind(renamed),
            'full_path': str(renamed),
        })
    except Exception as exc:
        return _err(exc)


def delete_item(project_root: str, relative_path: str) -> str:
    try:
        ws = ProjectWorkspace(Path(project_root))
        deleted = ws.delete(relative_path)
        return _ok({
            'deleted_relative_path': Path(relative_path).as_posix(),
            'deleted_full_path': str(deleted),
        })
    except Exception as exc:
        return _err(exc)


def delete_project(project_root: str) -> str:
    try:
        ws = ProjectWorkspace(Path(project_root))
        deleted = ws.delete_project()
        return _ok({'deleted_path': str(deleted)})
    except Exception as exc:
        return _err(exc)


def list_trash(storage_root: str) -> str:
    try:
        return _ok({'items': list_trash_items(storage_root)})
    except Exception as exc:
        return _err(exc)


def restore_trash_item(storage_root: str, trash_name: str, target_project_root: str) -> str:
    try:
        result = restore_trash_entry(storage_root, trash_name, target_project_root or None)
        return _ok(result)
    except Exception as exc:
        return _err(exc)


def delete_trash_item(storage_root: str, trash_name: str) -> str:
    try:
        result = delete_trash_entry(storage_root, trash_name)
        return _ok(result)
    except Exception as exc:
        return _err(exc)


def empty_trash(storage_root: str) -> str:
    try:
        result = empty_trash_dir(storage_root)
        return _ok(result)
    except Exception as exc:
        return _err(exc)


def _check_import_sources(ws: ProjectWorkspace, arr: Arrangement) -> None:
    """A single document has no checksums, so reject ambiguous numbered copies."""
    for track in arr.tracks:
        for clip in track.clips:
            try:
                source = resolve_source(ws.root / 'import.mtrack', clip.source, ws.root)
                length = source_beats(source)
            except (ValueError, OSError) as exc:
                raise WorkspaceError(
                    f'音轨 {track.name} 缺少或无法读取素材 {clip.source}，请导入完整工程：{exc}'
                ) from exc
            end = length if clip.trim_end is None else clip.trim_end
            if clip.trim_start >= end or end > length + 1e-6:
                raise WorkspaceError(f'音轨 {track.name} 的裁剪超出素材 {clip.source}，请核对工程')
            prefix = source.stem + ' ('
            for other in source.parent.iterdir():
                if (other.suffix.lower() == source.suffix.lower()
                        and other.stem.startswith(prefix) and other.stem.endswith(')')
                        and other.stem[len(prefix):-1].isdigit() and other.is_file()
                        and (other.is_symlink() or other.read_bytes() != source.read_bytes())):
                    raise WorkspaceError(
                        f'音轨 {track.name} 有多个同名素材 {clip.source}，请导入完整工程以免错引'
                    )


def import_external_document(project_root: str, filename: str, content_text: str) -> str:
    try:
        ws = ProjectWorkspace(Path(project_root))
        raw_name = Path(str(filename or '').replace('\\', '/')).name.strip()
        ext = Path(raw_name).suffix.lower()
        if ext not in ('.jianpu', '.drum', '.mtrack', '.staff'):
            raise WorkspaceError('仅支持导入 .jianpu、.drum、.staff 或 .mtrack 文件')
        raw_stem = Path(raw_name).stem.strip()
        cleaned_stem = ''.join('_' if c in '/\\:*?"<>|' else c for c in raw_stem).strip('. ')
        if not cleaned_stem:
            cleaned_stem = '导入文档'
        cleaned_stem = validate_name(cleaned_stem[:100])

        text = str(content_text or '')
        if ext == '.jianpu':
            parse_text(text, strict=False)
            payload_to_write = text
        elif ext == '.staff':
            StaffScore.from_dict(json.loads(text))
            payload_to_write = text
        elif ext == '.drum':
            pattern = DrumPattern.from_dict(json.loads(text))
            payload_to_write = json.dumps(pattern.to_dict(), ensure_ascii=False, indent=2) + '\n'
        else:
            arr = Arrangement.from_dict(json.loads(text))
            _check_import_sources(ws, arr)
            payload_to_write = json.dumps(arr.to_dict(), ensure_ascii=False, indent=2) + '\n'

        candidate_name = f'{cleaned_stem}{ext}'
        dest = ws.resolve(candidate_name)
        warning = None
        if dest.exists() and dest.read_text(encoding='utf-8') != payload_to_write:
            warning = '同名文件内容不同，已另存副本。原编排仍引用原文件，请核对素材或导入完整工程。'
        elif ext == '.mtrack' and any(t.clips for t in arr.tracks):
            warning = '单文件导入使用本地同路径素材，请核对内容或导入完整工程。'
        counter = 1
        while dest.exists():
            candidate_name = f'{cleaned_stem} ({counter}){ext}'
            dest = ws.resolve(candidate_name)
            counter += 1

        with dest.open('x', encoding='utf-8') as f:
            f.write(payload_to_write)

        return _ok({
            'relative_path': dest.relative_to(ws.root).as_posix(),
            'name': dest.name,
            'kind': ext.lstrip('.'),
            'full_path': str(dest),
            'warning': warning,
        })
    except Exception as exc:
        return _err(exc)


# =============================================================================
# 2. Score (.jianpu)
# =============================================================================

def load_score(file_path: str) -> str:
    try:
        p = Path(file_path)
        text = p.read_text(encoding='utf-8')
        score = parse_text(text, strict=False)
        return _ok(_score_payload(score, text, file_path=str(p)))
    except Exception as exc:
        return _err(exc)


def save_score(file_path: str, source_text: str) -> str:
    try:
        score = parse_text(source_text, strict=False)
        p = Path(file_path)
        p.parent.mkdir(parents=True, exist_ok=True)
        atomic_write_text(p, source_text)
        return _ok(_score_payload(score, source_text, file_path=str(p)))
    except Exception as exc:
        return _err(exc)


def render_score_png(source_text: str, output_png: str, theme: str,
                     bars_per_row: int, width: int,
                     selected_bar: int, selected_note: int) -> str:
    try:
        score = parse_text(source_text, strict=False)
        theme_key = theme if theme in SCORE_THEMES else 'light'
        bpr = max(0, min(8, int(bars_per_row)))
        render_w = max(800, int(width))
        selected = (int(selected_bar), int(selected_note)) if int(selected_bar) > 0 and int(selected_note) > 0 else None
        im, raw_hitboxes = render_score(score, bars_per_row=bpr, selected=selected, width=render_w, theme=theme_key)
        out = Path(output_png)
        out.parent.mkdir(parents=True, exist_ok=True)
        im.save(out)
        hitboxes = [
            {
                'bar': int(bar_no),
                'index': int(note_no),
                'x0': round(float(bounds[0]), 2),
                'y0': round(float(bounds[1]), 2),
                'x1': round(float(bounds[2]), 2),
                'y1': round(float(bounds[3]), 2),
            }
            for bar_no, note_no, bounds in raw_hitboxes
        ]
        return _ok({
            'png_path': str(out),
            'width': int(im.width),
            'height': int(im.height),
            'hitboxes': hitboxes,
            'invalid_bars': _invalid_bars(score),
            'note_count': len(hitboxes),
        })
    except Exception as exc:
        return _err(exc)


def edit_score_note(source_text: str, bar: int, index: int, degree: int,
                    octave: int, beats: float, accidental: int, ornament: str) -> str:
    try:
        score = parse_text(source_text, strict=False)
        deg = int(degree)
        octv = 0 if deg == 0 else int(octave)
        acc = 0 if deg == 0 else int(accidental)
        orn = '' if deg == 0 else str(ornament or '')
        updated = update_note(
            score,
            int(bar),
            int(index),
            degree=deg,
            octave=octv,
            beats=float(beats),
            accidental=acc,
            ornament=orn,
        )
        new_text = text_from_score(updated)
        return _ok(_score_payload(updated, new_text))
    except Exception as exc:
        return _err(exc)


def insert_score_note(source_text: str, bar: int, index: int, degree: int,
                      octave: int, beats: float, accidental: int) -> str:
    try:
        score = parse_text(source_text, strict=False)
        s = deepcopy(score)
        target_bar = int(bar)
        target_index = int(index)
        deg = int(degree)
        octv = 0 if deg == 0 else int(octave)
        acc = 0 if deg == 0 else int(accidental)
        dur = float(beats)

        if deg not in range(8):
            raise ValueError('Degree must be 0..7')
        if not -3 <= octv <= 3:
            raise ValueError('Octave must be between -3 and +3')
        if dur not in DURATIONS:
            raise ValueError(f'Beats must be one of {DURATIONS}')
        if acc not in (-1, 0, 1):
            raise ValueError('Accidental must be -1, 0 or 1')

        if target_bar == -1:
            if s.measures and not s.measures[-1]:
                target_bar = len(s.measures)
            else:
                s.measures.append([])
                target_bar = len(s.measures)
        elif not 1 <= target_bar <= len(s.measures):
            raise IndexError(f'Measure {target_bar} out of range (1..{len(s.measures)})')

        bar_notes = s.measures[target_bar - 1]
        if target_index == -1:
            target_index = len(bar_notes) + 1
        elif not 1 <= target_index <= len(bar_notes) + 1:
            raise IndexError(f'Insert position {target_index} out of range')

        bar_notes.insert(target_index - 1, Note(degree=deg, octave=octv, beats=dur, accidental=acc))
        new_text = text_from_score(s)
        updated = parse_text(new_text, strict=False)
        payload = _score_payload(updated, new_text)
        payload['inserted_bar'] = target_bar
        payload['inserted_index'] = target_index
        return _ok(payload)
    except Exception as exc:
        return _err(exc)


def delete_score_note(source_text: str, bar: int, index: int) -> str:
    try:
        score = parse_text(source_text, strict=False)
        updated = delete_note(score, int(bar), int(index))
        new_text = text_from_score(updated)
        reparsed = parse_text(new_text, strict=False)
        return _ok(_score_payload(reparsed, new_text))
    except Exception as exc:
        return _err(exc)


def add_score_bar(source_text: str) -> str:
    try:
        score = parse_text(source_text, strict=False)
        s = deepcopy(score)
        # Convert any existing empty bar to a full-bar rest so bar count survives
        # text serialization/parsing cleanly.
        for i, bar in enumerate(s.measures):
            if not bar:
                s.measures[i] = [Note(0, beats=s.beats_per_bar, token='R')]
        s.measures.append([Note(0, beats=s.beats_per_bar, token='R')])
        new_text = text_from_score(s)
        updated = parse_text(new_text, strict=False)
        return _ok(_score_payload(updated, new_text))
    except Exception as exc:
        return _err(exc)


def reflow_score(source_text: str) -> str:
    try:
        score = parse_text(source_text, strict=False)
        reflowed = reflow_measures(score)
        new_text = text_from_score(reflowed)
        return _ok(_score_payload(reflowed, new_text))
    except Exception as exc:
        return _err(exc)


def smart_add_score_note(source_text: str, degree: int, octave: int,
                         beats: float, accidental: int) -> str:
    try:
        score = parse_text(source_text, strict=False)
        updated, bar_no, note_idx = smart_insert_note(
            score,
            degree=int(degree),
            beats=float(beats),
            octave=int(octave),
            accidental=int(accidental),
        )
        new_text = text_from_score(updated)
        payload = _score_payload(updated, new_text)
        payload['inserted_bar'] = bar_no
        payload['inserted_index'] = note_idx
        return _ok(payload)
    except Exception as exc:
        return _err(exc)


def toggle_score_slur(source_text: str, start_bar: int, start_note: int,
                      end_bar: int, end_note: int) -> str:
    try:
        score = parse_text(source_text, strict=False)
        sb, sn, eb, en = int(start_bar), int(start_note), int(end_bar), int(end_note)
        slurs = existing_slurs(score)
        if ((sb, sn), (eb, en)) in slurs:
            updated = clear_slur(score, sb, sn)
        else:
            updated = add_slur(score, sb, sn, eb, en)
        new_text = text_from_score(updated)
        reparsed = parse_text(new_text, strict=False)
        return _ok(_score_payload(reparsed, new_text))
    except Exception as exc:
        return _err(exc)


def remove_score_slur(source_text: str, bar: int, index: int) -> str:
    try:
        score = parse_text(source_text, strict=False)
        updated = clear_slur(score, int(bar), int(index))
        new_text = text_from_score(updated)
        reparsed = parse_text(new_text, strict=False)
        return _ok(_score_payload(reparsed, new_text))
    except Exception as exc:
        return _err(exc)


def update_score_meta(source_text: str, title: str, key: str, bpm: int,
                      numerator: int, denominator: int) -> str:
    try:
        score = parse_text(source_text, strict=False)
        s = deepcopy(score)
        clean_title = str(title).strip()
        if not clean_title:
            raise ValueError('乐谱标题不能为空')
        clean_key = str(key).strip()
        if clean_key.upper() not in KEYS:
            raise ValueError(f'不支持的调号：{clean_key}')
        bpm_val = int(bpm)
        if not 20 <= bpm_val <= 400:
            raise ValueError('BPM 必须在 20–400 之间')
        num_val = int(numerator)
        den_val = int(denominator)
        if num_val < 1 or den_val not in (1, 2, 4, 8, 16):
            raise ValueError('拍号无效（分母应为 1/2/4/8/16）')
        s.title = clean_title
        s.key = clean_key
        s.bpm = bpm_val
        s.numerator = num_val
        s.denominator = den_val
        new_text = text_from_score(s)
        reparsed = parse_text(new_text, strict=False)
        return _ok(_score_payload(reparsed, new_text))
    except Exception as exc:
        return _err(exc)


def set_score_key_change(source_text: str, bar: int, new_key: str) -> str:
    try:
        score = parse_text(source_text, strict=False)
        s = deepcopy(score)
        bar_no = int(bar)
        if not 1 <= bar_no <= len(s.measures):
            raise IndexError(f'Measure {bar_no} out of range (1..{len(s.measures)})')
        raw_key = str(new_key or '').strip()
        if not raw_key:
            s.key_changes.pop(bar_no, None)
        else:
            if raw_key.upper() not in KEYS:
                raise ValueError(f'不支持的调号：{raw_key}')
            normalized = raw_key[0].upper() + (raw_key[1].lower() if len(raw_key) > 1 else '')
            if bar_no == 1:
                s.key = normalized
                s.key_changes.pop(1, None)
            else:
                s.key_changes[bar_no] = normalized
        new_text = text_from_score(s)
        reparsed = parse_text(new_text, strict=False)
        return _ok(_score_payload(reparsed, new_text))
    except Exception as exc:
        return _err(exc)


def list_instruments() -> str:
    try:
        return _ok({
            'instruments': [
                {
                    'id': key,
                    'name': INSTRUMENT_LABELS.get(key, key),
                    'gm_program': prog,
                }
                for key, prog in INSTRUMENTS.items()
            ],
            'drum_kits': [
                {'id': kit, 'name': KIT_LABELS.get(kit, kit)}
                for kit in DRUM_KITS
            ],
            'drum_voices': [
                {'id': voice, 'name': DRUM_LABELS.get(voice, voice), 'midi_note': note}
                for voice, note in DRUM_VOICES.items()
            ],
            'ornaments': list(ORNAMENTS),
        })
    except Exception as exc:
        return _err(exc)


# =============================================================================
# 3. Drum (.drum)
# =============================================================================

def load_drum(file_path: str) -> str:
    try:
        p = Path(file_path)
        pattern = DrumPattern.load(p)
        return _ok(_drum_payload(pattern, file_path=str(p)))
    except Exception as exc:
        return _err(exc)


def save_drum(file_path: str, drum_json: str) -> str:
    try:
        pattern = DrumPattern.from_dict(json.loads(drum_json))
        saved = pattern.save(file_path)
        return _ok(_drum_payload(pattern, file_path=str(saved)))
    except Exception as exc:
        return _err(exc)


def toggle_drum_step(drum_json: str, track_id: str, step: int) -> str:
    try:
        pattern = DrumPattern.from_dict(json.loads(drum_json))
        pattern.toggle(str(track_id), int(step))
        return _ok(_drum_payload(pattern))
    except Exception as exc:
        return _err(exc)


def add_drum_track(drum_json: str, sound: str) -> str:
    try:
        pattern = DrumPattern.from_dict(json.loads(drum_json))
        added = pattern.add_track(str(sound))
        payload = _drum_payload(pattern)
        payload['added_track'] = {'id': added.id, 'name': added.name, 'sound': added.sound}
        return _ok(payload)
    except Exception as exc:
        return _err(exc)


def rename_drum_track(drum_json: str, track_id: str, name: str) -> str:
    try:
        pattern = DrumPattern.from_dict(json.loads(drum_json))
        pattern.rename_track(str(track_id), str(name))
        return _ok(_drum_payload(pattern))
    except Exception as exc:
        return _err(exc)


def set_drum_track_sound(drum_json: str, track_id: str, sound: str) -> str:
    try:
        pattern = DrumPattern.from_dict(json.loads(drum_json))
        pattern.set_track_sound(str(track_id), str(sound))
        return _ok(_drum_payload(pattern))
    except Exception as exc:
        return _err(exc)


def remove_drum_track(drum_json: str, track_id: str) -> str:
    try:
        pattern = DrumPattern.from_dict(json.loads(drum_json))
        pattern.remove_track(str(track_id))
        return _ok(_drum_payload(pattern))
    except Exception as exc:
        return _err(exc)


def update_drum_meta(drum_json: str, title: str, bpm: int, bars: int, kit: str) -> str:
    try:
        pattern = DrumPattern.from_dict(json.loads(drum_json))
        pattern.title = str(title).strip()
        pattern.bpm = int(bpm)
        pattern.kit = str(kit)
        pattern.resize_bars(int(bars))
        pattern.validate()
        return _ok(_drum_payload(pattern))
    except Exception as exc:
        return _err(exc)


# =============================================================================
# 4. Multitrack (.mtrack)
# =============================================================================

def load_arrangement(file_path: str) -> str:
    try:
        p = Path(file_path)
        arr = Arrangement.load(p)
        return _ok(_arrangement_payload(arr, arr_path=str(p)))
    except Exception as exc:
        return _err(exc)


def save_arrangement(file_path: str, arr_json: str) -> str:
    try:
        arr = _parse_arrangement_json(arr_json)
        saved = arr.save(file_path)
        return _ok(_arrangement_payload(arr, arr_path=str(saved)))
    except Exception as exc:
        return _err(exc)


def add_arrangement_clip(arr_json: str, arr_path: str, source_rel_path: str,
                         track_index: int, start_beat: float) -> str:
    try:
        arr = _parse_arrangement_json(arr_json)
        root = find_project_root(arr_path)
        raw_src = Path(source_rel_path)
        source_abs = raw_src if raw_src.is_absolute() else (root / raw_src)
        idx = None if int(track_index) < 0 else int(track_index)
        used_index = add_clip(arr, arr_path, source_abs, track_index=idx, start_beat=float(start_beat))
        payload = _arrangement_payload(arr, arr_path=arr_path)
        payload['track_index'] = used_index
        return _ok(payload)
    except Exception as exc:
        return _err(exc)


def update_arrangement_track(arr_json: str, track_index: int, name: str,
                             instrument: str, muted: bool, solo: bool) -> str:
    try:
        arr = _parse_arrangement_json(arr_json)
        ti = int(track_index)
        if not 0 <= ti < len(arr.tracks):
            raise IndexError(f'Track index {ti} out of range')
        track = arr.tracks[ti]
        track.name = str(name).strip()
        if track.kind == 'melody' and instrument:
            track.instrument = str(instrument)
        track.muted = bool(muted)
        track.solo = bool(solo)
        arr.validate()
        return _ok(_arrangement_payload(arr))
    except Exception as exc:
        return _err(exc)


def move_arrangement_track(arr_json: str, track_index: int, delta: int) -> str:
    try:
        arr = _parse_arrangement_json(arr_json)
        arr.move_track(int(track_index), int(delta))
        arr.validate()
        return _ok(_arrangement_payload(arr))
    except Exception as exc:
        return _err(exc)


def delete_arrangement_track(arr_json: str, track_index: int) -> str:
    try:
        arr = _parse_arrangement_json(arr_json)
        ti = int(track_index)
        if not 0 <= ti < len(arr.tracks):
            raise IndexError(f'Track index {ti} out of range')
        del arr.tracks[ti]
        arr.validate()
        return _ok(_arrangement_payload(arr))
    except Exception as exc:
        return _err(exc)


def edit_arrangement_clip(arr_json: str, track_index: int, clip_index: int,
                          start_beat: float, trim_start: float, trim_end: float,
                          reversed_flag: bool, gain: float) -> str:
    try:
        arr = _parse_arrangement_json(arr_json)
        ti, ci = int(track_index), int(clip_index)
        if not 0 <= ti < len(arr.tracks):
            raise IndexError(f'Track index {ti} out of range')
        clips = arr.tracks[ti].clips
        if not 0 <= ci < len(clips):
            raise IndexError(f'Clip index {ci} out of range')
        clip = clips[ci]
        clip.start_beat = float(start_beat)
        clip.trim_start = float(trim_start)
        clip.trim_end = None if float(trim_end) < 0 else float(trim_end)
        clip.reversed = bool(reversed_flag)
        clip.gain = float(gain)
        arr.validate()
        return _ok(_arrangement_payload(arr))
    except Exception as exc:
        return _err(exc)


def split_arrangement_clip(arr_json: str, arr_path: str, track_index: int,
                           clip_index: int, position_beat: float) -> str:
    try:
        arr = _parse_arrangement_json(arr_json)
        ti, ci = int(track_index), int(clip_index)
        if not 0 <= ti < len(arr.tracks):
            raise IndexError(f'Track index {ti} out of range')
        clips = arr.tracks[ti].clips
        if not 0 <= ci < len(clips):
            raise IndexError(f'Clip index {ci} out of range')
        clip = clips[ci]
        src = resolve_source(arr_path, clip.source)
        src_len = source_beats(src)
        left, right = split_clip(clip, float(position_beat), src_len)
        clips[ci:ci + 1] = [left, right]
        arr.validate()
        return _ok(_arrangement_payload(arr, arr_path=arr_path))
    except Exception as exc:
        return _err(exc)


def delete_arrangement_clip(arr_json: str, track_index: int, clip_index: int) -> str:
    try:
        arr = _parse_arrangement_json(arr_json)
        ti, ci = int(track_index), int(clip_index)
        if not 0 <= ti < len(arr.tracks):
            raise IndexError(f'Track index {ti} out of range')
        clips = arr.tracks[ti].clips
        if not 0 <= ci < len(clips):
            raise IndexError(f'Clip index {ci} out of range')
        del clips[ci]
        arr.validate()
        return _ok(_arrangement_payload(arr))
    except Exception as exc:
        return _err(exc)


# =============================================================================
# 5. Preview, Export & Live Piano
# =============================================================================

def render_preview_wav(kind: str, payload: str, file_path: str,
                       instrument: str, speed: float, output_wav: str) -> str:
    try:
        doc_kind = str(kind).strip().lower()
        inst = str(instrument or 'piano')
        spd = float(speed)
        if doc_kind == 'jianpu':
            data = parse_text(payload, strict=True)
        elif doc_kind == 'staff':
            data = StaffScore.from_dict(json.loads(payload))
        elif doc_kind == 'drum':
            data = DrumPattern.from_dict(json.loads(payload))
        elif doc_kind == 'mtrack':
            data = _parse_arrangement_json(payload)
        else:
            raise ValueError(f'不支持的试听类型：{kind}')

        out_str = render_preview(doc_kind, data, file_path or None, inst, spd, output_wav)
        out_path = Path(out_str)
        with wave.open(str(out_path), 'rb') as wf:
            frames = wf.getnframes()
            sr = wf.getframerate()
            duration_sec = round(frames / float(sr), 4) if sr else 0.0
        return _ok({
            'wav_path': str(out_path),
            'duration_sec': duration_sec,
            'sample_rate': sr,
            'size_bytes': out_path.stat().st_size,
        })
    except Exception as exc:
        return _err(exc)


def export_document(kind: str, payload: str, file_path: str,
                    instrument: str, output_path: str, bars_per_row: int) -> str:
    try:
        doc_kind = str(kind).strip().lower()
        out = Path(output_path)
        ext = out.suffix.lower()
        inst = str(instrument or 'piano')

        if doc_kind in ('jianpu', 'staff'):
            score = (StaffScore.from_dict(json.loads(payload)) if doc_kind == 'staff'
                     else parse_text(payload, strict=True))
            if ext == '.wav':
                written = export_audio(score, out, instrument=inst)
            elif ext == '.mid':
                written = export_midi(score, out, instrument=inst)
            elif ext == '.png':
                bpr = max(0, min(8, int(bars_per_row)))
                written = (export_staff_png(score, out, bars_per_row=bpr) if doc_kind == 'staff'
                           else export_png(score, out, bars_per_row=bpr, theme='light'))
            else:
                raise ValueError(f'乐谱导出仅支持 .wav / .mid / .png，收到：{ext}')
        elif doc_kind == 'drum':
            pattern = DrumPattern.from_dict(json.loads(payload))
            if ext == '.wav':
                written = export_drum_audio(pattern, out)
            elif ext == '.mid':
                written = export_drum_midi(pattern, out)
            else:
                raise ValueError(f'鼓点导出仅支持 .wav / .mid，收到：{ext}')
        elif doc_kind == 'mtrack':
            if not file_path or not Path(file_path).is_file():
                raise ValueError('多轨工程需要先保存为 .mtrack 文件才能导出')
            arr = _parse_arrangement_json(payload)
            if ext == '.wav':
                written = export_arrangement_audio(arr, file_path, out)
            elif ext == '.mid':
                written = export_arrangement_midi(arr, file_path, out)
            else:
                raise ValueError(f'多轨工程导出仅支持 .wav / .mid，收到：{ext}')
        else:
            raise ValueError(f'不支持的导出类型：{kind}')

        return _ok({
            'output_path': str(written),
            'format': ext.lstrip('.'),
            'size_bytes': written.stat().st_size,
        })
    except Exception as exc:
        return _err(exc)


def render_single_note_pcm(pitch: int, instrument: str, duration: float) -> bytes:
    """Return raw 16-bit mono PCM bytes at 22050 Hz for low-latency AudioTrack."""
    midi_pitch = max(0, min(127, int(pitch)))
    inst = str(instrument) if str(instrument) in INSTRUMENTS else 'piano'
    dur = max(0.03, min(5.0, float(duration)))
    samples = _tone(midi_pitch, dur, inst, SAMPLE_RATE)
    return float_to_pcm16_bytes(samples)


def render_drum_hit_pcm(sound: str, kit: str) -> bytes:
    """Return raw 16-bit mono PCM bytes at 22050 Hz for one-shot drum preview."""
    voice = str(sound) if str(sound) in DRUM_VOICES else 'kick'
    kit_name = str(kit) if str(kit) in DRUM_KITS else 'acoustic'
    samples = render_drum_hit(voice, kit_name, sr=SAMPLE_RATE)
    return float_to_pcm16_bytes(samples)


# =============================================================================
# 6. Recording (PerformanceSession)
# =============================================================================

def _get_session(session_id: str) -> PerformanceSession:
    session = _RECORDING_SESSIONS.get(str(session_id))
    if session is None:
        raise ValueError(f'找不到录音会话：{session_id}')
    return session


def _start_session(session_id: str, score: Score | StaffScore, quantum: float) -> str:
    sid = str(session_id).strip()
    if not sid:
        raise ValueError('session_id 不能为空')
    session = PerformanceSession(score, quantum=float(quantum))
    if isinstance(score, StaffScore):
        # Check the layout and quantization grid before replacing a previous take.
        append_recording(session)
    with _RECORDING_LOCK:
        if len(_RECORDING_SESSIONS) >= _MAX_RECORDING_SESSIONS and sid not in _RECORDING_SESSIONS:
            oldest = next(iter(_RECORDING_SESSIONS))
            del _RECORDING_SESSIONS[oldest]
        _RECORDING_SESSIONS[sid] = session
    return _ok({
        'session_id': sid,
        'source_text': text_from_score(score) if isinstance(score, Score) else '',
        'note_count': 0,
        'quantum': session.quantum,
    })


def start_recording(session_id: str, source_text: str, quantum: float = 0.5) -> str:
    try:
        return _start_session(session_id, parse_text(source_text, strict=False), quantum)
    except Exception as exc:
        return _err(exc)


def start_staff_recording(session_id: str, staff_json: str, quantum: float = 0.5) -> str:
    try:
        return _start_session(session_id, StaffScore.from_dict(json.loads(staff_json)), quantum)
    except Exception as exc:
        return _err(exc)


def finish_staff_recording(session_id: str) -> str:
    try:
        with _RECORDING_LOCK:
            session = _get_session(session_id)
            session.finish()
            return _ok(staff_payload(append_recording(session), note_count=len(session.notes)))
    except Exception as exc:
        return _err(exc)


def record_note_on(session_id: str, pitch: int, velocity: int, source: str) -> str:
    try:
        with _RECORDING_LOCK:
            session = _get_session(session_id)
            accepted = session.note_on(int(pitch), int(velocity), source=str(source or 'touch'))
            projected = None if isinstance(session.base, StaffScore) else session.notation(include_active=True)
            note_count = len(session.all_notes(include_active=True))
        return _ok({
            'session_id': str(session_id),
            'accepted': accepted,
            'source_text': text_from_score(projected) if projected is not None else '',
            'note_count': note_count,
        })
    except Exception as exc:
        return _err(exc)


def record_note_off(session_id: str, pitch: int, source: str) -> str:
    try:
        with _RECORDING_LOCK:
            session = _get_session(session_id)
            accepted = session.note_off(int(pitch), source=str(source or 'touch'))
            projected = None if isinstance(session.base, StaffScore) else session.notation(include_active=True)
            note_count = len(session.all_notes(include_active=True))
        return _ok({
            'session_id': str(session_id),
            'accepted': accepted,
            'source_text': text_from_score(projected) if projected is not None else '',
            'note_count': note_count,
        })
    except Exception as exc:
        return _err(exc)


def finish_recording(session_id: str) -> str:
    try:
        with _RECORDING_LOCK:
            session = _get_session(session_id)
            session.finish()
            projected = session.notation(include_active=False)
            note_count = len(session.all_notes(include_active=False))
        new_text = text_from_score(projected)
        return _ok({
            'session_id': str(session_id),
            'source_text': new_text,
            'note_count': note_count,
            'score': _score_payload(projected, new_text),
        })
    except Exception as exc:
        return _err(exc)


def export_recorded_midi(session_id: str, instrument: str, output_mid: str) -> str:
    try:
        with _RECORDING_LOCK:
            session = _get_session(session_id)
            written = session.export_midi(output_mid, instrument=str(instrument or 'piano'))
            note_count = len(session.all_notes(include_active=False))
        return _ok({
            'session_id': str(session_id),
            'output_path': str(written),
            'note_count': note_count,
            'size_bytes': written.stat().st_size,
        })
    except Exception as exc:
        return _err(exc)


# =============================================================================
# 8. Audio-to-Score (听音识谱 / On-Device Pitch Tracking)
# =============================================================================

def transcribe_audio_to_jianpu(wav_path: str, title: str, key: str, bpm: int,
                               numerator: int, denominator: int, quantum: float = 0.5) -> str:
    try:
        result = transcribe_wav_to_jianpu(
            wav_path,
            title=str(title or '听音识谱草稿'),
            key=str(key or 'C'),
            bpm=int(bpm),
            numerator=int(numerator),
            denominator=int(denominator),
            quantum=float(quantum),
        )
        return _ok(result)
    except Exception as exc:
        return _err(exc)


# =============================================================================
# 9. Vision OMR (图片识谱 / Zero-Dep OpenAI-Compatible Chat Completions)
# =============================================================================

def transcribe_image_to_jianpu(image_path: str, api_key: str, base_url: str, model: str) -> str:
    try:
        score, uncertainty = transcribe_image(
            image_path,
            api_key=str(api_key or ''),
            base_url=str(base_url or '') or None,
            model=str(model or '') or None,
        )
        source_text = text_from_score(score)
        note_count = sum(len(bar) for bar in score.measures)
        return _ok({
            'source_text': source_text,
            'title': score.title,
            'key': score.key,
            'bpm': score.bpm,
            'numerator': score.numerator,
            'denominator': score.denominator,
            'note_count': note_count,
            'bar_count': len(score.measures),
            'uncertainty': uncertainty,
            'invalid_bars': _invalid_bars(score),
        })
    except Exception as exc:
        return _err(exc)


# =============================================================================
# 7. Harmony & Help
# =============================================================================

def list_harmony_topics() -> str:
    try:
        return _ok({
            'topics': [
                {'id': key, 'title': title}
                for key, title in harmony.TOPICS.items()
            ],
        })
    except Exception as exc:
        return _err(exc)


def read_harmony_guide(topic: str) -> str:
    try:
        key = str(topic)
        content = harmony.read_topic(key)
        return _ok({
            'topic': key,
            'title': harmony.TOPICS[key],
            'content': content,
        })
    except Exception as exc:
        return _err(exc)

# =============================================================================
# Staff notation. Rendering and edits use the same zero-based event coordinates.
# =============================================================================

def load_staff(file_path: str) -> str:
    try:
        return _ok(staff_payload(StaffScore.load(file_path), file_path))
    except Exception as exc:
        return _err(exc)


def save_staff(file_path: str, staff_json: str) -> str:
    try:
        if Path(file_path).suffix.lower() != '.staff':
            raise ValueError('五线谱必须保存为 .staff')
        score = StaffScore.from_dict(json.loads(staff_json))
        score.save(file_path)
        return _ok(staff_payload(score, file_path))
    except Exception as exc:
        return _err(exc)


def edit_staff(staff_json: str, operation_json: str) -> str:
    try:
        score = StaffScore.from_dict(json.loads(staff_json))
        return _ok(staff_payload(apply_edit(score, json.loads(operation_json))))
    except Exception as exc:
        return _err(exc)


def convert_to_staff(source_text: str) -> str:
    try:
        score = parse_text(source_text, strict=False)
        return _ok(staff_payload(jianpu_to_staff(score)))
    except Exception as exc:
        return _err(exc)


def render_staff_preview(staff_json: str, output_png: str, theme: str,
                         bars_per_row: int, width: int) -> str:
    try:
        score = StaffScore.from_dict(json.loads(staff_json))
        return _ok(staff_preview(score, output_png, theme, bars_per_row, width))
    except Exception as exc:
        return _err(exc)
