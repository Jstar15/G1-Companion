"""
Builds clean English speech utterances from disjoint YouTube studio/podcast/news sources
(using faster-whisper `small` INT8 for exact timestamps + transcripts), normalizes each
to -18 dBFS, and merges them with existing Thai utterances (`corpus_manifest.json`)
to produce `audio-lab/data/corpus/bilingual_corpus_manifest.json` for joint EN + TH
training in `train_v3_multiknob_policy.py`.

Strictly zero leakage from held-out `en_set2` (`baseline_english_mix_2`) or `set2` (`baseline_thai_mix_2`).

Usage:
    audio-lab/.venv/python.exe audio-lab/build_bilingual_corpus.py
"""
from __future__ import annotations

import json
import subprocess
import sys
import wave
from pathlib import Path

import numpy as np
from faster_whisper import WhisperModel

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

CORPUS_DIR = Path(__file__).resolve().parent / "data" / "corpus"
RAW_DIR = CORPUS_DIR / "raw_en"
UTTS_DIR = CORPUS_DIR / "clean_utterances_en"
RAW_DIR.mkdir(parents=True, exist_ok=True)
UTTS_DIR.mkdir(parents=True, exist_ok=True)
SR = 16_000

# Strictly disjoint from en_set2 held-out validation videos!
CLEAN_ENGLISH_SOURCES = [
    ("en_sp1_ted_male",    "8S0FDjFBj8o", 120, 75),
    ("en_sp2_ted_voice",   "eIho2S0ZahI", 180, 75),
    ("en_sp3_ted_fem",     "eVFzbxmKNUw", 150, 75),
    ("en_sp4_bbc_intv",    "XqJKAnN0-gM", 45,  75),
    ("en_sp5_podcast_ai",  "-c2zvob2TN0", 240, 75),
    ("en_sp6_clear_comm",  "btWlBHE0pe4", 90,  75),
]


def fmt_ts(sec: float) -> str:
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = sec % 60
    return f"{h:02d}:{m:02d}:{s:06.3f}"


def run(cmd: list[str], check: bool = True) -> subprocess.CompletedProcess:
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


def write_wav_16k(path: Path, samples: np.ndarray) -> None:
    clipped = np.clip(samples * 32767.0, -32768, 32767).astype(np.int16)
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SR)
        wf.writeframes(clipped.tobytes())


def main() -> None:
    thai_manifest_path = CORPUS_DIR / "corpus_manifest.json"
    if not thai_manifest_path.exists():
        raise FileNotFoundError(f"Missing Thai corpus manifest: {thai_manifest_path}")
    thai_manifest = json.loads(thai_manifest_path.read_text(encoding="utf-8"))

    bilingual_path = CORPUS_DIR / "bilingual_corpus_manifest.json"
    existing_en_by_speaker: dict[str, list[dict]] = {}
    if bilingual_path.exists():
        prev = json.loads(bilingual_path.read_text(encoding="utf-8"))
        for u in prev.get("utterances", []):
            if u.get("lang") == "en" and Path(u["wav"]).exists():
                existing_en_by_speaker.setdefault(u["speaker"], []).append(u)

    model = None
    en_utterances: list[dict] = []
    en_speech_sec = 0.0

    print(f"=== Extracting clean English utterances ({len(CLEAN_ENGLISH_SOURCES)} speakers) ===", flush=True)
    for sp_key, vid, start_sec, dur_sec in CLEAN_ENGLISH_SOURCES:
        if sp_key in existing_en_by_speaker:
            prev_utts = existing_en_by_speaker[sp_key]
            en_utterances.extend(prev_utts)
            en_speech_sec += sum(u["duration_sec"] for u in prev_utts)
            print(f"  [CACHE] {sp_key}: {len(prev_utts)} existing utterances", flush=True)
            continue

        try:
            wav_p = download_wav_slice(sp_key, vid, start_sec, dur_sec)
        except Exception as exc:
            print(f"  [WARN] Skipped {sp_key}: {exc}", flush=True)
            continue

        if model is None:
            print("Loading faster-whisper 'small' (CPU int8)...", flush=True)
            model = WhisperModel("small", device="cpu", compute_type="int8")

        segs_iter, _ = model.transcribe(
            str(wav_p),
            language="en",
            beam_size=5,
            vad_filter=True,
            vad_parameters=dict(min_silence_duration_ms=500, speech_pad_ms=200),
        )
        segs = [
            {"start": float(s.start), "end": float(s.end), "text": s.text.strip()}
            for s in segs_iter
            if s.text.strip()
        ]
        audio = read_wav_16k(wav_p)

        # Merge into tight 4s - 9s dense speech utterances matching Thai corpus format
        grouped: list[dict] = []
        for s in segs:
            if grouped and (s["start"] - grouped[-1]["end"]) <= 0.8 and (s["end"] - grouped[-1]["start"]) <= 9.0:
                grouped[-1]["end"] = s["end"]
                grouped[-1]["text"] = (grouped[-1]["text"] + " " + s["text"]).strip()
            else:
                grouped.append(dict(s))

        sp_count = 0
        for g in grouped:
            dur = g["end"] - g["start"]
            if dur < 2.5 or len(g["text"].split()) < 4:
                continue
            s_idx = max(0, int((g["start"] - 0.25) * SR))
            e_idx = min(len(audio), int((g["end"] + 0.25) * SR))
            chunk = audio[s_idx:e_idx]
            if len(chunk) < int(2.0 * SR):
                continue
            rms = float(np.sqrt(np.mean(chunk ** 2))) + 1e-8
            chunk = np.clip(chunk * (0.125 / rms), -0.95, 0.95)  # -18 dBFS

            utt_id = f"{sp_key}_{sp_count:02d}"
            utt_wav = UTTS_DIR / f"{utt_id}.wav"
            write_wav_16k(utt_wav, chunk)
            en_utterances.append({
                "id": utt_id,
                "speaker": sp_key,
                "lang": "en",
                "wav": str(utt_wav),
                "duration_sec": round(len(chunk) / SR, 2),
                "text": g["text"],
            })
            en_speech_sec += len(chunk) / SR
            sp_count += 1
        print(f"  [OK] {sp_key}: {sp_count} dense English utterances", flush=True)

    thai_utterances = []
    th_speech_sec = 0.0
    for u in thai_manifest.get("utterances", []):
        if Path(u["wav"]).exists():
            item = dict(u)
            item["lang"] = "th"
            thai_utterances.append(item)
            th_speech_sec += float(u.get("duration_sec", 0.0))

    combined = thai_utterances + en_utterances
    bilingual_manifest = {
        "total_clean_utterances": len(combined),
        "total_clean_speech_sec": round(th_speech_sec + en_speech_sec, 1),
        "thai_utterances": len(thai_utterances),
        "thai_speech_sec": round(th_speech_sec, 1),
        "english_utterances": len(en_utterances),
        "english_speech_sec": round(en_speech_sec, 1),
        "noise_beds": thai_manifest["noise_beds"],
        "utterances": combined,
    }
    bilingual_path.write_text(json.dumps(bilingual_manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(
        f"\n=== BILINGUAL CORPUS READY: {len(thai_utterances)} TH ({th_speech_sec:.1f}s) + "
        f"{len(en_utterances)} EN ({en_speech_sec:.1f}s) = {len(combined)} utterances ==="
    )
    print(f"Manifest: {bilingual_path}")


if __name__ == "__main__":
    main()
