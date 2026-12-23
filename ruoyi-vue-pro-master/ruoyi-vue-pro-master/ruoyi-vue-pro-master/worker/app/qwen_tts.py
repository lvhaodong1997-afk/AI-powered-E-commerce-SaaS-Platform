from __future__ import annotations

import json
import os
import re
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from time import monotonic
from urllib.parse import urlsplit


STANDARD = "qwen3-tts-flash"
LANGUAGES = dict(zh="Chinese", en="English", de="German", it="Italian", pt="Portuguese",
                 es="Spanish", ja="Japanese", ko="Korean", fr="French", ru="Russian")
MAX_SEGMENT = 600
MAX_AUDIO_BYTES = 32 * 1024 * 1024


class QwenTtsError(RuntimeError):
    def __init__(self, message: str, status: int = 502):
        super().__init__(message)
        self.status = status


def credentials() -> tuple[str, str]:
    key = os.getenv("QWEN_TTS_API_KEY", "").strip()
    directory = os.getenv("CREDENTIALS_DIRECTORY")
    if not key and directory:
        key = (Path(directory) / "qwen-tts-key").read_text(encoding="utf-8").strip()
    if not key:
        raise QwenTtsError("Qwen TTS API key is not configured", 503)
    endpoint = os.getenv("QWEN_TTS_ENDPOINT", "bailian-beijing").strip()
    if endpoint == "qianwen-beijing":
        return key, "https://cn-beijing.maas.qianwenaiapi.com"
    if endpoint != "bailian-beijing":
        raise QwenTtsError("Invalid Qwen TTS endpoint profile", 503)
    workspace = os.getenv("QWEN_TTS_WORKSPACE_ID", "").strip()
    if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,62}", workspace):
        raise QwenTtsError("Qwen TTS Beijing workspace is not configured", 503)
    return key, f"https://{workspace}.cn-beijing.maas.aliyuncs.com"


def split_text(text: str) -> list[str]:
    if not text.strip():
        raise QwenTtsError("Qwen TTS text is empty", 422)
    segments = []
    while len(text) > MAX_SEGMENT:
        window = text[:MAX_SEGMENT]
        boundary = max((m.end() for m in re.finditer(r"[\u3002\uff01\uff1f\uff1b.!?;\n]", window)), default=0)
        if boundary < MAX_SEGMENT // 2:
            boundary = max((m.end() for m in re.finditer(r"\s", window)), default=0)
        boundary = boundary if boundary >= MAX_SEGMENT // 2 else MAX_SEGMENT
        segments.append(text[:boundary])
        text = text[boundary:]
    if text:
        segments.append(text)
    return segments


def _timeout(deadline: float, maximum: float = 40) -> float:
    remaining = deadline - monotonic()
    if remaining < 1:
        raise QwenTtsError("Qwen TTS processing deadline exceeded", 504)
    return min(maximum, remaining)


def _synthesize(session, key, base_url, voice, text, deadline):
    speech = {"text": text, "voice": voice["voiceId"], "language_type": LANGUAGES[voice["language"]]}
    path = "/api/v1/services/aigc/multimodal-generation/generation"
    with session.post(base_url + path, json={"model": STANDARD, "input": speech},
                      headers={"Authorization": f"Bearer {key}"}, allow_redirects=False,
                      timeout=(5, _timeout(deadline))) as response:
        if response.status_code == 429:
            raise QwenTtsError("Qwen TTS rate limit exceeded", 429)
        if not 200 <= response.status_code < 300:
            raise QwenTtsError(f"Qwen TTS provider rejected the request (HTTP {response.status_code})")
        payload = response.json()
    audio_url = ((payload.get("output") or {}).get("audio") or {}).get("url")
    if not isinstance(audio_url, str) or not audio_url:
        raise QwenTtsError("Qwen TTS did not return audio")
    return audio_url, payload.get("request_id")


def _download(session, url, path, deadline, budget):
    parsed = urlsplit(url)
    if (parsed.scheme not in ("http", "https") or parsed.username or parsed.password or parsed.port not in (443, None)
            or not re.fullmatch(r"[a-z0-9-]+\.oss-[a-z0-9-]+\.aliyuncs\.com", parsed.hostname or "")):
        raise QwenTtsError("Qwen TTS returned an unexpected audio URL")
    url = parsed._replace(scheme="https").geturl()
    size = 0
    with session.get(url, stream=True, allow_redirects=False, timeout=(5, _timeout(deadline))) as response:
        if response.status_code != 200:
            raise QwenTtsError("Qwen TTS audio download failed")
        with path.open("wb") as dest:
            for data in response.iter_content(64 * 1024):
                _timeout(deadline)
                size += len(data)
                if size > budget:
                    raise QwenTtsError("Qwen TTS returned too much audio data")
                dest.write(data)
    if not size:
        raise QwenTtsError("Qwen TTS returned an empty audio file")
    return size


def _join_audio(directory, paths, deadline):
    manifest = directory / "segments.txt"
    manifest.write_text("".join(f"file '{path.name}'\n" for path in paths), encoding="ascii")
    output = directory / "voice.mp3"
    subprocess.run(
        ["ffmpeg", "-nostdin", "-loglevel", "error", "-protocol_whitelist", "file",
         "-f", "concat", "-safe", "1", "-i", str(manifest), "-vn", "-ac", "1", "-ar", "32000",
         "-b:a", "128k", str(output)], check=True, capture_output=True, timeout=_timeout(deadline, 30),
    )
    return output


def run(payload):
    import requests

    text = payload["text"]
    if len(text) > 10000 or payload["language"] not in LANGUAGES:
        raise QwenTtsError("Invalid TTS request", 422)
    voice = {"voiceId": payload["voice"], "language": payload["language"]}
    key, base_url = credentials()
    segments = split_text(text)
    deadline = monotonic() + 165
    with TemporaryDirectory(prefix="tk-qwen-") as tmp, requests.Session() as session:
        directory = Path(tmp)
        paths, budget = [], MAX_AUDIO_BYTES
        for index, segment in enumerate(segments):
            if not segment.strip():
                continue
            url, _ = _synthesize(session, key, base_url, voice, segment, deadline)
            path = directory / f"{index}.wav"
            budget -= _download(session, url, path, deadline, budget)
            paths.append(path)
        output = _join_audio(directory, paths, deadline)
        if not 0 < output.stat().st_size <= MAX_AUDIO_BYTES:
            raise QwenTtsError("Invalid encoded audio size")
        return output.read_bytes()


if __name__ == "__main__":
    try:
        sys.stdout.buffer.write(run(json.load(sys.stdin.buffer)))
    except QwenTtsError as error:
        sys.exit(29 if error.status == 429 else 1)
    except Exception:
        # Do not print a provider request, signed URL or narration in service logs.
        sys.exit(1)
