"""Opt-in vision-assisted numbered-score transcription using Python stdlib only.

Reuses the exact desktop prompt, token grammar, JSON parsing, and uncertainty
handling without importing the ``openai`` package (Android/Chaquopy safe).
"""
from __future__ import annotations

import base64
import json
import mimetypes
from pathlib import Path
import re
import urllib.error
import urllib.request

from .core import Score, parse_text

PROMPT = """You are transcribing a Chinese numbered notation (简谱) image into an EDITABLE plain-text score.
Read every visible bar line and note, high-octave dots, low-octave dots, underlines, dotted durations, rests.
Return ONLY a JSON object with EXACT keys: title, key, time, bpm, bars, uncertainty.
- title: visible title or 未命名
- key: tonic for scale degree 1 e.g. C, D, Bb
- time: time signature e.g. 4/4
- bpm: integer, use 120 if unreadable
- bars: list of strings, EACH string is one measure's whitespace-delimited note tokens; preserve order
- uncertainty: short text describing ambiguous or untranscribed notation
TOKEN GRAMMAR:
1..7 = scale degrees in octave 4, 0 = one-beat rest, 1' = high 1, 5, = low 5.
1/2 = eighth note, 1/4 = sixteenth, 1. = dotted quarter, 1./2 = dotted eighth.
'-' is one added beat to previous note, and R is a full-measure rest.
Examples for 4/4: "1 2 3 4"; "5/2 6/2 7 1' 0"; "1' - - -"; "R".
For a visual dot ABOVE a note use apostrophe. For a dot FOLLOWING the note use a period.
For beams/underlines: single underline means /2; double underline means /4.
For slur arcs between notes, optionally encode with separate standalone ( and ) tokens; if uncertain, describe it in uncertainty.
Do NOT invent notes or pad missing bars. If unclear, report in uncertainty.
Bar duration must match meter if fully transcribed; count/check beats before returning.
"""

DEFAULT_DEEPSEEK_BASE_URL = "https://api.deepseek.com"
DEFAULT_DEEPSEEK_MODEL = "deepseek-flash"
DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1"
DEFAULT_OPENAI_MODEL = "gpt-4.1-mini"
MAX_IMAGE_BYTES = 20_000_000
ALLOWED_MIMES = ("image/png", "image/jpeg", "image/webp", "image/gif")


def _detect_image_mime(img: Path, raw: bytes) -> str | None:
    """Detect image MIME type from extension or magic bytes (handles Android content cache files)."""
    mime = mimetypes.guess_type(img.name)[0]
    if mime in ALLOWED_MIMES:
        return mime
    if raw[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    if raw[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if len(raw) >= 12 and raw[:4] == b"RIFF" and raw[8:12] == b"WEBP":
        return "image/webp"
    if raw[:6] in (b"GIF87a", b"GIF89a"):
        return "image/gif"
    return None


def _is_local_endpoint(url: str) -> bool:
    lower = url.lower()
    return any(host in lower for host in ("localhost", "127.0.0.1", "10.0.2.2", "192.168.", "10.0."))


def resolve_vision_endpoint(
    api_key: str,
    base_url: str | None = None,
    model: str | None = None,
) -> tuple[str, str, str]:
    """Return ``(api_key, chat_completions_url, model)``. Never logs keys."""
    key = (api_key or "").strip()
    base = (base_url or "").strip()
    chosen_model = (model or "").strip()

    if base:
        if not base.startswith(("http://", "https://")):
            raise ValueError("接口地址必须以 http:// 或 https:// 开头")
        if not key:
            if _is_local_endpoint(base):
                key = "local"
            else:
                raise ValueError("请先在设置中填写图片识谱 API Key")
        if not chosen_model:
            if "api.deepseek.com" in base.lower():
                chosen_model = DEFAULT_DEEPSEEK_MODEL
            elif "api.openai.com" in base.lower():
                chosen_model = DEFAULT_OPENAI_MODEL
            else:
                raise RuntimeError("自定义图片识谱接口请填写模型名称（Model）")
        endpoint = base.rstrip("/")
        if not endpoint.endswith("/chat/completions"):
            if "api.openai.com" in endpoint.lower() and not endpoint.lower().endswith("/v1"):
                endpoint = f"{endpoint}/v1/chat/completions"
            else:
                endpoint = f"{endpoint}/chat/completions"
        return key, endpoint, chosen_model

    if not key:
        raise ValueError("请先在设置中填写图片识谱 API Key 或自定义接口地址")

    # No explicit base_url: choose sensible OpenAI/DeepSeek default.
    if chosen_model.lower().startswith("gpt"):
        endpoint = f"{DEFAULT_OPENAI_BASE_URL}/chat/completions"
        return key, endpoint, chosen_model
    endpoint = f"{DEFAULT_DEEPSEEK_BASE_URL}/chat/completions"
    return key, endpoint, chosen_model or DEFAULT_DEEPSEEK_MODEL


def _extract_message_content(response_json: dict) -> str:
    choices = response_json.get("choices")
    if not isinstance(choices, list) or not choices:
        raise ValueError("识谱接口未返回有效 choices 字段")
    message = choices[0].get("message") or {}
    content = message.get("content")
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        parts = [
            str(part.get("text", ""))
            for part in content
            if isinstance(part, dict) and part.get("type") in ("text", "output_text")
        ]
        return "".join(parts)
    return ""


def _parse_model_json(response_text: str) -> dict:
    cleaned = re.sub(r"^```(?:json)?\s*|\s*```$", "", response_text.strip(), flags=re.I)
    try:
        parsed = json.loads(cleaned)
        if isinstance(parsed, dict):
            return parsed
    except json.JSONDecodeError:
        pass
    # Fallback: locate outermost JSON object if the provider added prose around it.
    start = cleaned.find("{")
    end = cleaned.rfind("}")
    if start != -1 and end > start:
        try:
            parsed = json.loads(cleaned[start : end + 1])
            if isinstance(parsed, dict):
                return parsed
        except json.JSONDecodeError:
            pass
    raise ValueError("Vision model did not return valid JSON. Try another vision-capable model.")


def transcribe_image(
    image_path: str | Path,
    *,
    api_key: str,
    base_url: str | None = None,
    model: str | None = None,
    timeout: float = 90.0,
) -> tuple[Score, str]:
    """Send an image to an OpenAI-compatible Vision Chat Completions endpoint.

    Returns ``(Score, uncertainty_note)``. Rhythm-invalid drafts remain editable.
    """
    img = Path(image_path)
    if not img.is_file():
        raise FileNotFoundError(img)
    raw = img.read_bytes()
    if len(raw) > MAX_IMAGE_BYTES:
        raise ValueError("Image is too large (>20 MB)")
    mime = _detect_image_mime(img, raw)
    if mime not in ALLOWED_MIMES:
        raise ValueError("Use a PNG, JPEG or WEBP image")

    resolved_key, endpoint, chosen_model = resolve_vision_endpoint(api_key, base_url, model)
    uri = f"data:{mime};base64,{base64.b64encode(raw).decode('ascii')}"
    body = {
        "model": chosen_model,
        "messages": [
            {
                "role": "user",
                "content": [
                    {"type": "text", "text": PROMPT},
                    {"type": "image_url", "image_url": {"url": uri, "detail": "high"}},
                ],
            }
        ],
        "temperature": 0,
    }
    req = urllib.request.Request(
        endpoint,
        data=json.dumps(body, ensure_ascii=False).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            "Authorization": f"Bearer {resolved_key}",
            "User-Agent": "MelodyNotationAndroid/0.5.10",
        },
        method="POST",
    )

    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            resp_bytes = resp.read()
    except urllib.error.HTTPError as exc:
        detail = ""
        try:
            err_body = exc.read().decode("utf-8", errors="replace")
            err_obj = json.loads(err_body)
            if isinstance(err_obj, dict) and isinstance(err_obj.get("error"), dict):
                detail = str(err_obj["error"].get("message") or "")
            elif err_body:
                detail = err_body[:240]
        except Exception:
            detail = ""
        msg = f"识谱接口请求失败（HTTP {exc.code}）"
        if detail:
            msg += f"：{detail}"
        raise RuntimeError(msg) from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"无法连接识谱接口：{exc.reason}") from exc

    try:
        response_json = json.loads(resp_bytes.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise RuntimeError("识谱接口返回了非 JSON 响应") from exc

    response_text = _extract_message_content(response_json)
    payload = _parse_model_json(response_text)

    bars = payload.get("bars")
    if not isinstance(bars, list) or not bars or not all(isinstance(b, str) for b in bars):
        raise ValueError("Vision output must include a nonempty bars string list")

    text = (
        f"title: {payload.get('title', '未命名')}\n"
        f"key: {payload.get('key', 'C')}\n"
        f"time: {payload.get('time', '4/4')}\n"
        f"bpm: {payload.get('bpm', 120)}\n"
        f"notes:\n| " + " | ".join(bars) + " |\n"
    )
    score = parse_text(text, strict=False)
    problems = score.validate(strict=False)
    notes = str(payload.get("uncertainty", "")).strip()
    if problems:
        notes += ("; " if notes else "") + "节拍待校对：" + "; ".join(problems)
    return score, notes
