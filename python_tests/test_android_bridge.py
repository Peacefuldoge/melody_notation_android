"""Comprehensive pytest suite for Melody Notation Android Python core & bridge."""
from __future__ import annotations

import json
from pathlib import Path
import struct
import time
import wave

import numpy as np
from PIL import Image
import pytest

import melody_notation.android_bridge as bridge
from melody_notation.core import parse_text
from melody_notation.drums import DRUM_KITS, DRUM_VOICES
from melody_notation.midi import INSTRUMENTS
from melody_notation.smf import MidiNote, MidiTrack, SimpleMidiFile


def _parse_ok(raw: str) -> dict:
    obj = json.loads(raw)
    assert obj["ok"] is True, f"Expected ok=True, got error: {obj.get('error')}"
    return obj["data"]


def _parse_err(raw: str) -> str:
    obj = json.loads(raw)
    assert obj["ok"] is False, f"Expected ok=False, got data: {obj.get('data')}"
    assert isinstance(obj["error"], str) and obj["error"]
    return obj["error"]


def _parse_smf_chunks(data: bytes) -> tuple[int, int, int, list[bytes]]:
    """Minimal pure-Python SMF parser for validating generated MIDI files."""
    assert data[:4] == b"MThd"
    header_len, fmt, ntracks, division = struct.unpack(">IHHH", data[4:14])
    assert header_len == 6
    offset = 14
    tracks = []
    while offset < len(data):
        assert data[offset : offset + 4] == b"MTrk"
        length = struct.unpack(">I", data[offset + 4 : offset + 8])[0]
        payload = data[offset + 8 : offset + 8 + length]
        assert len(payload) == length
        assert payload.endswith(b"\xff\x2f\x00")
        tracks.append(payload)
        offset += 8 + length
    assert len(tracks) == ntracks
    return fmt, ntracks, division, tracks


def _check_wav(wav_path: Path, expect_nonzero: bool = True) -> tuple[int, int, int, np.ndarray]:
    assert wav_path.is_file()
    with wave.open(str(wav_path), "rb") as wf:
        nchannels = wf.getnchannels()
        sampwidth = wf.getsampwidth()
        framerate = wf.getframerate()
        nframes = wf.getnframes()
        raw = wf.readframes(nframes)
    assert nchannels == 1
    assert sampwidth == 2
    assert framerate == 22050
    assert nframes > 0
    pcm = np.frombuffer(raw, dtype="<i2")
    if expect_nonzero:
        assert int(np.max(np.abs(pcm))) > 100
    return nchannels, sampwidth, framerate, pcm


# =============================================================================
# 1. Pure-Python SMF & WAV I/O Tests
# =============================================================================

def test_smf_polyphony_tempo_and_drum_channel(tmp_path: Path):
    smf = SimpleMidiFile(initial_tempo=120.0)
    melody = MidiTrack(program=24, is_drum=False, name="Guitar")
    # Simultaneous C-major chord
    for pitch in (60, 64, 67):
        melody.notes.append(MidiNote(velocity=100, pitch=pitch, start=0.0, end=0.5))
    # Immediately re-triggered note at identical timestamp
    melody.notes.append(MidiNote(velocity=90, pitch=60, start=0.5, end=1.0))

    drums = MidiTrack(program=0, is_drum=True, name="Drums")
    drums.notes.append(MidiNote(velocity=110, pitch=36, start=0.0, end=0.1))
    drums.notes.append(MidiNote(velocity=96, pitch=38, start=0.5, end=0.6))
    drums.notes.append(MidiNote(velocity=96, pitch=42, start=0.25, end=0.35))

    smf.instruments.extend([melody, drums])
    mid_path = smf.write(tmp_path / "poly.mid")
    raw = mid_path.read_bytes()

    fmt, ntracks, division, tracks = _parse_smf_chunks(raw)
    assert fmt == 1
    assert ntracks == 3  # tempo track + melody + drums
    assert division == 480
    # Tempo 120 BPM => 500,000 us = 0x07A120
    assert b"\xff\x51\x03\x07\xa1\x20" in tracks[0]
    # Program change 24 on channel 0
    assert bytes((0xC0, 24)) in tracks[1]
    # Polyphonic chord notes on channel 0
    assert bytes((0x90, 60, 100)) in tracks[1]
    assert bytes((0x90, 64, 100)) in tracks[1]
    assert bytes((0x90, 67, 100)) in tracks[1]
    # Percussion notes on channel 10 (index 9 => 0x99)
    assert bytes((0x99, 36, 110)) in tracks[2]
    assert bytes((0x99, 38, 96)) in tracks[2]
    assert bytes((0x99, 42, 96)) in tracks[2]


# =============================================================================
# 2. Project & Workspace Bridge Tests
# =============================================================================

def test_workspace_lifecycle_rename_and_soft_trash(tmp_path: Path):
    storage = tmp_path / "storage"

    # First call seeds default project with .jianpu, .drum, .mtrack
    seeded = _parse_ok(bridge.ensure_default_project(str(storage)))
    assert seeded["created"] is True
    default_proj = Path(seeded["project"]["path"])
    assert default_proj.is_dir()

    # Second call is idempotent
    seeded2 = _parse_ok(bridge.ensure_default_project(str(storage)))
    assert seeded2["created"] is False

    # Tree contains folders, jianpu, drum, mtrack
    tree = _parse_ok(bridge.list_project_tree(str(default_proj)))
    kinds = {item["kind"] for item in tree["items"]}
    assert {"folder", "jianpu", "drum", "mtrack"}.issubset(kinds)

    # Create a second project
    created = _parse_ok(bridge.create_project(str(storage), "测试工程"))
    proj2 = Path(created["path"])
    assert proj2.is_dir()

    listed = _parse_ok(bridge.list_projects(str(storage)))
    assert len(listed["projects"]) == 2

    # Create folder + 3 document types
    folder = _parse_ok(bridge.create_folder(str(proj2), "草稿"))
    assert folder["kind"] == "folder"

    score_doc = _parse_ok(bridge.create_document(str(proj2), "草稿/旋律A", "jianpu"))
    assert score_doc["relative_path"] == "草稿/旋律A.jianpu"
    drum_doc = _parse_ok(bridge.create_document(str(proj2), "节奏A.drum", "drum"))
    assert drum_doc["kind"] == "drum"
    arr_doc = _parse_ok(bridge.create_document(str(proj2), "合奏A", "mtrack"))
    assert arr_doc["relative_path"] == "合奏A.mtrack"

    # Add score & drum clips to arrangement, save, then rename the score and verify .mtrack reference updates!
    arr_loaded = _parse_ok(bridge.load_arrangement(arr_doc["full_path"]))
    arr_added = _parse_ok(bridge.add_arrangement_clip(
        arr_loaded["arr_json"], arr_doc["full_path"], score_doc["relative_path"], -1, 0.0
    ))
    _parse_ok(bridge.save_arrangement(arr_doc["full_path"], arr_added["arr_json"]))

    renamed = _parse_ok(bridge.rename_item(str(proj2), "草稿/旋律A.jianpu", "旋律B"))
    assert renamed["relative_path"] == "草稿/旋律B.jianpu"

    arr_after_rename = _parse_ok(bridge.load_arrangement(arr_doc["full_path"]))
    assert arr_after_rename["tracks"][0]["clips"][0]["source"] == "草稿/旋律B.jianpu"

    # Soft-trash delete_item moves file to storage/.trash/<ts>_<name>
    _parse_ok(bridge.delete_item(str(proj2), "节奏A.drum"))
    assert not Path(drum_doc["full_path"]).exists()
    trash_dir = storage / ".trash"
    assert trash_dir.is_dir()
    assert any(p.name.endswith("_节奏A.drum") for p in trash_dir.iterdir())

    # Soft-trash delete_project moves entire project to storage/.trash
    _parse_ok(bridge.delete_project(str(proj2)))
    assert not proj2.exists()
    assert any(p.name.endswith("_测试工程") for p in trash_dir.iterdir())

    # Path traversal rejected
    _parse_err(bridge.delete_item(str(default_proj), "../outside.jianpu"))


# =============================================================================
# 3. Score (.jianpu) Bridge & PNG Hitbox Tests
# =============================================================================

def test_score_editing_slurs_meta_and_png_rendering(tmp_path: Path):
    score_file = tmp_path / "song.jianpu"
    initial_text = "title: 测试曲\nkey: C\ntime: 4/4\nbpm: 120\nnotes:\n| 1 2 3 4 |\n"
    saved = _parse_ok(bridge.save_score(str(score_file), initial_text))
    assert saved["note_count"] == 4
    assert saved["bar_count"] == 1
    assert saved["invalid_bars"] == []

    loaded = _parse_ok(bridge.load_score(str(score_file)))
    assert loaded["title"] == "测试曲"
    assert loaded["measures"][0][0]["midi_pitch"] == 60

    # Edit note (degree, octave, beats, accidental, ornament)
    edited = _parse_ok(bridge.edit_score_note(loaded["source_text"], 1, 2, 5, 1, 1.0, 1, "tr"))
    n2 = edited["measures"][0][1]
    assert n2["degree"] == 5 and n2["octave"] == 1 and n2["accidental"] == 1 and n2["ornament"] == "tr"
    assert n2["midi_pitch"] == 80  # G#5

    # Toggle slur ON then OFF, and remove_score_slur
    slurred = _parse_ok(bridge.toggle_score_slur(edited["source_text"], 1, 1, 1, 3))
    assert slurred["measures"][0][0]["slur_start"] is True
    assert slurred["measures"][0][2]["slur_end"] is True

    # Deleting a slur endpoint is rejected
    _parse_err(bridge.delete_score_note(slurred["source_text"], 1, 1))

    # Remove slur via remove_score_slur
    unslurred = _parse_ok(bridge.remove_score_slur(slurred["source_text"], 1, 2))
    assert unslurred["measures"][0][0]["slur_start"] is False
    assert unslurred["measures"][0][2]["slur_end"] is False

    # Toggle slur ON and toggle OFF with same endpoints
    slurred_again = _parse_ok(bridge.toggle_score_slur(unslurred["source_text"], 1, 1, 1, 2))
    assert slurred_again["measures"][0][0]["slur_start"] is True
    toggled_off = _parse_ok(bridge.toggle_score_slur(slurred_again["source_text"], 1, 1, 1, 2))
    assert toggled_off["measures"][0][0]["slur_start"] is False

    # Add a bar (becomes bar 2 with full-bar rest)
    with_bar = _parse_ok(bridge.add_score_bar(toggled_off["source_text"]))
    assert with_bar["bar_count"] == 2

    # Insert note at bar=-1 (creates bar 3) and index=-1 (appends)
    inserted = _parse_ok(bridge.insert_score_note(with_bar["source_text"], -1, -1, 6, 0, 0.5, 0))
    assert inserted["bar_count"] == 3
    assert inserted["inserted_bar"] == 3
    assert inserted["inserted_index"] == 1
    assert 3 in inserted["invalid_bars"]  # 0.5 beats != 4 beats

    # Delete that note
    after_del = _parse_ok(bridge.delete_score_note(inserted["source_text"], 3, 1))
    assert after_del["note_count"] == inserted["note_count"] - 1

    # Update score meta
    meta_upd = _parse_ok(bridge.update_score_meta(with_bar["source_text"], "新标题", "G", 96, 3, 4))
    assert meta_upd["title"] == "新标题"
    assert meta_upd["key"] == "G"
    assert meta_upd["bpm"] == 96
    assert meta_upd["numerator"] == 3 and meta_upd["denominator"] == 4

    # Render PNG across all 4 themes & verify hitboxes
    for theme in ("light", "dark", "beige", "olive"):
        png_out = tmp_path / f"score_{theme}.png"
        rendered = _parse_ok(bridge.render_score_png(
            with_bar["source_text"], str(png_out), theme, 2, 1000, 1, 1
        ))
        assert png_out.is_file()
        assert rendered["width"] >= 1000
        assert rendered["height"] > 200
        assert rendered["note_count"] == with_bar["note_count"]
        assert len(rendered["hitboxes"]) == with_bar["note_count"]
        hb = rendered["hitboxes"][0]
        assert hb["bar"] == 1 and hb["index"] == 1
        assert hb["x1"] > hb["x0"] and hb["y1"] > hb["y0"]
        with Image.open(png_out) as im:
            assert im.size == (rendered["width"], rendered["height"])

    # List instruments
    insts = _parse_ok(bridge.list_instruments())
    assert {i["id"] for i in insts["instruments"]} == set(INSTRUMENTS.keys())
    assert {k["id"] for k in insts["drum_kits"]} == set(DRUM_KITS)


# =============================================================================
# 4. Drum (.drum v1 & v2 Custom Tracks) Bridge Tests
# =============================================================================

def test_drum_v1_load_and_v2_custom_tracks(tmp_path: Path):
    # Legacy v1 .drum file compatibility
    v1_file = tmp_path / "legacy_v1.drum"
    v1_file.write_text(json.dumps({
        "format": "melody-drum",
        "version": 1,
        "title": "旧版鼓点",
        "bpm": 110,
        "bars": 1,
        "kit": "acoustic",
        "hits": {"kick": [0, 8], "snare": [4, 12], "hihat": [0, 2, 4, 6]},
    }), encoding="utf-8")

    loaded = _parse_ok(bridge.load_drum(str(v1_file)))
    assert loaded["version"] == 2
    assert loaded["steps"] == 16
    assert len(loaded["tracks"]) == 3
    assert loaded["hits"]["kick"] == [0, 8]

    # Toggle step ON then OFF
    toggled = _parse_ok(bridge.toggle_drum_step(loaded["drum_json"], "kick", 4))
    assert 4 in toggled["hits"]["kick"]
    toggled2 = _parse_ok(bridge.toggle_drum_step(toggled["drum_json"], "kick", 4))
    assert 4 not in toggled2["hits"]["kick"]

    # Add custom track, rename it, change its sound, toggle hits on it, delete a default track!
    added = _parse_ok(bridge.add_drum_track(toggled2["drum_json"], "snare"))
    new_id = added["added_track"]["id"]
    assert new_id == "track_4"

    renamed = _parse_ok(bridge.rename_drum_track(added["drum_json"], new_id, "副军鼓"))
    assert any(t["id"] == new_id and t["name"] == "副军鼓" for t in renamed["tracks"])

    revoiced = _parse_ok(bridge.set_drum_track_sound(renamed["drum_json"], new_id, "hihat"))
    assert any(t["id"] == new_id and t["sound"] == "hihat" for t in revoiced["tracks"])

    with_hit = _parse_ok(bridge.toggle_drum_step(revoiced["drum_json"], new_id, 1))
    assert with_hit["hits"][new_id] == [1]

    removed = _parse_ok(bridge.remove_drum_track(with_hit["drum_json"], "hihat"))
    assert "hihat" not in removed["hits"]
    assert all(t["id"] != "hihat" for t in removed["tracks"])

    # Update meta & expand/shrink bars
    meta_upd = _parse_ok(bridge.update_drum_meta(removed["drum_json"], "自定义节奏", 128, 2, "gameboy"))
    assert meta_upd["bars"] == 2 and meta_upd["steps"] == 32 and meta_upd["kit"] == "gameboy"
    with_far_hit = _parse_ok(bridge.toggle_drum_step(meta_upd["drum_json"], new_id, 24))
    shrunk = _parse_ok(bridge.update_drum_meta(with_far_hit["drum_json"], "自定义节奏", 128, 1, "gameboy"))
    assert 24 not in shrunk["hits"][new_id]

    # Save & preview/export custom-track drum pattern (verifies v0.4.6 rule!)
    v2_file = tmp_path / "custom_v2.drum"
    _parse_ok(bridge.save_drum(str(v2_file), shrunk["drum_json"]))

    wav_out = tmp_path / "custom_drum.wav"
    prev = _parse_ok(bridge.render_preview_wav("drum", shrunk["drum_json"], str(v2_file), "", 1.0, str(wav_out)))
    assert prev["duration_sec"] > 0
    _check_wav(wav_out, expect_nonzero=True)

    mid_out = tmp_path / "custom_drum.mid"
    _parse_ok(bridge.export_document("drum", shrunk["drum_json"], str(v2_file), "", str(mid_out), 4))
    _, _, _, tracks = _parse_smf_chunks(mid_out.read_bytes())
    # Custom track_4 has sound='hihat' (GM 42) on channel 10 (0x99)
    assert bytes((0x99, 42, 96)) in tracks[1]


# =============================================================================
# 5. Multitrack (.mtrack) Non-Destructive Operations & Export Tests
# =============================================================================

def test_multitrack_non_destructive_ops_and_exports(tmp_path: Path):
    proj = _parse_ok(bridge.create_project(str(tmp_path), "编曲测试"))
    proj_root = Path(proj["path"])

    melody_file = proj_root / "melody.jianpu"
    melody_text = "title: 主旋律\nkey: C\ntime: 4/4\nbpm: 120\nnotes:\n| 1 2 3 4 | 5 6 7 1' |\n"
    _parse_ok(bridge.save_score(str(melody_file), melody_text))

    drum_doc = _parse_ok(bridge.create_document(str(proj_root), "beat.drum", "drum"))
    drum_data = _parse_ok(bridge.load_drum(drum_doc["full_path"]))
    drum_data = _parse_ok(bridge.toggle_drum_step(drum_data["drum_json"], "kick", 0))
    drum_data = _parse_ok(bridge.toggle_drum_step(drum_data["drum_json"], "snare", 4))
    _parse_ok(bridge.save_drum(drum_doc["full_path"], drum_data["drum_json"]))

    arr_doc = _parse_ok(bridge.create_document(str(proj_root), "mix.mtrack", "mtrack"))
    arr_path = arr_doc["full_path"]
    arr = _parse_ok(bridge.load_arrangement(arr_path))

    # Add melody clip (track 0) and drum clip (track 1)
    arr = _parse_ok(bridge.add_arrangement_clip(arr["arr_json"], arr_path, "melody.jianpu", -1, 0.0))
    assert arr["track_index"] == 0
    assert arr["tracks"][0]["clips"][0]["source_beats"] == 8.0
    assert arr["tracks"][0]["clips"][0]["missing"] is False

    arr = _parse_ok(bridge.add_arrangement_clip(arr["arr_json"], arr_path, "beat.drum", -1, 0.0))
    assert arr["track_index"] == 1

    # Incompatible kind onto existing track rejected
    _parse_err(bridge.add_arrangement_clip(arr["arr_json"], arr_path, "beat.drum", 0, 0.0))

    # Update track properties, move track order, and split clip
    arr = _parse_ok(bridge.update_arrangement_track(arr["arr_json"], 0, "钢琴主奏", "violin", False, False))
    assert arr["tracks"][0]["name"] == "钢琴主奏" and arr["tracks"][0]["instrument"] == "violin"

    arr = _parse_ok(bridge.move_arrangement_track(arr["arr_json"], 0, 1))
    assert arr["tracks"][1]["name"] == "钢琴主奏"
    arr = _parse_ok(bridge.move_arrangement_track(arr["arr_json"], 1, -1))
    assert arr["tracks"][0]["name"] == "钢琴主奏"

    # Edit clip (trim + reverse + gain)
    arr = _parse_ok(bridge.edit_arrangement_clip(arr["arr_json"], 0, 0, 0.5, 1.0, 7.0, True, 1.2))
    c0 = arr["tracks"][0]["clips"][0]
    assert c0["start_beat"] == 0.5 and c0["trim_start"] == 1.0 and c0["trim_end"] == 7.0
    assert c0["reversed"] is True and c0["gain"] == 1.2

    # trim_end < 0 resets trim_end to None
    arr = _parse_ok(bridge.edit_arrangement_clip(arr["arr_json"], 0, 0, 0.0, 0.0, -1.0, False, 1.0))
    assert arr["tracks"][0]["clips"][0]["trim_end"] is None

    # Split clip at beat 4.0 -> 2 clips
    arr = _parse_ok(bridge.split_arrangement_clip(arr["arr_json"], arr_path, 0, 0, 4.0))
    assert len(arr["tracks"][0]["clips"]) == 2
    assert arr["tracks"][0]["clips"][0]["trim_end"] == 4.0
    assert arr["tracks"][0]["clips"][1]["start_beat"] == 4.0
    assert arr["tracks"][0]["clips"][1]["trim_start"] == 4.0

    # Save arrangement & verify source melody file was NEVER altered
    _parse_ok(bridge.save_arrangement(arr_path, arr["arr_json"]))
    assert melody_file.read_text(encoding="utf-8") == melody_text

    # Render preview WAV at 1.0x and 2.0x speed
    wav_1x = tmp_path / "mix_1x.wav"
    wav_2x = tmp_path / "mix_2x.wav"
    p1 = _parse_ok(bridge.render_preview_wav("mtrack", arr["arr_json"], arr_path, "", 1.0, str(wav_1x)))
    p2 = _parse_ok(bridge.render_preview_wav("mtrack", arr["arr_json"], arr_path, "", 2.0, str(wav_2x)))
    _check_wav(wav_1x, expect_nonzero=True)
    _check_wav(wav_2x, expect_nonzero=True)
    assert p2["duration_sec"] < p1["duration_sec"]

    # Export WAV & MIDI for multitrack
    exp_wav = tmp_path / "export_mix.wav"
    exp_mid = tmp_path / "export_mix.mid"
    _parse_ok(bridge.export_document("mtrack", arr["arr_json"], arr_path, "", str(exp_wav), 4))
    _parse_ok(bridge.export_document("mtrack", arr["arr_json"], arr_path, "", str(exp_mid), 4))
    _check_wav(exp_wav, expect_nonzero=True)
    fmt, ntracks, _, _ = _parse_smf_chunks(exp_mid.read_bytes())
    assert fmt == 1 and ntracks == 3

    # Delete clip and delete track
    arr = _parse_ok(bridge.delete_arrangement_clip(arr["arr_json"], 0, 1))
    assert len(arr["tracks"][0]["clips"]) == 1
    arr = _parse_ok(bridge.delete_arrangement_track(arr["arr_json"], 1))
    assert len(arr["tracks"]) == 1

    # Missing source detection when a referenced file is removed
    _parse_ok(bridge.save_arrangement(arr_path, arr["arr_json"]))
    melody_file.unlink()
    reloaded = _parse_ok(bridge.load_arrangement(arr_path))
    assert reloaded["tracks"][0]["clips"][0]["missing"] is True


# =============================================================================
# 6. Score Exports & Live Audio PCM Tests
# =============================================================================

def test_score_exports_and_live_pcm(tmp_path: Path):
    score_text = "title: 导出测试\nkey: D\ntime: 4/4\nbpm: 120\nnotes:\n| 1 3 5 1' |\n"

    wav_out = tmp_path / "score.wav"
    mid_out = tmp_path / "score.mid"
    png_out = tmp_path / "score.png"

    _parse_ok(bridge.export_document("jianpu", score_text, "", "piano", str(wav_out), 4))
    _parse_ok(bridge.export_document("jianpu", score_text, "", "flute", str(mid_out), 4))
    _parse_ok(bridge.export_document("jianpu", score_text, "", "piano", str(png_out), 4))

    _check_wav(wav_out, expect_nonzero=True)
    fmt, ntracks, _, tracks = _parse_smf_chunks(mid_out.read_bytes())
    assert fmt == 1 and ntracks == 2
    assert bytes((0xC0, INSTRUMENTS["flute"])) in tracks[1]
    with Image.open(png_out) as im:
        assert im.width >= 800 and im.height > 200

    # Score preview at 1.5x speed
    prev_wav = tmp_path / "score_preview.wav"
    res = _parse_ok(bridge.render_preview_wav("jianpu", score_text, "", "gameboy", 1.5, str(prev_wav)))
    assert res["duration_sec"] > 0
    _check_wav(prev_wav, expect_nonzero=True)

    # Low-latency single-note PCM for every instrument
    for inst in INSTRUMENTS:
        pcm_bytes = bridge.render_single_note_pcm(60, inst, 0.25)
        assert isinstance(pcm_bytes, bytes)
        assert len(pcm_bytes) > 1000 and len(pcm_bytes) % 2 == 0
        samples = np.frombuffer(pcm_bytes, dtype="<i2")
        assert int(np.max(np.abs(samples))) > 50

    # Low-latency drum hit PCM for every voice x kit
    for voice in DRUM_VOICES:
        for kit in DRUM_KITS:
            pcm_bytes = bridge.render_drum_hit_pcm(voice, kit)
            assert isinstance(pcm_bytes, bytes)
            assert len(pcm_bytes) > 1000 and len(pcm_bytes) % 2 == 0
            samples = np.frombuffer(pcm_bytes, dtype="<i2")
            assert int(np.max(np.abs(samples))) > 50


# =============================================================================
# 7. Recording (PerformanceSession) Bridge Tests
# =============================================================================

def test_recording_session_quantization_and_polyphonic_midi(tmp_path: Path):
    base_text = "title: 录音测试\nkey: C\ntime: 4/4\nbpm: 120\nnotes:\n| |\n"
    sid = "rec-test-1"

    started = _parse_ok(bridge.start_recording(sid, base_text))
    assert started["note_count"] == 0

    # Play a C4+E4 chord simultaneously, then G4
    r1 = _parse_ok(bridge.record_note_on(sid, 60, 100, "touch"))
    assert r1["accepted"] is True
    r2 = _parse_ok(bridge.record_note_on(sid, 64, 95, "touch"))
    assert r2["accepted"] is True
    time.sleep(0.18)
    _parse_ok(bridge.record_note_off(sid, 60, "touch"))
    _parse_ok(bridge.record_note_off(sid, 64, "touch"))

    time.sleep(0.05)
    _parse_ok(bridge.record_note_on(sid, 67, 105, "midi"))
    time.sleep(0.18)
    _parse_ok(bridge.record_note_off(sid, 67, "midi"))

    finished = _parse_ok(bridge.finish_recording(sid))
    assert finished["note_count"] == 3
    # Projected jianpu must parse strictly with valid beat totals
    projected_score = parse_text(finished["source_text"], strict=True)
    assert len(projected_score.measures) >= 1
    assert any(n.degree > 0 for bar in projected_score.measures for n in bar)

    # Export polyphonic raw MIDI preserving all 3 notes (60, 64, 67)
    rec_mid = tmp_path / "recorded.mid"
    exported = _parse_ok(bridge.export_recorded_midi(sid, "piano", str(rec_mid)))
    assert exported["note_count"] == 3
    _, _, _, tracks = _parse_smf_chunks(rec_mid.read_bytes())
    assert bytes((0x90, 60, 100)) in tracks[1]
    assert bytes((0x90, 64, 95)) in tracks[1]
    assert bytes((0x90, 67, 105)) in tracks[1]

    # Unknown session returns error
    _parse_err(bridge.finish_recording("nonexistent-session"))


# =============================================================================
# 8. Harmony & Help Bridge Tests
# =============================================================================

def test_harmony_topics_and_guides():
    topics_res = _parse_ok(bridge.list_harmony_topics())
    topic_ids = [t["id"] for t in topics_res["topics"]]
    assert {"overview", "chords", "progressions", "workflow", "sources"} == set(topic_ids)

    for tid in topic_ids:
        guide = _parse_ok(bridge.read_harmony_guide(tid))
        assert guide["topic"] == tid
        assert len(guide["content"]) > 50

    _parse_err(bridge.read_harmony_guide("unknown_topic"))


# =============================================================================
# 9. Android / Chaquopy Dependency Isolation Guard
# =============================================================================

def test_no_desktop_only_dependencies():
    py_root = Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "python" / "melody_notation"
    forbidden = ("import soundfile", "from soundfile", "import pretty_midi", "from pretty_midi",
                 "import send2trash", "from send2trash", "PySide6", "tkinter")
    for py_file in py_root.rglob("*.py"):
        text = py_file.read_text(encoding="utf-8")
        for token in forbidden:
            assert token not in text, f"Forbidden desktop dependency {token!r} found in {py_file}"



def test_transcribe_audio_to_jianpu(tmp_path: Path):
    import numpy as np
    from melody_notation.wav_io import write_wav_pcm16

    sr = 22050
    bpm = 120
    beat_sec = 60.0 / bpm
    # C4 (60), D4 (62), E4 (64), G4 (67) -> degrees 1, 2, 3, 5 in C major
    pitches = [60, 62, 64, 67]
    chunks = []
    for p in pitches:
        freq = 440.0 * (2.0 ** ((p - 69) / 12.0))
        t = np.arange(int(beat_sec * sr), dtype=np.float64) / sr
        env = np.minimum(1.0, t / 0.015) * np.minimum(1.0, (beat_sec - t) / 0.03)
        wave = 0.6 * np.sin(2.0 * np.pi * freq * t) * env
        chunks.append(wave.astype(np.float32))
    audio = np.concatenate(chunks)
    wav_path = tmp_path / "hum_test.wav"
    write_wav_pcm16(wav_path, audio, sr)

    res = _parse_ok(bridge.transcribe_audio_to_jianpu(str(wav_path), "测试听音", "C", bpm, 4, 4))
    assert res["note_count"] == 4
    assert res["bar_count"] >= 1
    assert res["pitch_min"] == 60
    assert res["pitch_max"] == 67
    assert res["confidence"] > 0.7
    parsed = _parse_ok(bridge.edit_score_note(res["source_text"], 1, 1, 1, 0, 1.0, 0, ""))
    degrees = [n["degree"] for bar in parsed["measures"] for n in bar if n["degree"] > 0]
    assert degrees[:4] == [1, 2, 3, 5]
