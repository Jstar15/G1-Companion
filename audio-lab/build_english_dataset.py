"""
Downloads & stitches multi-environment English YouTube MP4/WAV benchmarks (`--set 1` and `--set 2`),
runs `faster-whisper` (`small`, CPU int8, `language="en"`) for clean gold English transcripts,
and produces VAD-trimmed WAV + JSON datasets (`trimmed_en_set1_train`, `trimmed_en_set2_val`)
ready for Native Android (`SpeechRecognizer`) benchmarking on Pixel 7.

Usage:
    audio-lab/.venv/python.exe audio-lab/build_english_dataset.py --set 1
    audio-lab/.venv/python.exe audio-lab/build_english_dataset.py --set 2
    audio-lab/.venv/python.exe audio-lab/build_english_dataset.py --set all
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import wave
from pathlib import Path

import numpy as np
from faster_whisper import WhisperModel

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")

BASE_DIR = Path(__file__).resolve().parent / "data"
RAW_DIR = BASE_DIR / "raw_en"
RAW_DIR.mkdir(parents=True, exist_ok=True)

SR = 16_000
GAP_SEC = 1.5
PAD_BEFORE_SEC = 0.45
PAD_AFTER_SEC = 0.45
MERGE_GAP_SEC = 1.8

# Disjoint video sets: Set 1 (dev/train) vs Set 2 (strictly held-out validation).
# Format: (env_key, banner_label, start_sec, duration_sec, candidate_youtube_ids)
DATASET_SETS = {
    1: {
        "name": "baseline_english_mix",
        "trimmed_name": "trimmed_en_set1_train",
        "segments": [
            (
                "quiet_podcast",
                "1. Quiet Studio (English Talk)",
                60,
                35,
                ["eIho2S0ZahI", "8S0FDjFBj8o", "k9fmJ5xQ_mc"],
            ),
            (
                "drama_music",
                "2. English Drama (Background Music)",
                40,
                35,
                ["nrK_tGxJdOY", "7QtpLgkMCZ8", "wRRx-7fAEwA"],
            ),
            (
                "busy_street",
                "3. Busy Street (Outdoor Interview)",
                45,
                35,
                ["AmlF6xq2SaQ", "OlyYE6USuO0", "G2xWg2ckKHI"],
            ),
            (
                "cafe_chatter",
                "4. Cafe / Coffee Shop Vlog",
                90,
                35,
                ["T0uL6vJ1LsY", "_yG25iQm2Vw", "jhEtBuuYNj4"],
            ),
        ],
    },
    2: {
        "name": "baseline_english_mix_2",
        "trimmed_name": "trimmed_en_set2_val",
        "segments": [
            (
                "quiet_podcast_2",
                "1. Quiet Interview (English Podcast)",
                90,
                35,
                ["1KF8Bl27EnI", "26PrgjTboVQ", "FtYDzclrsc8"],
            ),
            (
                "drama_music_2",
                "2. English Drama (Emotional + Music)",
                25,
                35,
                ["ERNWm9aiZQw", "YDhszbGqBmk", "AEFJEbrL3K0"],
            ),
            (
                "busy_street_2",
                "3. Busy Street (City Walking Talk)",
                45,
                35,
                ["DDjWTWHHkpk", "6L-zHNdy288", "RpIQnLllZx0"],
            ),
            (
                "cafe_chatter_2",
                "4. Daily Cafe Conversation",
                120,
                35,
                ["_yG25iQm2Vw", "54YESbr8XzY", "5H9N9E0F-IM"],
            ),
        ],
    },
}


def run(cmd: list[str], check: bool = True) -> subprocess.CompletedProcess:
    print(">>", " ".join(cmd), flush=True)
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and res.returncode != 0:
        print("STDOUT:", res.stdout[-1000:])
        print("STDERR:", res.stderr[-1000:])
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(cmd)}")
    return res


def fmt_ts_sec(sec: float) -> str:
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = sec % 60
    return f"{h:02d}:{m:02d}:{s:06.3f}"


def fmt_srt_ts(sec: float) -> str:
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = int(sec % 60)
    ms = int(round((sec - int(sec)) * 1000))
    if ms >= 1000:
        s += 1
        ms -= 1000
    return f"{h:02d}:{m:02d}:{s:02d},{ms:03d}"


def parse_vtt_time(ts_str: str) -> float:
    parts = ts_str.strip().split(":")
    if len(parts) == 3:
        return int(parts[0]) * 3600 + int(parts[1]) * 60 + float(parts[2])
    return int(parts[0]) * 60 + float(parts[1])


def parse_vtt_slice(vtt_path: Path, slice_start: float, slice_end: float) -> list[tuple[float, float, str]]:
    """Extract clean English cues overlapping [slice_start, slice_end], shifted to 0-based."""
    text = vtt_path.read_text(encoding="utf-8", errors="replace")
    blocks = re.split(r"\r?\n\r?\n", text)
    raw_cues = []
    time_re = re.compile(
        r"(\d{2}:\d{2}:\d{2}\.\d{3}|\d{2}:\d{2}\.\d{3})\s*-->\s*(\d{2}:\d{2}:\d{2}\.\d{3}|\d{2}:\d{2}\.\d{3})"
    )

    for block in blocks:
        lines = [ln.strip() for ln in block.splitlines() if ln.strip()]
        if not lines:
            continue
        t_idx = next((i for i, ln in enumerate(lines) if time_re.search(ln)), None)
        if t_idx is None:
            continue
        m = time_re.search(lines[t_idx])
        start = parse_vtt_time(m.group(1))
        end = parse_vtt_time(m.group(2))
        if end <= slice_start or start >= slice_end:
            continue
        cue_lines = lines[t_idx + 1 :]
        cleaned_lines = []
        for cl in cue_lines:
            cl = re.sub(r"<[^>]+>", "", cl).strip()
            if cl:
                cleaned_lines.append(cl)
        cue_text = " ".join(cleaned_lines).strip()
        if not cue_text:
            continue
        raw_cues.append((max(start, slice_start) - slice_start, min(end, slice_end) - slice_start, cue_text))

    deduped = []
    for s, e, txt in raw_cues:
        if e - s < 0.08:
            continue
        if deduped:
            prev_s, prev_e, prev_txt = deduped[-1]
            if txt == prev_txt:
                deduped[-1] = (prev_s, max(prev_e, e), prev_txt)
                continue
            if txt.startswith(prev_txt) and len(txt) > len(prev_txt) and (s - prev_s) < 1.5:
                deduped[-1] = (prev_s, max(prev_e, e), txt)
                continue
        deduped.append((s, e, txt))
    return deduped


def get_duration(media_path: Path) -> float:
    res = run([
        "ffprobe", "-v", "error",
        "-show_entries", "format=duration",
        "-of", "default=noprint_wrappers=1:nokey=1",
        str(media_path),
    ])
    return float(res.stdout.strip())


def read_wav_16k(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as wf:
        assert wf.getnchannels() == 1 and wf.getframerate() == SR and wf.getsampwidth() == 2
        raw = wf.readframes(wf.getnframes())
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


def write_wav_16k(path: Path, samples: np.ndarray) -> None:
    clipped = np.clip(samples * 32767.0, -32768, 32767).astype(np.int16)
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SR)
        wf.writeframes(clipped.tobytes())


def download_segment(key: str, start_sec: int, duration_sec: int, candidates: list[str]) -> tuple[str, Path, list[tuple[float, float, str]]]:
    end_sec = start_sec + duration_sec
    for vid in candidates:
        url = f"https://www.youtube.com/watch?v={vid}"
        out_mp4 = RAW_DIR / f"{key}_{vid}.mp4"
        sub_prefix = RAW_DIR / f"{key}_{vid}"
        try:
            # 1. Fetch English subtitles (manual first, fallback to auto-generated)
            if not list(RAW_DIR.glob(f"{key}_{vid}*.vtt")):
                run([
                    "yt-dlp",
                    "--js-runtimes", "node",
                    "--skip-download",
                    "--write-sub",
                    "--write-auto-sub",
                    "--sub-lang", "en.*",
                    "--sub-format", "vtt",
                    "-o", str(sub_prefix),
                    url,
                ], check=False)
            vtts = sorted(RAW_DIR.glob(f"{key}_{vid}*.vtt"))
            yt_cues = parse_vtt_slice(vtts[0], start_sec, end_sec) if vtts else []

            # 2. Download clipped MP4 section (reuse if already downloaded)
            if not (out_mp4.exists() and out_mp4.stat().st_size > 100_000):
                section = f"*{fmt_ts_sec(start_sec)}-{fmt_ts_sec(end_sec)}"
                res = run([
                    "yt-dlp",
                    "--js-runtimes", "node",
                    "-f", "bv*[height<=720]+ba/b[height<=720]/b",
                    "--download-sections", section,
                    "--force-keyframes-at-cuts",
                    "--merge-output-format", "mp4",
                    "-o", str(out_mp4),
                    url,
                ], check=False)
                if res.returncode != 0:
                    continue
            if out_mp4.exists() and out_mp4.stat().st_size > 100_000:
                print(f"[OK] {key} -> {vid} ({out_mp4.stat().st_size // 1024} KB, {len(yt_cues)} YT EN cues)", flush=True)
                return vid, out_mp4, yt_cues
        except Exception as exc:
            print(f"[WARN] {key} candidate {vid} failed: {exc}", flush=True)
    raise RuntimeError(f"All candidates failed for {key}")


def find_env(ts: float, segments: list[dict]) -> str:
    for seg in segments:
        if seg["start_sec"] <= ts <= seg["end_sec"]:
            return seg["environment"]
    return "gap"


def build_set(set_num: int, model: WhisperModel) -> None:
    cfg = DATASET_SETS[set_num]
    out_name = cfg["name"]
    trimmed_name = cfg["trimmed_name"]
    segments = cfg["segments"]

    gap_mp4 = RAW_DIR / "gap.mp4"
    if not gap_mp4.exists():
        run([
            "ffmpeg", "-y",
            "-f", "lavfi", "-i", f"color=c=black:s=1280x720:r=30:d={GAP_SEC}",
            "-f", "lavfi", "-i", f"anullsrc=r=48000:cl=stereo:d={GAP_SEC}",
            "-c:v", "libx264", "-preset", "fast", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-ar", "48000", "-ac", "2", "-b:a", "192k",
            "-shortest", str(gap_mp4),
        ])
    gap_dur = get_duration(gap_mp4)

    normalized_parts: list[Path] = []
    manifest_segments: list[dict] = []
    yt_cues_all: list[dict] = []
    full_cues: list[dict] = []
    trimmed_chunks: list[np.ndarray] = []
    trimmed_utterances: list[dict] = []
    cursor_sec = 0.0
    trim_cursor_sec = 0.0

    for idx, (key, label, start_sec, dur_sec, candidates) in enumerate(segments):
        vid, raw_mp4, yt_cues = download_segment(key, start_sec, dur_sec, candidates)
        norm_mp4 = RAW_DIR / f"norm_{key}.mp4"
        norm_wav = RAW_DIR / f"norm_{key}_16k.wav"

        safe_label = label.replace(":", r"\:").replace("'", "")
        vf = (
            "scale=1280:720:force_original_aspect_ratio=decrease,"
            "pad=1280:720:(ow-iw)/2:(oh-ih)/2:black,"
            "fps=30,format=yuv420p,"
            "drawbox=x=0:y=0:w=iw:h=56:color=black@0.65:t=fill,"
            f"drawtext=fontfile='C\\:/Windows/Fonts/arial.ttf':text='{safe_label}':fontcolor=white:fontsize=26:x=20:y=15"
        )
        run([
            "ffmpeg", "-y",
            "-i", str(raw_mp4),
            "-vf", vf,
            "-c:v", "libx264", "-preset", "fast", "-crf", "22",
            "-c:a", "aac", "-ar", "48000", "-ac", "2", "-b:a", "192k",
            str(norm_mp4),
        ])
        run([
            "ffmpeg", "-y",
            "-i", str(norm_mp4),
            "-vn", "-acodec", "pcm_s16le", "-ar", "16000", "-ac", "1",
            str(norm_wav),
        ])
        actual_dur = get_duration(norm_mp4)
        seg_audio = read_wav_16k(norm_wav)
        seg_dur_wav = len(seg_audio) / SR

        for s, e, txt in yt_cues:
            yt_cues_all.append({
                "start": round(cursor_sec + s, 3),
                "end": round(cursor_sec + min(e, actual_dur), 3),
                "text": txt,
                "environment": key,
            })

        # Transcribe each segment independently BEFORE stitching so cues never bleed across gaps
        print(f"=== Transcribing segment {key} ({seg_dur_wav:.1f}s) ===", flush=True)
        seg_iter, _ = model.transcribe(
            str(norm_wav),
            language="en",
            beam_size=5,
            vad_filter=True,
            vad_parameters=dict(min_silence_duration_ms=700, speech_pad_ms=250),
        )
        seg_cues: list[dict] = []
        for s_item in seg_iter:
            txt = s_item.text.strip()
            if not txt:
                continue
            s_rel = round(float(s_item.start), 3)
            e_rel = round(min(float(s_item.end), seg_dur_wav), 3)
            seg_cues.append({"start": s_rel, "end": e_rel, "text": txt})
            full_cues.append({
                "start": round(cursor_sec + s_rel, 3),
                "end": round(cursor_sec + e_rel, 3),
                "text": txt,
                "environment": key,
            })

        # Group within this segment only (zero cross-environment overlap) and VAD-trim
        seg_utts: list[dict] = []
        for cue in seg_cues:
            if seg_utts and (cue["start"] - seg_utts[-1]["orig_end"]) <= MERGE_GAP_SEC:
                seg_utts[-1]["orig_end"] = cue["end"]
                seg_utts[-1]["text"] = (seg_utts[-1]["text"] + " " + cue["text"]).strip()
            else:
                seg_utts.append({
                    "orig_start": cue["start"],
                    "orig_end": cue["end"],
                    "text": cue["text"],
                })

        for u in seg_utts:
            s_sec = max(0.0, u["orig_start"] - PAD_BEFORE_SEC)
            e_sec = min(seg_dur_wav, u["orig_end"] + PAD_AFTER_SEC)
            chunk = seg_audio[int(round(s_sec * SR)) : int(round(e_sec * SR))]
            if len(chunk) < int(0.6 * SR):
                continue
            dur = len(chunk) / SR
            trimmed_chunks.append(chunk)
            trimmed_utterances.append({
                "id": f"{trimmed_name}_{len(trimmed_utterances):02d}",
                "environment": key,
                "start": round(trim_cursor_sec, 3),
                "end": round(trim_cursor_sec + dur, 3),
                "duration": round(dur, 3),
                "text": u["text"],
            })
            trim_cursor_sec += dur

        manifest_segments.append({
            "environment": key,
            "label": label,
            "youtube_id": vid,
            "source_start_sec": start_sec,
            "start_sec": round(cursor_sec, 3),
            "end_sec": round(cursor_sec + actual_dur, 3),
            "duration_sec": round(actual_dur, 3),
            "cue_count": len(seg_cues),
            "yt_cue_count": len(yt_cues),
        })

        normalized_parts.append(norm_mp4)
        cursor_sec += actual_dur

        if idx < len(segments) - 1:
            normalized_parts.append(gap_mp4)
            cursor_sec += gap_dur

    concat_list = RAW_DIR / f"concat_{out_name}.txt"
    concat_list.write_text(
        "\n".join(f"file '{p.as_posix()}'" for p in normalized_parts) + "\n",
        encoding="utf-8",
    )

    out_mp4 = BASE_DIR / f"{out_name}.mp4"
    run([
        "ffmpeg", "-y",
        "-f", "concat", "-safe", "0",
        "-i", str(concat_list),
        "-c", "copy",
        str(out_mp4),
    ])

    out_wav = BASE_DIR / f"{out_name}_16k.wav"
    run([
        "ffmpeg", "-y",
        "-i", str(out_mp4),
        "-vn", "-acodec", "pcm_s16le", "-ar", "16000", "-ac", "1",
        str(out_wav),
    ])

    total_sec = get_duration(out_wav)

    out_json = BASE_DIR / f"{out_name}.json"
    manifest = {
        "language": "en",
        "mp4": str(out_mp4),
        "wav_16k": str(out_wav),
        "total_duration_sec": round(total_sec, 3),
        "transcript_source": "faster-whisper-small-en",
        "segments": manifest_segments,
        "transcript": full_cues,
        "youtube_subtitles": yt_cues_all,
    }
    out_json.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    out_srt = BASE_DIR / f"{out_name}.srt"
    srt_lines = [
        f"{i}\n{fmt_srt_ts(c['start'])} --> {fmt_srt_ts(c['end'])}\n[{c['environment']}] {c['text']}\n"
        for i, c in enumerate(full_cues, 1)
    ]
    out_srt.write_text("\n".join(srt_lines), encoding="utf-8")

    trimmed_audio = np.concatenate(trimmed_chunks) if trimmed_chunks else np.zeros(SR, dtype=np.float32)
    trimmed_wav = BASE_DIR / f"{trimmed_name}.wav"
    trimmed_json = BASE_DIR / f"{trimmed_name}.json"
    write_wav_16k(trimmed_wav, trimmed_audio)
    trimmed_json.write_text(
        json.dumps(
            {
                "language": "en",
                "source_baseline": out_name,
                "original_duration_sec": round(total_sec, 2),
                "trimmed_duration_sec": round(len(trimmed_audio) / SR, 2),
                "saved_percent": round(100.0 * (1.0 - (len(trimmed_audio) / SR) / max(total_sec, 0.1)), 1),
                "utterances": trimmed_utterances,
            },
            ensure_ascii=False,
            indent=2,
        ),
        encoding="utf-8",
    )

    # Also export zero-bleed per-environment WAVs + manifest for `run_per_env_phone_benchmark.py`
    env_manifest_envs: dict[str, dict] = {}
    for seg_meta in manifest_segments:
        key = seg_meta["environment"]
        src_seg_wav = RAW_DIR / f"norm_{key}_16k.wav"
        dst_seg_wav = BASE_DIR / f"en_set{set_num}_{key}.wav"
        seg_samples = read_wav_16k(src_seg_wav)
        write_wav_16k(dst_seg_wav, seg_samples)
        seg_rms = float(20.0 * np.log10(np.sqrt(np.mean(seg_samples ** 2)) + 1e-12))
        seg_text = " ".join(c["text"] for c in full_cues if c["environment"] == key).strip()
        env_manifest_envs[key] = {
            "wav": dst_seg_wav.name,
            "duration_sec": round(len(seg_samples) / SR, 2),
            "rms_db": round(seg_rms, 1),
            "text": seg_text,
        }
    env_manifest_path = BASE_DIR / f"en_set{set_num}_env_manifest.json"
    env_manifest_path.write_text(
        json.dumps({"language": "en", "envs": env_manifest_envs}, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )

    print(f"\n=== DONE Set {set_num} ({out_name}) ===")
    print(f"MP4:     {out_mp4} ({out_mp4.stat().st_size / (1024*1024):.1f} MB)")
    print(f"WAV:     {out_wav} ({out_wav.stat().st_size / (1024*1024):.1f} MB)")
    print(f"Trimmed: {trimmed_wav} ({len(trimmed_audio)/SR:.1f}s, {len(trimmed_utterances)} utterances)")
    print(f"EnvMap:  {env_manifest_path}")
    for s in manifest_segments:
        print(f"  - {s['label']}: {s['cue_count']} Whisper EN cues (YT cues={s['yt_cue_count']})")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--set", default="all", choices=["1", "2", "all"])
    args = parser.parse_args()

    print("Loading faster-whisper 'small' model (CPU int8)...", flush=True)
    model = WhisperModel("small", device="cpu", compute_type="int8")
    sets_to_run = [1, 2] if args.set == "all" else [int(args.set)]
    for s in sets_to_run:
        build_set(s, model)


if __name__ == "__main__":
    main()
