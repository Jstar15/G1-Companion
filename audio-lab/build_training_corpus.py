import json
import re
import subprocess
import sys
import wave
from pathlib import Path
import numpy as np

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

BASE_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\data\corpus")
RAW_DIR = BASE_DIR / "raw"
RAW_DIR.mkdir(parents=True, exist_ok=True)
SR = 16_000

# 7 distinct clean Thai speakers (male + female + news + heavy podcast dialogue) for studio-clean ground-truth Thai speech
CLEAN_SPEECH_SOURCES = [
    ("sp1_male_std", "XJIZyCYvQx8", 360, 75),
    ("sp2_male_sec", "wLkZRa5eNyI", 360, 75),
    ("sp3_fem_bestie", "dQNOFhxdycA", 240, 75),
    ("sp4_mixed_woody", "5QmaVImK37w", 300, 75),
    ("sp5_news_thaipbs", "6pw74gl4kww", 600, 75),
    ("sp6_pod_8min", "Cu-9xYjwwr4", 360, 75),
    ("sp7_pod_mm", "Wo9DHyqrKGw", 360, 75),
]

# 3 real background noise / music beds (90s each)
NOISE_SOURCES = [
    ("street", "qN_wGh1BmO0", 120, 90),
    ("cafe", "qU8o3_T5y5M", 300, 90),
    ("music", "KjPFFGhK46s", 300, 90),
]


def fmt_ts(sec: float) -> str:
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = sec % 60
    return f"{h:02d}:{m:02d}:{s:06.3f}"


def run(cmd, check=True):
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and res.returncode != 0:
        raise RuntimeError(f"Failed ({res.returncode}): {' '.join(cmd)}\n{res.stderr[-600:]}")
    return res


def download_wav_slice(name: str, vid: str, start_sec: int, dur_sec: int) -> Path:
    out_wav = RAW_DIR / f"{name}_{vid}.wav"
    if out_wav.exists() and out_wav.stat().st_size > 100_000:
        print(f"[CACHE] {out_wav.name}", flush=True)
        return out_wav

    tmp_audio = RAW_DIR / f"{name}_{vid}.m4a"
    section = f"*{fmt_ts(start_sec)}-{fmt_ts(start_sec + dur_sec)}"
    url = f"https://www.youtube.com/watch?v={vid}"
    run([
        "yt-dlp",
        "--js-runtimes", "node",
        "-f", "ba/b",
        "--download-sections", section,
        "--force-keyframes-at-cuts",
        "-o", str(tmp_audio),
        url,
    ])
    # yt-dlp might add another extension if m4a unavailable; locate matching file
    downloaded = tmp_audio if tmp_audio.exists() else next(RAW_DIR.glob(f"{name}_{vid}.*"))
    run([
        "ffmpeg", "-y",
        "-i", str(downloaded),
        "-vn", "-acodec", "pcm_s16le", "-ar", str(SR), "-ac", "1",
        str(out_wav),
    ])
    if downloaded != out_wav and downloaded.exists():
        downloaded.unlink(missing_ok=True)
    print(f"[OK] Downloaded {out_wav.name} ({out_wav.stat().st_size // 1024} KB)", flush=True)
    return out_wav


def read_wav_16k(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as wf:
        raw = wf.readframes(wf.getnframes())
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


def write_wav_16k(path: Path, samples: np.ndarray):
    clipped = np.clip(samples * 32767.0, -32768, 32767).astype(np.int16)
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SR)
        wf.writeframes(clipped.tobytes())


def to_sec(ts: str) -> float:
    h, m, rest = ts.split(":")
    s, ms = rest.replace(".", ",").split(",")
    return int(h) * 3600 + int(m) * 60 + int(s) + int(ms) / 1000.0


def download_th_srt(name: str, vid: str) -> Path | None:
    existing = list(RAW_DIR.glob(f"{name}_{vid}*.th.srt"))
    if existing:
        return existing[0]
    url = f"https://www.youtube.com/watch?v={vid}"
    run([
        "yt-dlp",
        "--skip-download",
        "--write-sub",
        "--write-auto-sub",
        "--sub-lang", "th",
        "--sub-format", "srt",
        "-o", str(RAW_DIR / f"{name}_{vid}"),
        url,
    ], check=False)
    found = list(RAW_DIR.glob(f"{name}_{vid}*.th.srt"))
    return found[0] if found else None


def load_srt_segments(srt_path: Path, slice_start: float, slice_dur: float) -> list[dict]:
    raw = srt_path.read_text(encoding="utf-8", errors="replace")
    blocks = re.split(r"\r?\n\r?\n+", raw.strip())
    segs: list[dict] = []
    slice_end = slice_start + slice_dur
    for b in blocks:
        lines = [ln.strip() for ln in b.splitlines() if ln.strip()]
        if len(lines) < 3 or "-->" not in lines[1]:
            continue
        a_s, b_s = [p.strip().split()[0] for p in lines[1].split("-->")]
        s0, s1 = to_sec(a_s), to_sec(b_s)
        if s1 <= slice_start or s0 >= slice_end:
            continue
        txt = re.sub(r"<[^>]+>", "", " ".join(lines[2:])).strip()
        txt = re.sub(r"\[[^\]]*\]", "", txt).strip()
        if txt and (not segs or txt != segs[-1]["text"]):
            segs.append({
                "start": max(0.0, s0 - slice_start),
                "end": min(slice_dur, s1 - slice_start),
                "text": txt,
            })
    return segs


def main():
    print("=== 1. Downloading 3 real background noise/music beds ===", flush=True)
    noise_map = {}
    for key, vid, start_sec, dur_sec in NOISE_SOURCES:
        wav_p = download_wav_slice(f"noise_{key}", vid, start_sec, dur_sec)
        noise_map[key] = str(wav_p)

    print(f"\n=== 2. Downloading {len(CLEAN_SPEECH_SOURCES)} clean Thai speakers ===", flush=True)
    speech_specs = []
    for key, vid, start_sec, dur_sec in CLEAN_SPEECH_SOURCES:
        try:
            wav_p = download_wav_slice(key, vid, start_sec, dur_sec)
            speech_specs.append((key, vid, start_sec, dur_sec, wav_p))
        except Exception as e:
            print(f"[WARN] Skipped {key}: {e}", flush=True)

    print("\n=== 3. Extracting dense speech-only Thai utterances via YouTube source SRT ===", flush=True)
    manifest_path = BASE_DIR / "corpus_manifest.json"
    existing_by_speaker: dict[str, list[dict]] = {}
    if manifest_path.exists():
        prev = json.loads(manifest_path.read_text(encoding="utf-8"))
        for u in prev.get("utterances", []):
            if Path(u["wav"]).exists():
                existing_by_speaker.setdefault(u["speaker"], []).append(u)

    utterances = []
    utts_dir = BASE_DIR / "clean_utterances"
    utts_dir.mkdir(parents=True, exist_ok=True)

    total_speech_sec = 0.0
    for sp_key, vid, start_sec, dur_sec, wav_p in speech_specs:
        if sp_key in existing_by_speaker:
            prev_utts = existing_by_speaker[sp_key]
            utterances.extend(prev_utts)
            total_speech_sec += sum(u["duration_sec"] for u in prev_utts)
            print(f"  [CACHE] {sp_key}: {len(prev_utts)} existing utterances", flush=True)
            continue

        srt_p = download_th_srt(sp_key, vid)
        if srt_p is None:
            print(f"  [SKIP] {sp_key}: no YouTube Thai SRT available", flush=True)
            continue

        audio = read_wav_16k(wav_p)
        segs = load_srt_segments(srt_p, float(start_sec), float(dur_sec))

        # Merge into tight 4s - 9s dense speech utterances (dropping all long silences!)
        grouped = []
        for s in segs:
            if grouped and (s["start"] - grouped[-1]["end"]) <= 0.8 and (s["end"] - grouped[-1]["start"]) <= 9.0:
                grouped[-1]["end"] = float(s["end"])
                grouped[-1]["text"] = (grouped[-1]["text"] + " " + s["text"]).strip()
            else:
                grouped.append({"start": float(s["start"]), "end": float(s["end"]), "text": s["text"]})

        sp_count = 0
        for g in grouped:
            dur = g["end"] - g["start"]
            if dur < 2.5 or len(g["text"]) < 10:
                continue
            s_idx = max(0, int((g["start"] - 0.25) * SR))
            e_idx = min(len(audio), int((g["end"] + 0.25) * SR))
            chunk = audio[s_idx:e_idx]
            if len(chunk) < int(2.0 * SR):
                continue
            # Normalize clean utterance to -18 dBFS so synthetic SNR mixing is mathematically exact
            rms = float(np.sqrt(np.mean(chunk ** 2))) + 1e-8
            chunk = np.clip(chunk * (0.125 / rms), -0.95, 0.95)

            utt_id = f"{sp_key}_{sp_count:02d}"
            utt_wav = utts_dir / f"{utt_id}.wav"
            write_wav_16k(utt_wav, chunk)
            utterances.append({
                "id": utt_id,
                "speaker": sp_key,
                "wav": str(utt_wav),
                "duration_sec": round(len(chunk) / SR, 2),
                "text": g["text"],
            })
            total_speech_sec += len(chunk) / SR
            sp_count += 1
        print(f"  [OK] {sp_key}: {sp_count} dense Thai utterances (YouTube SRT)", flush=True)

    manifest = {
        "total_clean_utterances": len(utterances),
        "total_clean_speech_sec": round(total_speech_sec, 1),
        "noise_beds": noise_map,
        "utterances": utterances,
    }
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n=== CORPUS READY: {len(utterances)} dense Thai utterances ({total_speech_sec:.1f}s) + 3 noise beds ===")
    print(f"Manifest: {manifest_path}")


if __name__ == "__main__":
    main()
