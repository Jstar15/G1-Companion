import json
import mimetypes
import urllib.request
import uuid
from pathlib import Path

BASE_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\data")
LOCAL_PROPS = Path(r"C:\Users\Jordan\workspace\G1-Companion\local.properties")


def read_api_key():
    if not LOCAL_PROPS.exists():
        raise RuntimeError("local.properties not found")
    for line in LOCAL_PROPS.read_text(encoding="utf-8").splitlines():
        if line.strip().startswith("OPENAI_API_KEY="):
            val = line.split("=", 1)[1].strip().strip('"')
            if val:
                return val
    raise RuntimeError("OPENAI_API_KEY not found in local.properties")


def fmt_srt_ts(sec):
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = int(sec % 60)
    ms = int(round((sec - int(sec)) * 1000))
    if ms >= 1000:
        s += 1
        ms -= 1000
    return f"{h:02d}:{m:02d}:{s:02d},{ms:03d}"


def whisper_transcribe_wav(wav_path: Path, api_key: str):
    boundary = f"----WebKitFormBoundary{uuid.uuid4().hex}"
    fields = {
        "model": "whisper-1",
        "language": "th",
        "response_format": "verbose_json",
        "timestamp_granularities[]": "segment",
    }
    body = bytearray()
    for name, value in fields.items():
        body.extend(f"--{boundary}\r\n".encode())
        body.extend(f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode())
        body.extend(f"{value}\r\n".encode())

    body.extend(f"--{boundary}\r\n".encode())
    body.extend(f'Content-Disposition: form-data; name="file"; filename="{wav_path.name}"\r\n'.encode())
    body.extend(b"Content-Type: audio/wav\r\n\r\n")
    body.extend(wav_path.read_bytes())
    body.extend(b"\r\n")
    body.extend(f"--{boundary}--\r\n".encode())

    req = urllib.request.Request(
        "https://api.openai.com/v1/audio/transcriptions",
        data=bytes(body),
        headers={
            "Authorization": f"Bearer {api_key}",
            "Content-Type": f"multipart/form-data; boundary={boundary}",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=120) as resp:
        return json.loads(resp.read().decode("utf-8"))


def find_env(ts, segments):
    for seg in segments:
        if seg["start_sec"] <= ts <= seg["end_sec"]:
            return seg["environment"]
    return "gap"


def main():
    api_key = read_api_key()
    manifest_path = BASE_DIR / "baseline_thai_mix.json"
    wav_path = BASE_DIR / "baseline_thai_mix_16k.wav"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

    print("Transcribing baseline_thai_mix_16k.wav with OpenAI whisper-1 (Thai)...", flush=True)
    result = whisper_transcribe_wav(wav_path, api_key)

    cues = []
    for seg in result.get("segments", []):
        txt = seg.get("text", "").strip()
        if not txt:
            continue
        start = round(float(seg["start"]), 3)
        end = round(float(seg["end"]), 3)
        mid = (start + end) / 2.0
        env = find_env(mid, manifest["segments"])
        cues.append({
            "start": start,
            "end": end,
            "text": txt,
            "environment": env,
        })

    # Update per-segment cue counts
    for s in manifest["segments"]:
        s["cue_count"] = sum(1 for c in cues if c["environment"] == s["environment"])

    manifest["transcript_source"] = "openai-whisper-1"
    manifest["transcript"] = cues
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    srt_path = BASE_DIR / "baseline_thai_mix.srt"
    srt_lines = [
        f"{i}\n{fmt_srt_ts(c['start'])} --> {fmt_srt_ts(c['end'])}\n[{c['environment']}] {c['text']}\n"
        for i, c in enumerate(cues, 1)
    ]
    srt_path.write_text("\n".join(srt_lines), encoding="utf-8")

    print(f"[OK] Saved {len(cues)} clean Thai transcript segments across environments:")
    for s in manifest["segments"]:
        print(f"  - {s['label']} ({s['start_sec']:.1f}s - {s['end_sec']:.1f}s): {s['cue_count']} segments")


if __name__ == "__main__":
    main()
