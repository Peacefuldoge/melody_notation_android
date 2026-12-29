"""Shared Qt-free staff layout engine and Pillow geometric vector PNG renderer.

No GUI toolkit dependencies.
Both Pillow PNG export and the desktop interactive StaffCanvas consume
StaffLayout directly so interactive hit-testing and exported PNGs share
identical coordinates.
"""
from __future__ import annotations

from dataclasses import dataclass, field
import math
from pathlib import Path
from PIL import Image, ImageDraw

from melody_notation.png import SCORE_THEMES, _font
from melody_notation.staff import StaffEvent, StaffPitch, StaffScore

DIATONIC_STEPS: tuple[str, ...] = ('C', 'D', 'E', 'F', 'G', 'A', 'B')
_STEP_TO_IDX: dict[str, int] = {s: i for i, s in enumerate(DIATONIC_STEPS)}

# Standard major key signatures: key -> (alter, ordered affected diatonic steps)
KEY_SIGNATURES: dict[str, tuple[int, tuple[str, ...]]] = {
    'C': (0, ()),
    'G': (1, ('F',)),
    'D': (1, ('F', 'C')),
    'A': (1, ('F', 'C', 'G')),
    'E': (1, ('F', 'C', 'G', 'D')),
    'B': (1, ('F', 'C', 'G', 'D', 'A')),
    'F#': (1, ('F', 'C', 'G', 'D', 'A', 'E')),
    'C#': (1, ('F', 'C', 'G', 'D', 'A', 'E', 'B')),
    'F': (-1, ('B',)),
    'Bb': (-1, ('B', 'E')),
    'Eb': (-1, ('B', 'E', 'A')),
    'Ab': (-1, ('B', 'E', 'A', 'D')),
    'Db': (-1, ('B', 'E', 'A', 'D', 'G')),
    'Gb': (-1, ('B', 'E', 'A', 'D', 'G', 'C')),
    # Enharmonic fallbacks for alternate spellings present in core.KEYS
    'D#': (-1, ('B', 'E', 'A')),
    'G#': (-1, ('B', 'E', 'A', 'D')),
    'A#': (-1, ('B', 'E')),
}

_KEY_SIG_UPPER: dict[str, tuple[int, tuple[str, ...]]] = {
    k.upper(): v for k, v in KEY_SIGNATURES.items()
}

_TREBLE_SHARP_POS: tuple[tuple[str, int], ...] = (
    ('F', 5), ('C', 5), ('G', 5), ('D', 5), ('A', 4), ('E', 5), ('B', 4),
)
_TREBLE_FLAT_POS: tuple[tuple[str, int], ...] = (
    ('B', 4), ('E', 5), ('A', 4), ('D', 5), ('G', 4), ('C', 5), ('F', 4),
)
_BASS_SHARP_POS: tuple[tuple[str, int], ...] = (
    ('F', 3), ('C', 3), ('G', 3), ('D', 3), ('A', 2), ('E', 3), ('B', 2),
)
_BASS_FLAT_POS: tuple[tuple[str, int], ...] = (
    ('B', 2), ('E', 3), ('A', 2), ('D', 3), ('G', 2), ('C', 3), ('F', 2),
)

_ORNAMENT_LABELS: dict[str, str] = {
    'tr': 'tr',
    'mordent': 'm',
    'lower_mordent': 'lm',
    'turn': 'turn',
    'staccato': '.',
    'accent': '>',
    'tenuto': '-',
    'tremolo': '///',
}


def _lookup_key_signature(key: str) -> tuple[int, tuple[str, ...]]:
    sig = _KEY_SIG_UPPER.get(str(key).upper())
    if sig is None:
        raise ValueError(f'Unsupported key signature: {key!r}')
    return sig


def diatonic_step_index(step: str, octave: int) -> int:
    """Return linear diatonic step index where C0 == 0, D0 == 1, ..., C4 == 28."""
    step_u = step.upper()
    if step_u not in _STEP_TO_IDX:
        raise ValueError(f'Invalid diatonic step: {step!r}')
    return int(octave) * 7 + _STEP_TO_IDX[step_u]


def step_from_diatonic_index(idx: int) -> tuple[str, int]:
    """Inverse of diatonic_step_index(): return (step, octave)."""
    octave, pos = divmod(int(idx), 7)
    return DIATONIC_STEPS[pos], octave


_CLEF_BOTTOM_IDX: dict[str, int] = {
    'treble': diatonic_step_index('E', 4),  # bottom line = E4
    'bass': diatonic_step_index('G', 2),    # bottom line = G2
}
_CLEF_MIDDLE_IDX: dict[str, int] = {
    'treble': diatonic_step_index('B', 4),  # middle line = B4
    'bass': diatonic_step_index('D', 3),    # middle line = D3
}
_CLEF_TOP_IDX: dict[str, int] = {
    'treble': diatonic_step_index('F', 5),  # top line = F5
    'bass': diatonic_step_index('A', 3),    # top line = A3
}


def diatonic_y(
    clef: str,
    step: str,
    octave: int,
    staff_top_y: float,
    line_gap: float,
) -> float:
    """Map a diatonic pitch (step, octave) to a Y coordinate on the given clef."""
    if clef not in _CLEF_BOTTOM_IDX:
        raise ValueError(f'Unsupported clef: {clef!r}')
    bottom_y = staff_top_y + 4.0 * line_gap
    idx = diatonic_step_index(step, octave)
    return bottom_y - (idx - _CLEF_BOTTOM_IDX[clef]) * (line_gap * 0.5)


def pitch_from_y(
    clef: str,
    y: float,
    staff_top_y: float,
    line_gap: float,
    key: str = 'C',
) -> StaffPitch:
    """Map a Y coordinate on the given clef to the nearest diatonic StaffPitch in key."""
    if clef not in _CLEF_BOTTOM_IDX:
        raise ValueError(f'Unsupported clef: {clef!r}')
    bottom_y = staff_top_y + 4.0 * line_gap
    steps_above_bottom = round((bottom_y - y) / (line_gap * 0.5))
    idx = _CLEF_BOTTOM_IDX[clef] + steps_above_bottom
    # Clamp within safe StaffPitch octave range (C0..G8)
    idx = max(0, min(diatonic_step_index('G', 8), idx))
    step, octave = step_from_diatonic_index(idx)
    key_alter, key_steps = _lookup_key_signature(key)
    alter = key_alter if step in key_steps else 0
    return StaffPitch(step=step, alter=alter, octave=octave)


def displayed_accidentals_for_bar(
    events: list[StaffEvent],
    key: str,
) -> dict[tuple[int, int], int | None]:
    """Compute which accidentals must be displayed for each pitch in a single measure.

    Implements standard in-bar accidental memory (scoped per (step, octave)) and
    key-signature cancellation:
    - Returns ``None`` when the pitch matches the active key/in-bar accidental state.
    - Returns ``1`` (sharp), ``-1`` (flat), ``0`` (natural), ``2``, or ``-2`` when
      an accidental must be drawn, updating the in-bar state for subsequent pitches
      at the same (step, octave).
    """
    key_alter, key_steps = _lookup_key_signature(key)
    key_map = {s: key_alter for s in key_steps}
    bar_state: dict[tuple[str, int], int] = {}
    displayed: dict[tuple[int, int], int | None] = {}

    for ei, ev in enumerate(events):
        for pi, p in enumerate(ev.pitches):
            step_u = p.step.upper()
            octv = int(p.octave)
            alter = int(p.alter)
            slot = (step_u, octv)
            effective = bar_state.get(slot, key_map.get(step_u, 0))
            if alter != effective:
                displayed[(ei, pi)] = alter
                bar_state[slot] = alter
            else:
                displayed[(ei, pi)] = None
    return displayed


# ---------------------------------------------------------------------------
# Layout Dataclasses (shared between Pillow PNG renderer and desktop canvas)
# ---------------------------------------------------------------------------

@dataclass
class KeySigGlyph:
    system_index: int
    staff_index: int
    x: float
    y: float
    alter: int


@dataclass
class StaffBandLayout:
    system_index: int
    staff_index: int
    staff_id: str
    clef: str
    top_y: float
    bottom_y: float
    line_ys: tuple[float, float, float, float, float]
    hit_top_y: float
    hit_bottom_y: float
    x0: float
    x1: float


@dataclass
class MeasureBox:
    system_index: int
    measure_index: int
    x0: float
    x1: float
    top_y: float
    bottom_y: float
    content_x0: float
    content_x1: float
    beats_per_bar: float
    active_key: str
    key_change: str | None = None
    is_invalid: bool = False
    beat_columns: list[tuple[float, float]] = field(default_factory=list)


@dataclass
class PitchBox:
    staff_index: int
    voice_index: int
    measure_index: int
    event_index: int
    pitch_index: int
    pitch: StaffPitch
    x: float
    y: float
    rx: float
    ry: float
    rect: tuple[float, float, float, float]
    accidental: int | None = None
    accidental_x: float | None = None
    dot_positions: list[tuple[float, float]] = field(default_factory=list)


@dataclass
class EventBox:
    staff_index: int
    voice_index: int
    measure_index: int
    event_index: int
    system_index: int
    beat: float
    beats: float
    is_rest: bool
    x: float
    rect: tuple[float, float, float, float]
    stem_up: bool = True
    stem_x: float = 0.0
    stem_y0: float = 0.0
    stem_y1: float = 0.0
    has_stem: bool = False
    filled_head: bool = True
    flag_count: int = 0
    beamed: bool = False
    dots: int = 0
    chord_symbol: str = ''
    chord_symbol_pos: tuple[float, float] | None = None
    ornament: str = ''
    ornament_pos: tuple[float, float] | None = None
    ledger_lines: list[tuple[float, float, float]] = field(default_factory=list)
    pitch_boxes: list[PitchBox] = field(default_factory=list)


@dataclass
class BeamGroup:
    staff_index: int
    measure_index: int
    system_index: int
    stem_up: bool
    event_indices: list[int]
    # Each segment is (x0, y0, x1, y1, level) where level 0 = 8th beam, 1 = 16th beam
    segments: list[tuple[float, float, float, float, int]]


@dataclass
class ArcLayout:
    kind: str  # 'tie' or 'slur'
    system_index: int
    staff_index: int
    x0: float
    y0: float
    x1: float
    y1: float
    curve_up: bool


@dataclass
class SystemLayout:
    system_index: int
    measure_indices: list[int]
    x0: float
    x1: float
    top_y: float
    bottom_y: float
    brace_x: float | None
    clef_x: float
    key_sig_x: float
    key_sig_key: str
    time_sig_x: float | None
    content_x0: float
    staff_bands: list[StaffBandLayout]


@dataclass
class StaffLayout:
    width: int
    height: int
    margin: float
    line_gap: float
    title: str
    key: str
    bpm: int
    numerator: int
    denominator: int
    title_y: float
    meta_y: float
    systems: list[SystemLayout]
    staff_bands: list[StaffBandLayout]
    measure_boxes: list[MeasureBox]
    event_boxes: list[EventBox]
    pitch_boxes: list[PitchBox]
    beam_groups: list[BeamGroup]
    slurs: list[ArcLayout]
    ties: list[ArcLayout]
    key_sig_glyphs: list[KeySigGlyph]
    invalid_measures: set[int]

    def hit_test_pitch(self, x: float, y: float, pad: float = 4.0) -> PitchBox | None:
        best: PitchBox | None = None
        best_dist = float('inf')
        for pb in self.pitch_boxes:
            x0, y0, x1, y1 = pb.rect
            if x0 - pad <= x <= x1 + pad and y0 - pad <= y <= y1 + pad:
                d = math.hypot(x - pb.x, y - pb.y)
                if d < best_dist:
                    best_dist = d
                    best = pb
        return best

    def hit_test_event(self, x: float, y: float, pad: float = 2.0) -> EventBox | None:
        for eb in self.event_boxes:
            x0, y0, x1, y1 = eb.rect
            if x0 - pad <= x <= x1 + pad and y0 - pad <= y <= y1 + pad:
                return eb
        return None

    def hit_test_staff_band(self, x: float, y: float) -> StaffBandLayout | None:
        for band in self.staff_bands:
            if band.x0 <= x <= band.x1 and band.hit_top_y <= y <= band.hit_bottom_y:
                return band
        return None

    def hit_test_measure(self, x: float, y: float) -> MeasureBox | None:
        for mb in self.measure_boxes:
            if mb.x0 <= x <= mb.x1 and mb.top_y - 48.0 <= y <= mb.bottom_y + 48.0:
                return mb
        return None


# ---------------------------------------------------------------------------
# Layout Computation
# ---------------------------------------------------------------------------

def _active_keys_per_measure(score: StaffScore) -> list[str]:
    keys: list[str] = []
    cur = score.key
    for mi in range(score.measure_count):
        if (mi + 1) in score.key_changes:
            cur = score.key_changes[mi + 1]
        keys.append(cur)
    return keys


def _key_sig_positions(clef: str, key: str) -> list[tuple[str, int, int]]:
    alter, steps = _lookup_key_signature(key)
    if alter == 0 or not steps:
        return []
    if clef == 'bass':
        table = _BASS_SHARP_POS if alter > 0 else _BASS_FLAT_POS
    else:
        table = _TREBLE_SHARP_POS if alter > 0 else _TREBLE_FLAT_POS
    return [(table[i][0], table[i][1], alter) for i in range(min(len(steps), len(table)))]


def _infer_dots(ev: StaffEvent) -> int:
    if ev.dotted > 0:
        return int(ev.dotted)
    b = float(ev.beats)
    for dotted_val in (3.0, 1.5, 0.75, 0.375):
        if abs(b - dotted_val) < 1e-5:
            return 1
    for double_dotted_val in (3.5, 1.75, 0.875):
        if abs(b - double_dotted_val) < 1e-5:
            return 2
    return 0


def _beam_level(beats: float) -> int:
    """Return number of beams/flags for a duration (0 for >= 1 beat)."""
    if beats >= 0.75 - 1e-5:
        return 0
    if beats >= 0.375 - 1e-5:
        return 1
    if beats >= 0.1875 - 1e-5:
        return 2
    return 3


def _measure_onsets(score: StaffScore, mi: int) -> list[float]:
    onsets: set[float] = {0.0}
    for staff in score.staves:
        if not staff.voices or mi >= len(staff.voices[0].measures):
            continue
        pos = 0.0
        for ev in staff.voices[0].measures[mi]:
            onsets.add(round(pos, 6))
            pos += float(ev.beats)
    return sorted(onsets)


def _compute_beat_columns(
    onsets: list[float],
    beats_per_bar: float,
    content_x0: float,
    content_x1: float,
) -> list[tuple[float, float]]:
    if not onsets:
        return [(0.0, content_x0 + 18.0)]
    usable = max(24.0, content_x1 - content_x0)
    # Build intervals between consecutive onsets up to beats_per_bar
    spans: list[float] = []
    for i, b in enumerate(onsets):
        nxt = onsets[i + 1] if i + 1 < len(onsets) else max(beats_per_bar, b + 0.5)
        spans.append(max(0.125, nxt - b))
    weights = [max(0.65, math.sqrt(s)) for s in spans]
    total_w = sum(weights) or 1.0
    cols: list[tuple[float, float]] = []
    cur = content_x0
    for i, b in enumerate(onsets):
        slot_w = usable * (weights[i] / total_w)
        # Position note slightly left of slot center so dots/ties have trailing room
        x = cur + min(22.0, slot_w * 0.35)
        cols.append((b, x))
        cur += slot_w
    return cols


def _beat_to_x(beat: float, beat_columns: list[tuple[float, float]]) -> float:
    for b, x in beat_columns:
        if abs(b - beat) < 1e-4:
            return x
    # Fallback linear interpolation
    return beat_columns[0][1] if beat_columns else 0.0


def compute_staff_layout(
    score: StaffScore,
    bars_per_row: int = 0,
    width: int = 1120,
) -> StaffLayout:
    """Compute complete Qt-free geometry and hitboxes for a StaffScore."""
    if not 0 <= bars_per_row <= 8:
        raise ValueError('bars_per_row should be 0..8')
    if width < 600:
        raise ValueError('width must be >= 600')

    margin = 60.0
    line_gap = 12.0
    staff_h = 4.0 * line_gap  # 48.0
    inter_staff_gap = 64.0
    sys_top_pad = 50.0
    sys_bottom_pad = 52.0
    header_h = 110.0

    num_staves = max(1, len(score.staves))
    staves_block_h = num_staves * staff_h + (num_staves - 1) * inter_staff_gap
    sys_total_h = sys_top_pad + staves_block_h + sys_bottom_pad

    measure_count = score.measure_count
    active_keys = _active_keys_per_measure(score)

    # Identify invalid measures (beat sum mismatch)
    invalid_measures: set[int] = set()
    for staff in score.staves:
        if not staff.voices:
            continue
        for mi, bar in enumerate(staff.voices[0].measures):
            if not bar or abs(sum(e.beats for e in bar) - score.beats_per_bar) > 1e-5:
                invalid_measures.add(mi)

    # Estimate minimum measure widths based on beat column count
    measure_onsets = [_measure_onsets(score, mi) for mi in range(measure_count)]
    min_widths: list[float] = []
    for mi in range(measure_count):
        n_cols = max(1, len(measure_onsets[mi]))
        kc_extra = 0.0
        if (mi + 1) in score.key_changes:
            _, kc_steps = _lookup_key_signature(score.key_changes[mi + 1])
            kc_extra = 18.0 + 11.0 * len(kc_steps)
        min_widths.append(max(165.0, 38.0 + 44.0 * n_cols + kc_extra))

    def _prefix_width(sys_idx: int, sys_key: str) -> float:
        _, steps = _lookup_key_signature(sys_key)
        clef_w = 42.0
        key_w = (10.0 + 11.0 * len(steps)) if steps else 6.0
        time_w = 34.0 if sys_idx == 0 else 0.0
        return clef_w + key_w + time_w

    # Pack measures into systems
    systems_measures: list[list[int]] = []
    if measure_count == 0:
        systems_measures = [[]]
    elif bars_per_row == 0:
        cur_sys: list[int] = []
        cur_w = 0.0
        for mi, mw in enumerate(min_widths):
            sys_idx = len(systems_measures)
            sys_key = active_keys[cur_sys[0]] if cur_sys else active_keys[mi]
            avail = max(240.0, float(width) - 2.0 * margin - _prefix_width(sys_idx, sys_key))
            if cur_sys and (len(cur_sys) >= 4 or cur_w + mw > avail):
                systems_measures.append(cur_sys)
                cur_sys = [mi]
                cur_w = mw
            else:
                cur_sys.append(mi)
                cur_w += mw
        if cur_sys:
            systems_measures.append(cur_sys)
    else:
        for start in range(0, measure_count, bars_per_row):
            systems_measures.append(list(range(start, min(start + bars_per_row, measure_count))))

    # Expand render_width if any system requires more than requested width
    render_width = int(width)
    for sys_idx, m_indices in enumerate(systems_measures):
        sys_key = active_keys[m_indices[0]] if m_indices else score.key
        needed = 2.0 * margin + _prefix_width(sys_idx, sys_key) + sum(min_widths[i] for i in m_indices)
        if needed > render_width:
            render_width = int(math.ceil(needed))

    systems: list[SystemLayout] = []
    all_staff_bands: list[StaffBandLayout] = []
    measure_boxes: list[MeasureBox] = []
    event_boxes: list[EventBox] = []
    pitch_boxes: list[PitchBox] = []
    beam_groups: list[BeamGroup] = []
    slurs: list[ArcLayout] = []
    ties: list[ArcLayout] = []
    key_sig_glyphs: list[KeySigGlyph] = []

    rx = line_gap * 0.54
    ry = line_gap * 0.42

    # Track per-staff event boxes by (staff_index, measure_index, event_index) for ties/slurs
    event_lookup: dict[tuple[int, int, int], EventBox] = {}
    system_by_measure: dict[int, SystemLayout] = {}

    for sys_idx, m_indices in enumerate(systems_measures):
        sys_y0 = header_h + sys_idx * sys_total_h
        first_staff_top = sys_y0 + sys_top_pad
        last_staff_bottom = first_staff_top + staves_block_h

        sys_key = active_keys[m_indices[0]] if m_indices else score.key
        prefix_w = _prefix_width(sys_idx, sys_key)
        x0 = margin
        inside_max = float(render_width) - 2.0 * margin

        # Determine system width (justify full systems; ragged-right for short final system)
        used_m = sum(min_widths[i] for i in m_indices)
        avail_for_measures = max(used_m, inside_max - prefix_w)
        target_bars = bars_per_row if bars_per_row > 0 else 4
        is_last_short = (
            len(systems_measures) > 1
            and sys_idx == len(systems_measures) - 1
            and 0 < len(m_indices) < target_bars
            and (prefix_w + used_m) < inside_max * 0.85
        )
        if is_last_short:
            avail_for_measures = min(
                avail_for_measures,
                max(used_m, (inside_max - prefix_w) * len(m_indices) / float(target_bars)),
            )

        sys_x1 = x0 + prefix_w + avail_for_measures if m_indices else (x0 + inside_max)
        clef_x = x0 + 22.0
        key_sig_x = x0 + 44.0
        _, sys_key_steps = _lookup_key_signature(sys_key)
        key_sig_end = key_sig_x + (11.0 * len(sys_key_steps) + 6.0 if sys_key_steps else 0.0)
        time_sig_x = (key_sig_end + 14.0) if sys_idx == 0 else None
        content_x0 = x0 + prefix_w

        # Build StaffBandLayout for each staff in this system
        sys_bands: list[StaffBandLayout] = []
        for si, staff in enumerate(score.staves):
            s_top = first_staff_top + si * (staff_h + inter_staff_gap)
            s_bot = s_top + staff_h
            line_ys = tuple(s_top + k * line_gap for k in range(5))
            band = StaffBandLayout(
                system_index=sys_idx,
                staff_index=si,
                staff_id=staff.id,
                clef=staff.clef,
                top_y=s_top,
                bottom_y=s_bot,
                line_ys=line_ys,  # type: ignore[arg-type]
                hit_top_y=s_top - 4.0 * line_gap,
                hit_bottom_y=s_bot + 4.0 * line_gap,
                x0=x0,
                x1=sys_x1,
            )
            sys_bands.append(band)
            all_staff_bands.append(band)

            # Key signature glyphs at system start
            for gi, (k_step, k_oct, k_alt) in enumerate(_key_sig_positions(staff.clef, sys_key)):
                gy = diatonic_y(staff.clef, k_step, k_oct, s_top, line_gap)
                key_sig_glyphs.append(KeySigGlyph(
                    system_index=sys_idx,
                    staff_index=si,
                    x=key_sig_x + gi * 11.0,
                    y=gy,
                    alter=k_alt,
                ))

        sys_layout = SystemLayout(
            system_index=sys_idx,
            measure_indices=list(m_indices),
            x0=x0,
            x1=sys_x1,
            top_y=first_staff_top,
            bottom_y=last_staff_bottom,
            brace_x=(x0 - 8.0) if len(score.staves) >= 2 else None,
            clef_x=clef_x,
            key_sig_x=key_sig_x,
            key_sig_key=sys_key,
            time_sig_x=time_sig_x,
            content_x0=content_x0,
            staff_bands=sys_bands,
        )
        systems.append(sys_layout)

        # Lay out measures inside this system
        extra = max(0.0, avail_for_measures - used_m)
        weights = [max(1, len(measure_onsets[mi])) for mi in m_indices]
        w_total = sum(weights) or 1
        cur_x = content_x0

        for k_idx, mi in enumerate(m_indices):
            system_by_measure[mi] = sys_layout
            m_w = min_widths[mi] + extra * (weights[k_idx] / w_total)
            mx0 = cur_x
            mx1 = cur_x + m_w
            cur_x = mx1

            m_key = active_keys[mi]
            kc = score.key_changes.get(mi + 1)
            m_content_x0 = mx0 + 16.0
            # Mid-score key change glyphs inside measure start (skip if already shown at system start)
            if kc is not None and k_idx > 0:
                _, kc_steps = _lookup_key_signature(kc)
                kc_x = mx0 + 12.0
                for si, staff in enumerate(score.staves):
                    band = sys_bands[si]
                    for gi, (k_step, k_oct, k_alt) in enumerate(_key_sig_positions(staff.clef, kc)):
                        gy = diatonic_y(staff.clef, k_step, k_oct, band.top_y, line_gap)
                        key_sig_glyphs.append(KeySigGlyph(
                            system_index=sys_idx,
                            staff_index=si,
                            x=kc_x + gi * 11.0,
                            y=gy,
                            alter=k_alt,
                        ))
                m_content_x0 = kc_x + max(14.0, 11.0 * len(kc_steps) + 12.0)

            m_content_x1 = mx1 - 12.0
            beat_cols = _compute_beat_columns(
                measure_onsets[mi], score.beats_per_bar, m_content_x0, m_content_x1
            )

            mbox = MeasureBox(
                system_index=sys_idx,
                measure_index=mi,
                x0=mx0,
                x1=mx1,
                top_y=first_staff_top,
                bottom_y=last_staff_bottom,
                content_x0=m_content_x0,
                content_x1=m_content_x1,
                beats_per_bar=score.beats_per_bar,
                active_key=m_key,
                key_change=kc,
                is_invalid=(mi in invalid_measures),
                beat_columns=beat_cols,
            )
            measure_boxes.append(mbox)

            # Lay out events for every staff in measure mi
            for si, staff in enumerate(score.staves):
                if not staff.voices or mi >= len(staff.voices[0].measures):
                    continue
                bar = staff.voices[0].measures[mi]
                band = sys_bands[si]
                acc_map = displayed_accidentals_for_bar(bar, m_key)
                bot_idx = _CLEF_BOTTOM_IDX[staff.clef]
                mid_idx = _CLEF_MIDDLE_IDX[staff.clef]
                top_idx = _CLEF_TOP_IDX[staff.clef]

                bar_event_boxes: list[EventBox] = []
                beat_pos = 0.0
                for ei, ev in enumerate(bar):
                    ev_x = _beat_to_x(beat_pos, beat_cols)
                    dots = _infer_dots(ev)

                    if ev.is_rest:
                        # Center whole-bar rest when it is the sole event in the bar
                        is_whole_bar_rest = (
                            len(bar) == 1 and abs(ev.beats - score.beats_per_bar) < 1e-5
                        )
                        rx_pos = (m_content_x0 + m_content_x1) * 0.5 if is_whole_bar_rest else ev_x
                        eb = EventBox(
                            staff_index=si,
                            voice_index=0,
                            measure_index=mi,
                            event_index=ei,
                            system_index=sys_idx,
                            beat=beat_pos,
                            beats=float(ev.beats),
                            is_rest=True,
                            x=rx_pos,
                            rect=(rx_pos - 14.0, band.top_y, rx_pos + 14.0, band.bottom_y),
                            dots=dots,
                        )
                        event_boxes.append(eb)
                        bar_event_boxes.append(eb)
                        event_lookup[(si, mi, ei)] = eb
                        beat_pos += float(ev.beats)
                        continue

                    # Pitched note or chord
                    indexed_pitches = [
                        (pi, p, diatonic_step_index(p.step, p.octave))
                        for pi, p in enumerate(ev.pitches)
                    ]
                    indexed_pitches.sort(key=lambda item: (item[2], item[1].alter, item[0]))

                    low_step = indexed_pitches[0][2]
                    high_step = indexed_pitches[-1][2]
                    dist_above = high_step - mid_idx
                    dist_below = mid_idx - low_step
                    stem_up = dist_below > dist_above

                    has_stem = float(ev.beats) < 3.5
                    filled_head = float(ev.beats) < 1.99
                    f_count = _beam_level(float(ev.beats)) if has_stem else 0

                    # Second-interval notehead horizontal collision offset
                    offsets: dict[int, float] = {}
                    order = indexed_pitches if stem_up else list(reversed(indexed_pitches))
                    prev_step: int | None = None
                    prev_shifted = False
                    for pi, _, st_idx in order:
                        if prev_step is not None and abs(st_idx - prev_step) == 1 and not prev_shifted:
                            offsets[pi] = (2.0 * rx - 1.0) if stem_up else -(2.0 * rx - 1.0)
                            prev_shifted = True
                        else:
                            offsets[pi] = 0.0
                            prev_shifted = False
                        prev_step = st_idx

                    # Accidental staggering (avoid overlapping accidentals on close pitches)
                    min_head_x = ev_x + min(offsets.values())
                    max_head_x = ev_x + max(offsets.values())
                    acc_columns: list[list[int]] = []  # each column holds diatonic step indices
                    acc_x_map: dict[int, float] = {}
                    for pi, _, st_idx in reversed(indexed_pitches):
                        acc = acc_map.get((ei, pi))
                        if acc is None:
                            continue
                        placed_col = None
                        for col_i, col_steps in enumerate(acc_columns):
                            if all(abs(st_idx - prev_s) >= 4 for prev_s in col_steps):
                                col_steps.append(st_idx)
                                placed_col = col_i
                                break
                        if placed_col is None:
                            placed_col = len(acc_columns)
                            acc_columns.append([st_idx])
                        acc_x_map[pi] = min_head_x - rx - 10.0 - placed_col * 11.0

                    # Build PitchBoxes
                    ev_pboxes: list[PitchBox] = []
                    head_ys: list[float] = []
                    for pi, p, st_idx in indexed_pitches:
                        px = ev_x + offsets[pi]
                        py = diatonic_y(staff.clef, p.step, p.octave, band.top_y, line_gap)
                        head_ys.append(py)
                        acc = acc_map.get((ei, pi))
                        dot_pts: list[tuple[float, float]] = []
                        if dots > 0:
                            on_line = (st_idx - bot_idx) % 2 == 0
                            dy = py - (line_gap * 0.28 if on_line else 0.0)
                            dot_base_x = max_head_x + rx + 6.0
                            for di in range(dots):
                                dot_pts.append((dot_base_x + di * 6.0, dy))
                        pb = PitchBox(
                            staff_index=si,
                            voice_index=0,
                            measure_index=mi,
                            event_index=ei,
                            pitch_index=pi,
                            pitch=p,
                            x=px,
                            y=py,
                            rx=rx,
                            ry=ry,
                            rect=(px - rx - 2.0, py - ry - 2.0, px + rx + 2.0, py + ry + 2.0),
                            accidental=acc,
                            accidental_x=acc_x_map.get(pi),
                            dot_positions=dot_pts,
                        )
                        ev_pboxes.append(pb)
                        pitch_boxes.append(pb)

                    # Restore pitch_index order on EventBox.pitch_boxes
                    ev_pboxes.sort(key=lambda pb: pb.pitch_index)

                    # Ledger lines
                    ledgers: list[tuple[float, float, float]] = []
                    lx0 = min_head_x - rx - 4.5
                    lx1 = max_head_x + rx + 4.5
                    if low_step <= bot_idx - 2:
                        step_cur = bot_idx - 2
                        while step_cur >= low_step:
                            ls, lo = step_from_diatonic_index(step_cur)
                            ly = diatonic_y(staff.clef, ls, lo, band.top_y, line_gap)
                            ledgers.append((lx0, lx1, ly))
                            step_cur -= 2
                    if high_step >= top_idx + 2:
                        step_cur = top_idx + 2
                        while step_cur <= high_step:
                            ls, lo = step_from_diatonic_index(step_cur)
                            ly = diatonic_y(staff.clef, ls, lo, band.top_y, line_gap)
                            ledgers.append((lx0, lx1, ly))
                            step_cur += 2

                    # Stem geometry
                    min_y = min(head_ys)
                    max_y = max(head_ys)
                    mid_line_y = band.top_y + 2.0 * line_gap
                    stem_len = 3.2 * line_gap
                    if stem_up:
                        stem_x = ev_x + rx - 0.8
                        stem_y0 = max_y
                        stem_y1 = min(min_y - stem_len, mid_line_y)
                    else:
                        stem_x = ev_x - rx + 0.8
                        stem_y0 = min_y
                        stem_y1 = max(max_y + stem_len, mid_line_y)

                    rect_x0 = min(min_head_x - rx - 3.0, min(acc_x_map.values(), default=ev_x) - 6.0)
                    rect_x1 = max_head_x + rx + (6.0 * dots + 6.0 if dots else 4.0)
                    rect_y0 = min(min_y - ry - 3.0, stem_y1 if has_stem else min_y - ry - 3.0)
                    rect_y1 = max(max_y + ry + 3.0, stem_y1 if has_stem else max_y + ry + 3.0)

                    chord_pos = (ev_x, band.top_y - 24.0) if ev.chord_symbol else None
                    orn_pos = (ev_x, min(band.top_y - 12.0, min_y - 16.0)) if ev.ornament else None

                    eb = EventBox(
                        staff_index=si,
                        voice_index=0,
                        measure_index=mi,
                        event_index=ei,
                        system_index=sys_idx,
                        beat=beat_pos,
                        beats=float(ev.beats),
                        is_rest=False,
                        x=ev_x,
                        rect=(rect_x0, rect_y0, rect_x1, rect_y1),
                        stem_up=stem_up,
                        stem_x=stem_x,
                        stem_y0=stem_y0,
                        stem_y1=stem_y1,
                        has_stem=has_stem,
                        filled_head=filled_head,
                        flag_count=f_count,
                        beamed=False,
                        dots=dots,
                        chord_symbol=ev.chord_symbol,
                        chord_symbol_pos=chord_pos,
                        ornament=ev.ornament,
                        ornament_pos=orn_pos,
                        ledger_lines=ledgers,
                        pitch_boxes=ev_pboxes,
                    )
                    event_boxes.append(eb)
                    bar_event_boxes.append(eb)
                    event_lookup[(si, mi, ei)] = eb
                    beat_pos += float(ev.beats)

                # Beat-grouped beaming for consecutive <= 0.5 beat notes in this staff & bar
                group_unit = 1.5 if (score.denominator == 8 and score.numerator % 3 == 0) else 1.0
                run: list[EventBox] = []
                run_grp: int | None = None

                def _flush_beam(group_evs: list[EventBox]) -> None:
                    if len(group_evs) < 2:
                        return
                    # Unify stem direction across the beam group
                    all_steps = [
                        diatonic_step_index(pb.pitch.step, pb.pitch.octave)
                        for eb_i in group_evs for pb in eb_i.pitch_boxes
                    ]
                    g_stem_up = (mid_idx - min(all_steps)) > (max(all_steps) - mid_idx)
                    for eb_i in group_evs:
                        eb_i.stem_up = g_stem_up
                        eb_i.beamed = True
                        eb_i.flag_count = 0
                        eb_i.stem_x = (eb_i.x + rx - 0.8) if g_stem_up else (eb_i.x - rx + 0.8)
                        ys = [pb.y for pb in eb_i.pitch_boxes]
                        eb_i.stem_y0 = max(ys) if g_stem_up else min(ys)

                    first_eb, last_eb = group_evs[0], group_evs[-1]
                    dx = max(1.0, last_eb.stem_x - first_eb.stem_x)
                    raw_slope = (
                        (min(pb.y for pb in last_eb.pitch_boxes) - min(pb.y for pb in first_eb.pitch_boxes))
                        / dx
                        if g_stem_up
                        else (max(pb.y for pb in last_eb.pitch_boxes) - max(pb.y for pb in first_eb.pitch_boxes))
                        / dx
                    )
                    slope = max(-0.22, min(0.22, raw_slope))

                    # Anchor beam so every note in the group has at least 2.8 * line_gap stem
                    min_stem = 2.8 * line_gap
                    if g_stem_up:
                        y_start = min(
                            min(pb.y for pb in eb_i.pitch_boxes) - min_stem - slope * (eb_i.stem_x - first_eb.stem_x)
                            for eb_i in group_evs
                        )
                    else:
                        y_start = max(
                            max(pb.y for pb in eb_i.pitch_boxes) + min_stem - slope * (eb_i.stem_x - first_eb.stem_x)
                            for eb_i in group_evs
                        )

                    for eb_i in group_evs:
                        eb_i.stem_y1 = y_start + slope * (eb_i.stem_x - first_eb.stem_x)
                        # Update bounding rect to cover adjusted stem tip
                        x0_r, y0_r, x1_r, y1_r = eb_i.rect
                        eb_i.rect = (x0_r, min(y0_r, eb_i.stem_y1), x1_r, max(y1_r, eb_i.stem_y1))

                    y_end = y_start + slope * (last_eb.stem_x - first_eb.stem_x)
                    segments: list[tuple[float, float, float, float, int]] = [
                        (first_eb.stem_x, y_start, last_eb.stem_x, y_end, 0)
                    ]

                    # Secondary beams (16th / 32nd)
                    max_lvl = max(_beam_level(eb_i.beats) for eb_i in group_evs)
                    for lvl in range(1, max_lvl):
                        dy_off = (lvl * 6.5) if g_stem_up else (-lvl * 6.5)
                        idx = 0
                        while idx < len(group_evs):
                            if _beam_level(group_evs[idx].beats) >= lvl + 1:
                                start_i = idx
                                while idx + 1 < len(group_evs) and _beam_level(group_evs[idx + 1].beats) >= lvl + 1:
                                    idx += 1
                                end_i = idx
                                if end_i > start_i:
                                    sx0 = group_evs[start_i].stem_x
                                    sx1 = group_evs[end_i].stem_x
                                else:
                                    # Short stub beam pointing inward
                                    sx0 = group_evs[start_i].stem_x
                                    stub = 9.0 if start_i < len(group_evs) - 1 else -9.0
                                    sx1 = sx0 + stub
                                sy0 = y_start + slope * (sx0 - first_eb.stem_x) + dy_off
                                sy1 = y_start + slope * (sx1 - first_eb.stem_x) + dy_off
                                segments.append((sx0, sy0, sx1, sy1, lvl))
                            idx += 1

                    beam_groups.append(BeamGroup(
                        staff_index=si,
                        measure_index=mi,
                        system_index=sys_idx,
                        stem_up=g_stem_up,
                        event_indices=[eb_i.event_index for eb_i in group_evs],
                        segments=segments,
                    ))

                for eb_i in bar_event_boxes:
                    if not eb_i.is_rest and _beam_level(eb_i.beats) >= 1:
                        grp = int(math.floor(eb_i.beat / group_unit + 1e-6))
                        if run and grp != run_grp:
                            _flush_beam(run)
                            run = [eb_i]
                            run_grp = grp
                        else:
                            run.append(eb_i)
                            run_grp = grp
                    else:
                        _flush_beam(run)
                        run = []
                        run_grp = None
                _flush_beam(run)

    # Resolve ties and slurs across measures and system breaks
    for si, staff in enumerate(score.staves):
        if not staff.voices:
            continue
        open_ties: dict[int, tuple[PitchBox, EventBox]] = {}
        open_slur: EventBox | None = None

        for mi, bar in enumerate(staff.voices[0].measures):
            for ei, ev in enumerate(bar):
                eb = event_lookup.get((si, mi, ei))
                if eb is None or eb.is_rest:
                    open_ties.clear()
                    continue

                # Ties per pitch
                for pb in eb.pitch_boxes:
                    midi = pb.pitch.midi_pitch()
                    if pb.pitch.tie_end and midi in open_ties:
                        start_pb, start_eb = open_ties.pop(midi)
                        curve_up = not start_eb.stem_up
                        y_shift = (-ry - 3.0) if curve_up else (ry + 3.0)
                        if start_eb.system_index == eb.system_index:
                            ties.append(ArcLayout(
                                kind='tie',
                                system_index=eb.system_index,
                                staff_index=si,
                                x0=start_pb.x + rx * 0.6,
                                y0=start_pb.y + y_shift,
                                x1=pb.x - rx * 0.6,
                                y1=pb.y + y_shift,
                                curve_up=curve_up,
                            ))
                        else:
                            s0 = systems[start_eb.system_index]
                            s1 = systems[eb.system_index]
                            ties.append(ArcLayout(
                                kind='tie',
                                system_index=start_eb.system_index,
                                staff_index=si,
                                x0=start_pb.x + rx * 0.6,
                                y0=start_pb.y + y_shift,
                                x1=s0.x1 - 4.0,
                                y1=start_pb.y + y_shift,
                                curve_up=curve_up,
                            ))
                            ties.append(ArcLayout(
                                kind='tie',
                                system_index=eb.system_index,
                                staff_index=si,
                                x0=s1.content_x0 + 2.0,
                                y0=pb.y + y_shift,
                                x1=pb.x - rx * 0.6,
                                y1=pb.y + y_shift,
                                curve_up=curve_up,
                            ))
                    if pb.pitch.tie_start:
                        open_ties[midi] = (pb, eb)

                # Slurs per event
                if ev.slur_start:
                    open_slur = eb
                if ev.slur_end and open_slur is not None:
                    start_eb = open_slur
                    open_slur = None
                    curve_up = True
                    y0 = min(pb.y for pb in start_eb.pitch_boxes) - ry - 8.0
                    y1 = min(pb.y for pb in eb.pitch_boxes) - ry - 8.0
                    if start_eb.system_index == eb.system_index:
                        slurs.append(ArcLayout(
                            kind='slur',
                            system_index=eb.system_index,
                            staff_index=si,
                            x0=start_eb.x,
                            y0=y0,
                            x1=eb.x,
                            y1=y1,
                            curve_up=curve_up,
                        ))
                    else:
                        s0 = systems[start_eb.system_index]
                        s1 = systems[eb.system_index]
                        slurs.append(ArcLayout(
                            kind='slur',
                            system_index=start_eb.system_index,
                            staff_index=si,
                            x0=start_eb.x,
                            y0=y0,
                            x1=s0.x1 - 4.0,
                            y1=y0,
                            curve_up=curve_up,
                        ))
                        slurs.append(ArcLayout(
                            kind='slur',
                            system_index=eb.system_index,
                            staff_index=si,
                            x0=s1.content_x0 + 2.0,
                            y0=y1,
                            x1=eb.x,
                            y1=y1,
                            curve_up=curve_up,
                        ))

    total_height = int(math.ceil(header_h + max(1, len(systems)) * sys_total_h + 24.0))

    return StaffLayout(
        width=render_width,
        height=total_height,
        margin=margin,
        line_gap=line_gap,
        title=score.title,
        key=score.key,
        bpm=score.bpm,
        numerator=score.numerator,
        denominator=score.denominator,
        title_y=28.0,
        meta_y=76.0,
        systems=systems,
        staff_bands=all_staff_bands,
        measure_boxes=measure_boxes,
        event_boxes=event_boxes,
        pitch_boxes=pitch_boxes,
        beam_groups=beam_groups,
        slurs=slurs,
        ties=ties,
        key_sig_glyphs=key_sig_glyphs,
        invalid_measures=invalid_measures,
    )


# ---------------------------------------------------------------------------
# Pure Geometric Vector Drawing Helpers (Pillow)
# ---------------------------------------------------------------------------

def _draw_brace(draw: ImageDraw.ImageDraw, x: float, top_y: float, bottom_y: float, color: str) -> None:
    mid_y = (top_y + bottom_y) * 0.5
    half_h = (bottom_y - top_y) * 0.5
    pts: list[tuple[float, float]] = []
    steps = 36
    for i in range(steps + 1):
        t = i / steps
        y = top_y + (bottom_y - top_y) * t
        # Smooth S-curve peaking outward at mid_y
        u = (y - mid_y) / max(1.0, half_h)  # -1..1
        dx = -11.0 * math.exp(-((abs(u) * 2.4) ** 2)) + 3.0 * (u ** 2)
        pts.append((x + dx, y))
    draw.line(pts, fill=color, width=3, joint='curve')


def _draw_treble_clef(
    draw: ImageDraw.ImageDraw, cx: float, top_y: float, gap: float, color: str
) -> None:
    g_line_y = top_y + 3.0 * gap
    # Vertical backbone slightly slanted
    draw.line(
        [(cx + 2.0, top_y - 1.2 * gap), (cx - 2.0, top_y + 5.1 * gap)],
        fill=color,
        width=2,
    )
    # Top loop
    top_loop = [
        (cx + 2.0, top_y - 1.2 * gap),
        (cx + 7.5, top_y - 0.6 * gap),
        (cx + 5.5, top_y + 0.8 * gap),
        (cx - 4.5, top_y + 1.9 * gap),
    ]
    draw.line(top_loop, fill=color, width=2, joint='curve')
    # Spiral around G4 line
    spiral: list[tuple[float, float]] = []
    for i in range(25):
        ang = -math.pi * 0.8 + (i / 24.0) * (math.pi * 2.1)
        r = gap * (1.05 - 0.55 * (i / 24.0))
        spiral.append((cx + r * math.cos(ang), g_line_y + r * 0.85 * math.sin(ang)))
    draw.line(spiral, fill=color, width=2, joint='curve')
    # Bottom curl dot
    draw.ellipse(
        (cx - 5.5, top_y + 4.8 * gap, cx - 1.0, top_y + 5.2 * gap),
        fill=color,
    )


def _draw_bass_clef(
    draw: ImageDraw.ImageDraw, cx: float, top_y: float, gap: float, color: str
) -> None:
    f_line_y = top_y + 1.0 * gap
    # Ball on F3 line
    draw.ellipse((cx - 7.0, f_line_y - 3.5, cx - 1.0, f_line_y + 2.5), fill=color)
    # Curved hook sweeping up over line 5 and down toward line 1
    hook = [
        (cx - 5.0, f_line_y - 1.0),
        (cx - 3.0, top_y + 0.1 * gap),
        (cx + 3.5, top_y + 0.2 * gap),
        (cx + 6.0, top_y + 1.2 * gap),
        (cx + 3.0, top_y + 2.6 * gap),
        (cx - 5.5, top_y + 3.7 * gap),
    ]
    draw.line(hook, fill=color, width=3, joint='curve')
    # Two dots straddling F3 line
    dot_x = cx + 10.0
    draw.ellipse((dot_x - 2.0, f_line_y - 0.5 * gap - 2.0, dot_x + 2.0, f_line_y - 0.5 * gap + 2.0), fill=color)
    draw.ellipse((dot_x - 2.0, f_line_y + 0.5 * gap - 2.0, dot_x + 2.0, f_line_y + 0.5 * gap + 2.0), fill=color)


def _draw_accidental(
    draw: ImageDraw.ImageDraw, x: float, y: float, alter: int, color: str
) -> None:
    if alter == 1:  # sharp
        draw.line([(x - 2.5, y - 9.0), (x - 2.5, y + 9.0)], fill=color, width=2)
        draw.line([(x + 2.5, y - 10.0), (x + 2.5, y + 8.0)], fill=color, width=2)
        draw.line([(x - 5.5, y - 2.0), (x + 5.5, y - 4.5)], fill=color, width=2)
        draw.line([(x - 5.5, y + 4.5), (x + 5.5, y + 2.0)], fill=color, width=2)
    elif alter == -1:  # flat
        draw.line([(x - 3.0, y - 11.0), (x - 3.0, y + 5.5)], fill=color, width=2)
        belly = [
            (x - 3.0, y - 1.5),
            (x + 2.5, y - 3.5),
            (x + 4.5, y + 0.5),
            (x + 1.5, y + 4.0),
            (x - 3.0, y + 5.5),
        ]
        draw.line(belly, fill=color, width=2, joint='curve')
    elif alter == 0:  # natural
        draw.line([(x - 2.5, y - 10.0), (x - 2.5, y + 4.0)], fill=color, width=2)
        draw.line([(x + 2.5, y - 4.0), (x + 2.5, y + 10.0)], fill=color, width=2)
        draw.line([(x - 2.5, y - 2.5), (x + 2.5, y - 4.0)], fill=color, width=2)
        draw.line([(x - 2.5, y + 4.0), (x + 2.5, y + 2.5)], fill=color, width=2)
    elif alter == 2:  # double sharp
        draw.line([(x - 4.0, y - 4.0), (x + 4.0, y + 4.0)], fill=color, width=2)
        draw.line([(x - 4.0, y + 4.0), (x + 4.0, y - 4.0)], fill=color, width=2)
    elif alter == -2:  # double flat
        _draw_accidental(draw, x - 3.5, y, -1, color)
        _draw_accidental(draw, x + 3.0, y, -1, color)


def _draw_rest(
    draw: ImageDraw.ImageDraw,
    x: float,
    top_y: float,
    gap: float,
    beats: float,
    dots: int,
    color: str,
) -> None:
    if beats >= 3.5:
        # Whole rest hanging under line 4 (top_y + gap)
        draw.rectangle((x - 7.0, top_y + gap, x + 7.0, top_y + gap + gap * 0.48), fill=color)
    elif beats >= 1.99:
        # Half rest sitting on line 3 (top_y + 2 * gap)
        draw.rectangle((x - 7.0, top_y + 2.0 * gap - gap * 0.48, x + 7.0, top_y + 2.0 * gap), fill=color)
    elif beats >= 0.99:
        # Quarter rest zigzag
        pts = [
            (x - 2.5, top_y + 0.7 * gap),
            (x + 3.5, top_y + 1.45 * gap),
            (x - 3.5, top_y + 2.15 * gap),
            (x + 3.0, top_y + 2.85 * gap),
            (x - 2.0, top_y + 3.45 * gap),
            (x + 1.5, top_y + 3.7 * gap),
        ]
        draw.line(pts, fill=color, width=3, joint='curve')
    else:
        # Eighth / sixteenth / 32nd rest
        flags = _beam_level(beats)
        draw.line([(x + 4.0, top_y + 1.3 * gap), (x - 3.0, top_y + 3.4 * gap)], fill=color, width=2)
        for fi in range(max(1, flags)):
            fy = top_y + (1.5 + fi * 0.65) * gap
            fx = x + 3.0 - fi * 2.0
            draw.ellipse((fx - 6.0, fy - 2.5, fx - 1.5, fy + 2.0), fill=color)
            draw.line([(fx - 3.0, fy + 0.5), (fx + 1.0, fy - 1.0)], fill=color, width=2)

    if dots > 0:
        dy = top_y + 1.5 * gap
        for di in range(dots):
            dx = x + 12.0 + di * 6.0
            draw.ellipse((dx - 2.0, dy - 2.0, dx + 2.0, dy + 2.0), fill=color)


def _draw_flag(
    draw: ImageDraw.ImageDraw, stem_x: float, tip_y: float, stem_up: bool, count: int, color: str
) -> None:
    direction = 1.0 if stem_up else -1.0
    for i in range(count):
        y0 = tip_y + i * 6.5 * direction
        pts = [
            (stem_x, y0),
            (stem_x + 7.5, y0 + 5.0 * direction),
            (stem_x + 9.0, y0 + 12.0 * direction),
            (stem_x + 4.0, y0 + 16.5 * direction),
        ]
        draw.line(pts, fill=color, width=2, joint='curve')


def _draw_arc(draw: ImageDraw.ImageDraw, arc: ArcLayout, color: str) -> None:
    span = arc.x1 - arc.x0
    if span < 4.0:
        return
    arch = min(18.0, max(6.0, span * 0.14))
    sign = -1.0 if arc.curve_up else 1.0
    pts: list[tuple[float, float]] = []
    steps = 28
    for i in range(steps + 1):
        t = i / steps
        x = arc.x0 + span * t
        y = arc.y0 + (arc.y1 - arc.y0) * t + sign * arch * math.sin(math.pi * t)
        pts.append((x, y))
    draw.line(pts, fill=color, width=2, joint='curve')


# ---------------------------------------------------------------------------
# Public Pillow Render & PNG Export
# ---------------------------------------------------------------------------

def render_staff_png(
    score: StaffScore,
    bars_per_row: int = 0,
    theme: str = 'light',
    width: int = 1120,
) -> Image.Image:
    """Render a StaffScore to a Pillow RGB Image using pure geometric vector paths."""
    if theme not in SCORE_THEMES:
        raise ValueError(f'Unknown score theme: {theme!r}')
    colors = SCORE_THEMES[theme]
    layout = compute_staff_layout(score, bars_per_row=bars_per_row, width=width)
    im = Image.new('RGB', (layout.width, layout.height), colors['paper'])
    draw = ImageDraw.Draw(im)

    title_font = _font(32)
    meta_font = _font(18)
    time_font = _font(22)
    chord_font = _font(16)
    small_font = _font(13)

    # Header
    draw.text((layout.width // 2, layout.title_y), layout.title, font=title_font, anchor='mt', fill=colors['title'])
    draw.text(
        (layout.margin, layout.meta_y),
        f'Key: {layout.key}   {layout.numerator}/{layout.denominator}   BPM {layout.bpm}',
        font=meta_font,
        fill=colors['meta'],
    )

    # Invalid measure background highlights
    for mb in layout.measure_boxes:
        if mb.is_invalid:
            draw.rounded_rectangle(
                (mb.x0 + 2.0, mb.top_y - 10.0, mb.x1 - 2.0, mb.bottom_y + 10.0),
                radius=6,
                fill=colors['invalid_fill'],
            )

    # Systems: staves, braces, clefs, time signatures
    for sys in layout.systems:
        if sys.brace_x is not None:
            _draw_brace(draw, sys.brace_x, sys.top_y, sys.bottom_y, colors['ink'])
        # Left connecting barline
        draw.line([(sys.x0, sys.top_y), (sys.x0, sys.bottom_y)], fill=colors['barline'], width=2)

        for band in sys.staff_bands:
            for ly in band.line_ys:
                draw.line([(band.x0, ly), (band.x1, ly)], fill=colors['barline'], width=1)
            if band.clef == 'bass':
                _draw_bass_clef(draw, sys.clef_x, band.top_y, layout.line_gap, colors['ink'])
            else:
                _draw_treble_clef(draw, sys.clef_x, band.top_y, layout.line_gap, colors['ink'])
            if sys.time_sig_x is not None:
                draw.text(
                    (sys.time_sig_x, band.top_y + layout.line_gap * 0.9),
                    str(layout.numerator),
                    font=time_font,
                    anchor='mm',
                    fill=colors['ink'],
                )
                draw.text(
                    (sys.time_sig_x, band.top_y + layout.line_gap * 3.1),
                    str(layout.denominator),
                    font=time_font,
                    anchor='mm',
                    fill=colors['ink'],
                )

    # Key signature glyphs (system starts + mid-score key changes)
    for kg in layout.key_sig_glyphs:
        _draw_accidental(draw, kg.x, kg.y, kg.alter, colors['ink'])

    # Measure barlines, measure numbers, and key-change labels
    last_measure_idx = score.measure_count - 1
    for mb in layout.measure_boxes:
        if mb.measure_index == last_measure_idx:
            # Final double barline
            draw.line([(mb.x1 - 6.0, mb.top_y), (mb.x1 - 6.0, mb.bottom_y)], fill=colors['barline'], width=1)
            draw.line([(mb.x1, mb.top_y), (mb.x1, mb.bottom_y)], fill=colors['ink'], width=3)
        else:
            draw.line([(mb.x1, mb.top_y), (mb.x1, mb.bottom_y)], fill=colors['barline'], width=2)
        draw.text(
            (mb.x0 + 4.0, mb.top_y - 18.0),
            str(mb.measure_index + 1),
            font=small_font,
            fill=colors['bar_number'],
        )
        if mb.key_change:
            draw.text(
                (mb.x0 + 24.0, mb.top_y - 18.0),
                f'Key: {mb.key_change}',
                font=small_font,
                fill=colors['key_change'],
            )

    # Events (rests, ledger lines, noteheads, accidentals, dots, stems, flags, symbols)
    for eb in layout.event_boxes:
        sys = layout.systems[eb.system_index]
        band = sys.staff_bands[eb.staff_index]
        if eb.is_rest:
            _draw_rest(draw, eb.x, band.top_y, layout.line_gap, eb.beats, eb.dots, colors['ink'])
            continue

        for lx0, lx1, ly in eb.ledger_lines:
            draw.line([(lx0, ly), (lx1, ly)], fill=colors['ink'], width=1)

        for pb in eb.pitch_boxes:
            if pb.accidental is not None and pb.accidental_x is not None:
                _draw_accidental(draw, pb.accidental_x, pb.y, pb.accidental, colors['ink'])
            bbox = (pb.x - pb.rx, pb.y - pb.ry, pb.x + pb.rx, pb.y + pb.ry)
            if eb.filled_head:
                draw.ellipse(bbox, fill=colors['ink'])
            else:
                draw.ellipse(bbox, fill=colors['paper'], outline=colors['ink'], width=2)
            for dx, dy in pb.dot_positions:
                draw.ellipse((dx - 2.0, dy - 2.0, dx + 2.0, dy + 2.0), fill=colors['ink'])

        if eb.has_stem:
            draw.line([(eb.stem_x, eb.stem_y0), (eb.stem_x, eb.stem_y1)], fill=colors['ink'], width=2)
            if not eb.beamed and eb.flag_count > 0:
                _draw_flag(draw, eb.stem_x, eb.stem_y1, eb.stem_up, eb.flag_count, colors['ink'])

        if eb.chord_symbol and eb.chord_symbol_pos is not None:
            draw.text(
                eb.chord_symbol_pos,
                eb.chord_symbol,
                font=chord_font,
                anchor='mb',
                fill=colors['key_change'],
            )
        if eb.ornament and eb.ornament_pos is not None:
            label = _ORNAMENT_LABELS.get(eb.ornament, eb.ornament)
            draw.text(
                eb.ornament_pos,
                label,
                font=small_font,
                anchor='mb',
                fill=colors['ornament'],
            )

    # Beams
    beam_thickness = 4.0
    for bg in layout.beam_groups:
        half_t = beam_thickness * 0.5
        for x0, y0, x1, y1, _lvl in bg.segments:
            poly = [
                (x0, y0 - half_t),
                (x1, y1 - half_t),
                (x1, y1 + half_t),
                (x0, y0 + half_t),
            ]
            draw.polygon(poly, fill=colors['ink'])

    # Ties & Slurs
    for tie in layout.ties:
        _draw_arc(draw, tie, colors['ink'])
    for slur in layout.slurs:
        _draw_arc(draw, slur, colors['slur'])

    return im


def export_staff_png(
    score: StaffScore,
    path: str | Path,
    bars_per_row: int = 0,
) -> Path:
    """Validate and export a white-background (theme='light') PNG of a StaffScore."""
    score.validate(strict=True)
    im = render_staff_png(score, bars_per_row=bars_per_row, theme='light')
    out = Path(path)
    out.parent.mkdir(parents=True, exist_ok=True)
    im.save(out)
    return out
