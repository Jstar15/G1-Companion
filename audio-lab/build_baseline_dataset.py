import argparse
import json
import os
import re
import subprocess
import sys
from pathlib import Path

BASE_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\data")
RAW_DIR = BASE_DIR / "raw"
RAW_DIR.mkdir(parents=True, exist_ok=True)

DATASET_SETS = {
    1: {
        "name": "baseline_thai_mix",
        "segments": [
            (
                "quiet_podcast",
                "1. Quiet Studio (Thai Podcast)",
                240,
                35,
                ["XJIZyCYvQx8", "wLkZRa5eNyI", "W0UO2iL6oJY"],
            ),
            (
                "drama_music",
                "2. Thai Drama (Background Music)",
                35,
                35,
                ["NBdSx8mMh3Y", "HVY5TyZcARA", "PtbVpbjjfyE", "yqLmrkxBX6M"],
            ),
            (
                "busy_street",
                "3. Busy Street / Market (Yaowarat)",
                90,
                35,
                ["qEAJtJ7pRck", "7RRQKbnAm4w", "A0YgjehtKRI"],
            ),
            (
                "cafe_chatter",
                "4. Cafe / Vlog Chatter",
                75,
                35,
                ["6WLBLxqmmgY", "u1OqvJsUHH8", "YQEG9996Ut4"],
            ),
        ],
    },
    2: {
        "name": "baseline_thai_mix_2",
        "segments": [
            (
                "quiet_podcast_2",
                "1. Quiet Interview (The Secret Sauce)",
                240,
                35,
                ["wLkZRa5eNyI", "W0UO2iL6oJY", "RK8qhB480Ps"],
            ),
            (
                "drama_music_2",
                "2. Thai Drama (Emotional + Music)",
                30,
                35,
                ["HVY5TyZcARA", "PtbVpbjjfyE", "yqLmrkxBX6M"],
            ),
            (
                "busy_street_2",
                "3. Busy Street / Walking Vlog",
                180,
                35,
                ["7RRQKbnAm4w", "vjdOBco5oJw", "hZi_d5iNg7U"],
            ),
            (
                "cafe_chatter_2",
                "4. Daily Vlog / Cafe Conversation",
                120,
                35,
                ["YQEG9996Ut4", "u1OqvJsUHH8", "AsOLYg6RRx0"],
            ),
        ],
    },
}

GAP_SEC = 1.5


def run(cmd, check=True):
    print(">>", " ".join(cmd), flush=True)
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if check and res.returncode != 0:
        print("STDOUT:", res.stdout[-1000:])
        print("STDERR:", res.stderr[-1000:])
        raise RuntimeError(f"Command failed ({res.returncode}): {' '.join(cmd)}")
    return res


def fmt_ts_sec(sec):
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = sec % 60
    return f"{h:02d}:{m:02d}:{s:06.3f}"


def fmt_srt_ts(sec):
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = int(sec % 60)
    ms = int(round((sec - int(sec)) * 1000))
    if ms >= 1000:
        s += 1
        ms -= 1000
    return f"{h:02d}:{m:02d}:{s:02d},{ms:03d}"


def parse_vtt_time(ts_str):
    parts = ts_str.strip().split(":")
    if len(parts) == 3:
        return int(parts[0]) * 3600 + int(parts[1]) * 60 + float(parts[2])
    return int(parts[0]) * 60 + float(parts[1])


def parse_vtt_slice(vtt_path, slice_start, slice_end):
    """Extract clean Thai cues overlapping [slice_start, slice_end], shifted to 0-based."""
    text = vtt_path.read_text(encoding="utf-8", errors="replace")
    blocks = re.split(r"\r?\n\r?\n", text)
    raw_cues = []
    time_re = re.compile(r"(\d{2}:\d{2}:\d{2}\.\d{3}|\d{2}:\d{2}\.\d{3})\s*-->\s*(\d{2}:\d{2}:\d{2}\.\d{3}|\d{2}:\d{2}\.\d{3})")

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

    # Deduplicate YouTube rolling auto-captions
    deduped = []
    for s, e, txt in raw_cues:
        if e - s < 0.08:
            continue
        if deduped:
            prev_s, prev_e, prev_txt = deduped[-1]
            if txt == prev_txt:
                deduped[-1] = (prev_s, max(prev_e, e), prev_txt)
                continue
            if txt.startswith(prev_txt) and len(txt) > len(prev_txt):
                # Rolling caption extension: keep only newly added text or replace if overlapping
                if s - prev_s < 1.5:
                    deduped[-1] = (prev_s, max(prev_e, e), txt)
                    continue
        deduped.append((s, e, txt))

    return deduped


def download_segment(key, start_sec, duration_sec, candidates):
    end_sec = start_sec + duration_sec
    for vid in candidates:
        url = f"https://www.youtube.com/watch?v={vid}"
        out_mp4 = RAW_DIR / f"{key}_{vid}.mp4"
        sub_prefix = RAW_DIR / f"{key}_{vid}"
        try:
            # 1. Fetch Thai subtitles (manual first, fallback to auto-generated)
            run([
                "yt-dlp",
                "--js-runtimes", "node",
                "--skip-download",
                "--write-sub",
                "--write-auto-sub",
                "--sub-lang", "th",
                "--sub-format", "vtt",
                "-o", str(sub_prefix),
                url,
            ], check=False)
            vtts = list(RAW_DIR.glob(f"{key}_{vid}*.vtt"))
            cues = parse_vtt_slice(vtts[0], start_sec, end_sec) if vtts else []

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
                print(f"[OK] {key} -> {vid} ({out_mp4.stat().st_size // 1024} KB, {len(cues)} Thai cues)")
                return vid, out_mp4, cues
        except Exception as exc:
            print(f"[WARN] {key} candidate {vid} failed: {exc}")
    raise RuntimeError(f"All candidates failed for {key}")


def get_duration(media_path):
    res = run([
        "ffprobe", "-v", "error",
        "-show_entries", "format=duration",
        "-of", "default=noprint_wrappers=1:nokey=1",
        str(media_path),
    ])
    return float(res.stdout.strip())


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--set", type=int, default=1, choices=sorted(DATASET_SETS.keys()))
    args = parser.parse_args()

    cfg = DATASET_SETS[args.set]
    out_name = cfg["name"]
    segments = cfg["segments"]

    normalized_parts = []
    manifest_segments = []
    all_cues = []
    cursor_sec = 0.0

    # Create a reusable 1.5s silence/black transition clip
    gap_mp4 = RAW_DIR / "gap.mp4"
    run([
        "ffmpeg", "-y",
        "-f", "lavfi", "-i", f"color=c=black:s=1280x720:r=30:d={GAP_SEC}",
        "-f", "lavfi", "-i", f"anullsrc=r=48000:cl=stereo:d={GAP_SEC}",
        "-c:v", "libx264", "-preset", "fast", "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-ar", "48000", "-ac", "2", "-b:a", "192k",
        "-shortest", str(gap_mp4),
    ])
    gap_dur = get_duration(gap_mp4)

    for idx, (key, label, start_sec, dur_sec, candidates) in enumerate(segments):
        vid, raw_mp4, cues = download_segment(key, start_sec, dur_sec, candidates)
        norm_mp4 = RAW_DIR / f"norm_{key}.mp4"

        # Normalize resolution/fps/audio-format while preserving original natural loudness & noise characteristics
        safe_label = label.replace(":", r"\:").replace("'", "")
        vf = (
            "scale=1280:720:force_original_aspect_ratio=decrease,"
            "pad=1280:720:(ow-iw)/2:(oh-ih)/2:black,"
            "fps=30,format=yuv420p,"
            f"drawbox=x=0:y=0:w=iw:h=56:color=black@0.65:t=fill,"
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
        actual_dur = get_duration(norm_mp4)

        seg_cues = []
        for s, e, txt in cues:
            shifted_s = round(cursor_sec + s, 3)
            shifted_e = round(cursor_sec + min(e, actual_dur), 3)
            cue_obj = {"start": shifted_s, "end": shifted_e, "text": txt, "environment": key}
            seg_cues.append(cue_obj)
            all_cues.append(cue_obj)

        manifest_segments.append({
            "environment": key,
            "label": label,
            "youtube_id": vid,
            "source_start_sec": start_sec,
            "start_sec": round(cursor_sec, 3),
            "end_sec": round(cursor_sec + actual_dur, 3),
            "duration_sec": round(actual_dur, 3),
            "cue_count": len(seg_cues),
        })

        normalized_parts.append(norm_mp4)
        cursor_sec += actual_dur

        if idx < len(segments) - 1:
            normalized_parts.append(gap_mp4)
            cursor_sec += gap_dur

    # Concat into single master MP4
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

    # Export 16kHz mono PCM16 WAV for Audio Lab & Android PCM injection
    out_wav = BASE_DIR / f"{out_name}_16k.wav"
    run([
        "ffmpeg", "-y",
        "-i", str(out_mp4),
        "-vn", "-acodec", "pcm_s16le", "-ar", "16000", "-ac", "1",
        str(out_wav),
    ])

    # Write JSON manifest + SRT subtitles
    out_json = BASE_DIR / f"{out_name}.json"
    manifest = {
        "mp4": str(out_mp4),
        "wav_16k": str(out_wav),
        "total_duration_sec": round(get_duration(out_mp4), 3),
        "segments": manifest_segments,
        "transcript": all_cues,
    }
    out_json.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    out_srt = BASE_DIR / f"{out_name}.srt"
    srt_lines = []
    for i, c in enumerate(all_cues, 1):
        srt_lines.append(f"{i}\n{fmt_srt_ts(c['start'])} --> {fmt_srt_ts(c['end'])}\n{c['text']}\n")
    out_srt.write_text("\n".join(srt_lines), encoding="utf-8")

    print("\n=== DONE ===")
    print(f"MP4:  {out_mp4} ({out_mp4.stat().st_size / (1024*1024):.1f} MB)")
    print(f"WAV:  {out_wav} ({out_wav.stat().st_size / (1024*1024):.1f} MB)")
    print(f"JSON: {out_json} ({len(all_cues)} cues)")
    print(f"SRT:  {out_srt}")


if __name__ == "__main__":
    main()
