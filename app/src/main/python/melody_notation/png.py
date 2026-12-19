"""Editable, hit-testable jianpu renderer shared by PNG export and Android UI.

All coordinates are in the original PIL image; UI scales the image and hitboxes together.
Android system fonts are discovered dynamically across /system/fonts, /system_ext/fonts,
and /product/fonts, followed by desktop fallbacks.
"""
from __future__ import annotations

from functools import lru_cache
from math import floor, pi, sin, sqrt
from pathlib import Path
import os
from PIL import Image, ImageDraw, ImageFont
from .core import Score

FONTS = [
    # Common Android CJK font paths across AOSP / Pixel / Xiaomi / Huawei / Samsung
    '/system/fonts/NotoSansSC-Regular.otf',
    '/system/fonts/NotoSansCJK-Regular.ttc',
    '/system/fonts/NotoSansCJKsc-Regular.otf',
    '/system/fonts/NotoSerifCJK-Regular.ttc',
    '/system/fonts/DroidSansFallbackFull.ttf',
    '/system/fonts/DroidSansFallback.ttf',
    '/system/fonts/MiSansVF.ttf',
    '/system/fonts/MiSans-Regular.ttf',
    '/system/fonts/HarmonyOS_Sans_SC.ttf',
    '/system/fonts/HYQiHei_55S.ttf',
    '/system/fonts/SEC-CJK-Regular.ttf',
    '/system/fonts/Roboto-Regular.ttf',
    'C:/Windows/Fonts/msyh.ttc',
    'C:/Windows/Fonts/simhei.ttf',
    '/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc',
    '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',
    '/System/Library/Fonts/PingFang.ttc',
]

_CJK_FONT_HINTS = (
    'cjk', 'hans', 'sanssc', 'sans-sc', 'serifsc', 'fallback',
    'misans', 'harmonyos', 'pingfang', 'hei', 'song', 'kai', 'sourcehan',
)


@lru_cache(maxsize=1)
def _discover_cjk_font_paths() -> tuple[str, ...]:
    found: list[str] = []
    for folder in ('/system/fonts', '/system_ext/fonts', '/product/fonts'):
        root = Path(folder)
        if not root.is_dir():
            continue
        try:
            for entry in sorted(root.iterdir(), key=lambda p: p.name.casefold()):
                if not entry.is_file():
                    continue
                low = entry.name.lower()
                if not low.endswith(('.ttf', '.otf', '.ttc')):
                    continue
                if any(hint in low for hint in _CJK_FONT_HINTS):
                    found.append(str(entry))
        except OSError:
            continue
    return tuple(found)


@lru_cache(maxsize=16)
def _font(size: int):
    custom = os.environ.get('MELODY_FONT')
    candidates: list[str] = []
    if custom:
        candidates.append(custom)
    # Check explicit CJK fonts first, then dynamically discovered Android CJK fonts,
    # then non-CJK fallbacks like Roboto/DejaVu.
    cjk_explicit = [
        p for p in FONTS
        if any(h in p.lower() for h in _CJK_FONT_HINTS) or p.endswith(('msyh.ttc', 'simhei.ttf'))
    ]
    candidates.extend(cjk_explicit)
    candidates.extend(_discover_cjk_font_paths())
    candidates.extend(p for p in FONTS if p not in cjk_explicit)

    seen: set[str] = set()
    for path in candidates:
        if not path or path in seen:
            continue
        seen.add(path)
        if Path(path).exists():
            try:
                return ImageFont.truetype(path, size)
            except OSError:
                continue
    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


SCORE_THEMES = {
    'light': {
        'paper': '#FFFFFF', 'title': '#171F2C', 'ink': '#152238',
        'octave': '#12233A', 'meta': '#475569', 'muted': '#64748B',
        'barline': '#485569', 'bar_number': '#94A3B8',
        'slur': '#54547A', 'ornament': '#2563A6', 'key_change': '#2878A4',
        'selected_fill': '#D7F3FF', 'selected_line': '#1486C8',
        'invalid_fill': '#FFF2F0', 'invalid_ink': '#B42318',
    },
    'dark': {
        'paper': '#293544', 'title': '#F2F6FA', 'ink': '#EBF2FA',
        'octave': '#DAE8F5', 'meta': '#BBCBDD', 'muted': '#AABACC',
        'barline': '#91A3B7', 'bar_number': '#95A9C0',
        'slur': '#A7BCE4', 'ornament': '#97CAFF', 'key_change': '#8BC7EC',
        'selected_fill': '#36536B', 'selected_line': '#8BCBFF',
        'invalid_fill': '#563842', 'invalid_ink': '#FFB1B6',
    },
    'beige': {
        'paper': '#FAF6EB', 'title': '#352E26', 'ink': '#342C24',
        'octave': '#514336', 'meta': '#77644F', 'muted': '#887764',
        'barline': '#786A5A', 'bar_number': '#9B8D7B',
        'slur': '#84694C', 'ornament': '#966F47', 'key_change': '#8D633C',
        'selected_fill': '#EADCC6', 'selected_line': '#9C7652',
        'invalid_fill': '#F7DEDA', 'invalid_ink': '#A43D3A',
    },
    'olive': {
        'paper': '#F1F3E8', 'title': '#30382B', 'ink': '#293529',
        'octave': '#40523A', 'meta': '#61715A', 'muted': '#74826C',
        'barline': '#74816B', 'bar_number': '#8D9A83',
        'slur': '#617B50', 'ornament': '#4E714A', 'key_change': '#557047',
        'selected_fill': '#DDE7CB', 'selected_line': '#64794B',
        'invalid_fill': '#F3DFDA', 'invalid_ink': '#A34842',
    },
}


def _curve(draw, p0, p1, color='#54547a', width=3):
    x0, y0 = p0
    x1, y1 = p1
    if x1 - x0 < 10:
        return
    xy = []
    for i in range(41):
        t = i / 40
        xy.append((x0 + (x1 - x0) * t, y0 + (y1 - y0) * t - 17 * sin(pi * t)))
    draw.line(xy, fill=color, width=width, joint='curve')


def _note_spacing_weight(beats: float) -> float:
    return max(0.75, sqrt(max(0.125, float(beats))))


def _bar_min_width(bar) -> float:
    if not bar:
        return 215.0
    weight_sum = sum(_note_spacing_weight(n.beats) for n in bar)
    return max(215.0, 36.0 + 62.0 * max(float(len(bar)), weight_sum))


def score_measure_layout(score: Score, bars_per_row: int, width: int,
                         margin: int = 68) -> tuple[list[tuple[int, float, float]], int, int]:
    """Lay out measures per row.

    ``bars_per_row == 0`` enables density-based Auto Wrap (up to 4 bars/row
    within ``width``, wrapping earlier when bars are dense).
    ``1..8`` lays out an explicit fixed number of measures on each full system.
    """
    if not 0 <= bars_per_row <= 8:
        raise ValueError('bars_per_row should be 0..8')
    widths = [_bar_min_width(bar) for bar in score.measures]
    target_inside = float(width - 2 * margin)

    if bars_per_row == 0:
        max_auto_bars = 4
        systems: list[list[int]] = []
        current: list[int] = []
        current_used = 0.0
        for idx, bar_w in enumerate(widths):
            if current and (len(current) >= max_auto_bars or current_used + bar_w > target_inside):
                systems.append(current)
                current = [idx]
                current_used = bar_w
            else:
                current.append(idx)
                current_used += bar_w
        if current:
            systems.append(current)
    else:
        systems = [
            list(range(start, min(start + bars_per_row, len(widths))))
            for start in range(0, len(widths), bars_per_row)
        ]

    inside = max(
        target_inside,
        max((sum(widths[i] for i in system) for system in systems), default=0.0),
    )
    render_width = int(round(inside + 2 * margin))
    positions: list[tuple[int, float, float]] = [(0, 0.0, 0.0)] * len(widths)
    row_cap = 4 if bars_per_row == 0 else bars_per_row

    for row_no, system in enumerate(systems):
        used = sum(widths[i] for i in system)
        is_last = row_no == len(systems) - 1
        if not is_last or len(system) >= row_cap or len(systems) == 1:
            available = inside
        else:
            available = min(inside, max(used, inside * len(system) / row_cap))
        extra = max(0.0, available - used)
        weights = [max(1.0, sum(_note_spacing_weight(n.beats) for n in score.measures[i])) for i in system]
        weight_total = sum(weights)
        x = float(margin)
        for k, index in enumerate(system):
            measure_width = widths[index] + extra * weights[k] / weight_total
            right = x + measure_width
            positions[index] = (row_no, x, right)
            x = right
    return positions, max(1, len(systems)), render_width


def _duration_lines(beats: float) -> tuple[int, ...]:
    count = 0 if beats >= 1 else (1 if beats >= .5 else (2 if beats >= .25 else 3))
    return tuple(92 + 7 * i for i in range(count))


def _low_octave_dots(octave: int) -> tuple[int, ...]:
    return tuple(122 + 11 * i for i in range(min(3, max(0, -octave))))


def render_score(score: Score, bars_per_row: int = 3, selected: tuple[int, int] | None = None,
                 width: int = 1440, theme: str = 'light'):
    """Return (PIL Image, [(bar_no, note_no, (x0,y0,x1,y1)), ...])."""
    if theme not in SCORE_THEMES:
        raise ValueError(f'Unknown score theme: {theme!r}')
    colors = SCORE_THEMES[theme]
    if not 0 <= bars_per_row <= 8:
        raise ValueError('bars_per_row should be 0..8')
    if width < 800:
        raise ValueError('width must be >= 800')
    margin = 68
    row_h = 207
    measure_positions, total_rows, width = score_measure_layout(score, bars_per_row, width, margin)
    height = 192 + total_rows * row_h + 35
    im = Image.new('RGB', (width, height), colors['paper'])
    draw = ImageDraw.Draw(im)
    title_font, body, meta, small = _font(46), _font(36), _font(24), _font(18)
    draw.text((width // 2, 42), score.title, font=title_font, anchor='mt', fill=colors['title'])
    draw.text((margin, 114), f'1 = {score.key.upper()}     {score.numerator}/{score.denominator}     BPM = {score.bpm}',
              font=meta, fill=colors['meta'])
    draw.text((width - margin, 119), '点击音符编辑', font=small, anchor='ra', fill=colors['muted'])
    hitboxes = []
    locs = {}
    invalid_bars = set()
    ornament_symbols = {
        'tr': 'tr', 'mordent': 'm', 'lower_mordent': 'm-',
        'turn': '~', 'staccato': '·', 'accent': '>',
        'tenuto': '-', 'tremolo': '///',
    }

    for mi, bar in enumerate(score.measures):
        if bar and abs(sum(n.beats for n in bar) - score.beats_per_bar) > 1e-5:
            invalid_bars.add(mi + 1)
        row, left, right = measure_positions[mi]
        cw = right - left
        top = 184 + row * row_h
        if mi + 1 in score.key_changes:
            draw.text((left + 8, top - 17), f'转 1={score.key_changes[mi + 1]}',
                      font=small, fill=colors['key_change'])
        if mi + 1 in invalid_bars:
            draw.rounded_rectangle((left + 4, top + 16, right - 4, top + 154), radius=10, fill=colors['invalid_fill'])
        draw.line((left, top + 27, left, top + 147), fill=colors['barline'], width=2)
        draw.line((right, top + 27, right, top + 147), fill=colors['barline'], width=2)

        usable = max(32.0, cw - 36.0)
        weights = [_note_spacing_weight(n.beats) for n in bar]
        total_weight = sum(weights) if weights else 1.0
        slot_cursor = left + 18.0
        beat_cursor = 0.0
        beam_entries: list[tuple[float, float, float, int]] = []

        for ni, n in enumerate(bar, 1):
            slot_w = usable * (weights[ni - 1] / total_weight)
            slot_left = slot_cursor
            slot_right = slot_cursor + slot_w
            slot_cursor = slot_right

            beats = n.beats
            dash_count = (
                int(round(beats)) - 1
                if beats >= 2.0 and abs(beats - round(beats)) < 1e-5
                else 0
            )
            dash_xs: list[float] = []
            if dash_count > 0:
                cols = 1 + dash_count
                sub_w = slot_w / cols
                cx = slot_left + sub_w * 0.5
                dash_xs = [slot_left + sub_w * (d + 0.5) for d in range(1, cols)]
                x0 = max(slot_left + 1.0, cx - 26.0)
                x1 = min(slot_right - 1.0, dash_xs[-1] + 18.0)
            else:
                cx = slot_left + slot_w * 0.5
                boxw = max(24.0, min(52.0, slot_w * 0.88))
                x0 = max(slot_left + 1.0, cx - boxw * 0.5)
                x1 = min(slot_right - 1.0, cx + boxw * 0.5)
            bounds = (x0, top + 29, x1, top + 149)

            if selected == (mi + 1, ni):
                draw.rounded_rectangle(
                    (bounds[0] - 2, bounds[1] - 4, bounds[2] + 2, bounds[3] + 4),
                    radius=8, fill=colors['selected_fill'], outline=colors['selected_line'], width=3,
                )
            if n.ornament:
                draw.text((cx + 19, top + 12), ornament_symbols.get(n.ornament, n.ornament),
                          font=small, anchor='lt', fill=colors['ornament'])
            label = str(n.degree)
            if n.accidental == 1:
                label = '#' + label
            if n.accidental == -1:
                label = 'b' + label
            draw.text((cx, top + 46), label, font=body, anchor='mt', fill=colors['ink'])
            if n.octave > 0:
                for i in range(min(3, n.octave)):
                    draw.ellipse((cx - 3, top + 31 - 10 * i, cx + 3, top + 37 - 10 * i), fill=colors['octave'])
            elif n.octave < 0:
                for y in _low_octave_dots(n.octave):
                    draw.ellipse((cx - 3, top + y - 3, cx + 3, top + y + 3), fill=colors['octave'])

            if beats in (.375, .75, 1.5, 1.75, .875):
                draw.ellipse((cx + 17, top + 66, cx + 23, top + 72), fill=colors['ink'])
            if dash_xs:
                dash_half = max(5.0, min(9.0, (slot_w / (1 + dash_count)) * 0.24))
                for dx in dash_xs:
                    draw.line((dx - dash_half, top + 66, dx + dash_half, top + 66), fill=colors['ink'], width=3)

            u_count = len(_duration_lines(beats))
            beam_entries.append((cx, beat_cursor, beat_cursor + beats, u_count))
            beat_cursor += beats

            locs[(mi + 1, ni)] = (cx, top + 18, row)
            hitboxes.append((mi + 1, ni, bounds))

        # Beat-group beaming: draw per-note underlines and connect adjacent <1 beat
        # notes sharing the same integer beat group, leaving clear beat-boundary gaps.
        for idx_in_bar, (cx_i, b_start, b_end, u_count) in enumerate(beam_entries):
            for lvl in range(u_count):
                y = top + 92 + 7 * lvl
                draw.line((cx_i - 13, y, cx_i + 13, y), fill=colors['ink'], width=2)
            if idx_in_bar > 0:
                prev_cx, prev_start, prev_end, prev_u = beam_entries[idx_in_bar - 1]
                prev_group = int(floor(prev_start + 1e-6))
                curr_group = int(floor(b_start + 1e-6))
                same_beat = (
                    prev_group == curr_group
                    and prev_end <= prev_group + 1.0 + 1e-6
                    and b_end <= curr_group + 1.0 + 1e-6
                )
                shared = min(prev_u, u_count)
                if same_beat and shared > 0:
                    for lvl in range(shared):
                        y = top + 92 + 7 * lvl
                        draw.line((prev_cx - 13, y, cx_i + 13, y), fill=colors['ink'], width=2)

        draw.text((right - 10, top + 172), f'{mi + 1}', font=small, anchor='ra', fill=colors['bar_number'])
        if mi + 1 in invalid_bars:
            draw.text((left + 9, top + 173), '节拍不匹配', font=small, fill=colors['invalid_ink'])

    slur_start = None
    for pos in locs:
        n = score.measures[pos[0] - 1][pos[1] - 1]
        if n.slur_start:
            slur_start = pos
        if n.slur_end and slur_start is not None:
            x0, y0, r0 = locs[slur_start]
            x1, y1, r1 = locs[pos]
            if r0 == r1:
                _curve(draw, (x0 - 8, y0), (x1 + 8, y1), color=colors['slur'])
            else:
                for row in range(r0, r1 + 1):
                    y = 184 + row * row_h + 18
                    start_x = x0 - 8 if row == r0 else margin + 15
                    end_x = x1 + 8 if row == r1 else width - margin - 15
                    _curve(draw, (start_x, y), (end_x, y), color=colors['slur'])
            slur_start = None
    if invalid_bars:
        draw.text((margin, height - 29), '红色小节表示拍数未对齐：请调整音符时值后再导出。',
                  font=small, fill=colors['invalid_ink'])
    return im, hitboxes


def export_png(score: Score, path: str | Path, bars_per_row: int = 4,
               theme: str = 'light') -> Path:
    """Export a printable light PNG by default."""
    score.validate(strict=True)
    image, _ = render_score(score, bars_per_row=bars_per_row, theme=theme)
    out = Path(path)
    out.parent.mkdir(parents=True, exist_ok=True)
    image.save(out)
    return out
