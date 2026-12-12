"""
Builds `heavy_dialogue_manifest.json` — 6 held-out heavy-dialogue Thai clips
(2 Thai news broadcasts + 2 Thai podcasts + 2 Thai street interviews, 100% zero
overlap with training corpus or Sets 1-5), using YouTube source Thai subtitles
(.th.srt) cross-aligned with Zipformer INT8, normalized to -34 dBFS.
"""

from __future__ import annotations

import json
import re
import subprocess
import sys
import wave
from pathlib import Path

import numpy as np

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

from eval_offline_thai_asr import build_zipformer
from run_phone_benchmark import edit_ops, norm_thai

DATA_DIR = ROOT / "data"
RAW_DIR = DATA_DIR / "heavy_dialogue_raw"
RAW_DIR.mkdir(parents=True, exist_ok=True)
SR = 16_000

# Zero overlap with build_training_corpus.py or any existing suite
CLIPS = [
    ("heavy_thai_news_anchor",    "6n5XAJGByqw", 60, 300, 32),
    ("heavy_thai_news_report",    "PDcJl4XmVbQ", 60, 300, 32),
    ("heavy_thai_podcast_solo",   "JPUYQ-J9OMA", 60, 300, 32),
    ("heavy_thai_podcast_convo",  "J1XgLxjcIsA", 60, 300, 32),
    ("heavy_thai_street_khaosan", "m8u82TaE0wk", 60, 300, 32),
    ("heavy_thai_street_songwat", "FDqP7Mx8qGA", 60, 300, 32),
]


def fmt_ts(sec: float) -> str:
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = sec % 60
    return f"{h:02d}:{m:02d}:{s:06.3f}"


def to_sec(ts: str) -> float:
    h, m, rest = ts.split(":")
    s, ms = rest.replace(".", ",").split(",")
    return int(h) * 3600 + int(m) * 60 + int(s) + int(ms) / 1000.0


def download_srt(name: str, vid: str) -> Path | None:
    existing = list(RAW_DIR.glob(f"{name}_{vid}*.th.srt"))
    if existing:
        return existing[0]
    url = f"https://www.youtube.com/watch?v={vid}"
    out_tpl = str(RAW_DIR / f"{name}_{vid}")
    cmd = [
        "yt-dlp",
        "--skip-download",
        "--write-sub",
        "--write-auto-sub",
        "--sub-lang", "th",
        "--sub-format", "srt",
        "-o", out_tpl,
        url,
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    found = list(RAW_DIR.glob(f"{name}_{vid}*.th.srt"))
    if not found:
        print(f"[SKIP] {name} ({vid}): no Thai SRT found\n{res.stderr[-300:]}", flush=True)
        return None
    return found[0]


def load_cues(srt_path: Path) -> list[tuple[float, float, str]]:
    raw = srt_path.read_text(encoding="utf-8", errors="replace")
    blocks = re.split(r"\r?\n\r?\n+", raw.strip())
    cues: list[tuple[float, float, str]] = []
    for b in blocks:
        lines = [ln.strip() for ln in b.splitlines() if ln.strip()]
        if len(lines) < 3 or "-->" not in lines[1]:
            continue
        a_s, b_s = [p.strip().split()[0] for p in lines[1].split("-->")]
        s0, s1 = to_sec(a_s), to_sec(b_s)
        txt = re.sub(r"<[^>]+>", "", " ".join(lines[2:])).strip()
        txt = re.sub(r"\[[^\]]*\]", "", txt).strip()
        if txt and (not cues or txt != cues[-1][2]):
            cues.append((s0, s1, txt))
    return cues


def pick_densest_window(
    cues: list[tuple[float, float, str]], min_t: float, max_t: float, win_dur: float
) -> tuple[float, float, str] | None:
    cand = [c for c in cues if min_t <= c[0] <= max_t]
    if not cand:
        cand = [c for c in cues if c[0] >= 30.0]
    best = None
    best_chars = 0
    for i, (t0, _, _) in enumerate(cand):
        t_end = t0 + win_dur
        texts = []
        last_end = t0
        for s0, s1, tx in cand[i:]:
            if s0 > t_end:
                break
            texts.append(tx)
            last_end = max(last_end, s1)
        joined = " ".join(texts)
        th_chars = len(norm_thai(joined))
        if th_chars > best_chars:
            best_chars = th_chars
            best = (t0, min(t_end + 1.0, last_end + 0.5), joined)
    return best


def download_audio_slice(name: str, vid: str, start_sec: float, end_sec: float) -> Path | None:
    raw_wav = RAW_DIR / f"{name}_{vid}_slice.wav"
    if raw_wav.exists() and raw_wav.stat().st_size > 100_000:
        return raw_wav

    pad_start = max(0.0, start_sec - 4.0)
    pad_end = end_sec + 4.0
    tmp_audio = RAW_DIR / f"{name}_{vid}_slice.m4a"
    section = f"*{fmt_ts(pad_start)}-{fmt_ts(pad_end)}"
    url = f"https://www.youtube.com/watch?v={vid}"
    cmd = [
        "yt-dlp",
        "--js-runtimes", "node",
        "-f", "ba/b",
        "--download-sections", section,
        "-o", str(tmp_audio),
        url,
    ]
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    matches = [tmp_audio] if tmp_audio.exists() else list(RAW_DIR.glob(f"{name}_{vid}_slice.*"))
    if res.returncode != 0 or not matches:
        print(f"[SKIP] {name} ({vid}): audio download failed\n{res.stderr[-300:]}", flush=True)
        return None
    downloaded = matches[0]

    subprocess.run([
        "ffmpeg", "-y",
        "-i", str(downloaded),
        "-vn", "-ac", "1", "-ar", str(SR), "-acodec", "pcm_s16le",
        str(raw_wav),
    ], capture_output=True, check=True)
    if downloaded != raw_wav and downloaded.exists():
        downloaded.unlink(missing_ok=True)
    return raw_wav


def read_wav(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as w:
        return np.frombuffer(w.readframes(w.getnframes()), dtype=np.int16).astype(np.float32) / 32768.0


def write_wav_scaled(path: Path, x: np.ndarray, target_db: float = -34.0) -> None:
    rms = float(np.sqrt(np.mean(x ** 2)) + 1e-12)
    x_scaled = np.clip(x * (10.0 ** (target_db / 20.0) / rms), -1.0, 1.0)
    pcm = (x_scaled * 32768.0).clip(-32768, 32767).astype(np.int16)
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())


def main() -> None:
    zf_transcribe, _ = build_zipformer(int8=True)
    manifest: dict = {"envs": {}}

    for name, vid, min_t, max_t, win_dur in CLIPS:
        srt_path = download_srt(name, vid)
        if srt_path is None:
            continue
        cues = load_cues(srt_path)
        win = pick_densest_window(cues, min_t, max_t, win_dur)
        if win is None:
            print(f"[SKIP] {name}: no dense Thai window in SRT", flush=True)
            continue
        t0, t1, text = win
        raw_wav = download_audio_slice(name, vid, t0, t1)
        if raw_wav is None:
            continue

        audio = read_wav(raw_wav)
        clip_len = int((t1 - t0) * SR)
        # Align SRT window against downloaded slice (yt-dlp --download-sections can offset by ~0..8s)
        best_a, best_ag = 0, -1.0
        max_off = min(9.0, max(1.0, len(audio) / SR - (t1 - t0) + 0.1))
        for offset_sec in np.arange(0.0, max_off, 1.0):
            a = int(offset_sec * SR)
            b = min(len(audio), a + clip_len)
            if b - a < int(15 * SR):
                continue
            zf_t = zf_transcribe(audio[a:b], SR)
            s, d, i, n = edit_ops(text, zf_t)
            ag = max(0.0, 1.0 - (s + d + i) / max(n, 1))
            if ag > best_ag:
                best_ag, best_a = ag, a

        clip = audio[best_a : min(len(audio), best_a + clip_len)]
        out_wav = DATA_DIR / f"{name}.wav"
        write_wav_scaled(out_wav, clip, target_db=-34.0)
        actual_dur = round(len(clip) / SR, 2)
        manifest["envs"][name] = {
            "wav": out_wav.name,
            "duration_sec": actual_dur,
            "rms_db": -34.0,
            "source_vid": vid,
            "source_start_sec": round(t0, 2),
            "gt_source": "youtube_th_srt",
            "clean_zf_agree": round(best_ag * 100, 1),
            "text": text,
        }
        print(
            f"  [OK] {name:<26s} | {actual_dur:5.1f}s | chars={len(norm_thai(text)):3d} "
            f"| zf_agree={best_ag*100:5.1f}% | {text[:55]}",
            flush=True,
        )

    out_path = DATA_DIR / "heavy_dialogue_manifest.json"
    out_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[OK] Saved {out_path.name} ({len(manifest['envs'])} clips)", flush=True)


if __name__ == "__main__":
    main()
