"""Find a real YouTube Thai drama with official EN + TH subtitles and slice 3 dialogue-rich ~90s scenes."""
from __future__ import annotations

import json
import re
import shutil
import subprocess
import sys
from pathlib import Path

LAB_DIR = Path(__file__).resolve().parent
DATA_DIR = LAB_DIR / "data"
OUT_DIR = DATA_DIR / "e2e_drama"
OUT_DIR.mkdir(parents=True, exist_ok=True)


def parse_vtt(path: Path) -> list[dict]:
    if not path.exists():
        return []
    text = path.read_text(encoding="utf-8", errors="replace")
    blocks = re.split(r"\r?\n\r?\n", text)
    cues: list[dict] = []
    ts_re = re.compile(r"(\d{2}):(\d{2}):(\d{2})[.,](\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2})[.,](\d{3})")
    for blk in blocks:
        lines = [l.strip() for l in blk.splitlines() if l.strip()]
        if not lines:
            continue
        m = None
        idx = 0
        for i, l in enumerate(lines):
            m = ts_re.search(l)
            if m:
                idx = i
                break
        if not m:
            continue
        h1, m1, s1, ms1, h2, m2, s2, ms2 = map(int, m.groups())
        t0 = h1 * 3600 + m1 * 60 + s1 + ms1 / 1000.0
        t1 = h2 * 3600 + m2 * 60 + s2 + ms2 / 1000.0
        body = " ".join(lines[idx + 1 :])
        body = re.sub(r"<[^>]+>", "", body)
        body = re.sub(r"\s+", " ", body).strip()
        if not body:
            continue
        if cues and cues[-1]["text"] == body and t0 - cues[-1]["end"] < 0.5:
            cues[-1]["end"] = max(cues[-1]["end"], t1)
        else:
            cues.append({"start": round(t0, 2), "end": round(t1, 2), "text": body})
    return cues


def find_candidate() -> tuple[str, str, float, bool]:
    queries = [
        "ytsearch6:GMMTV OFFICIAL Eng Sub EP.1 1/4",
        "ytsearch6:Ch3Thailand Eng Sub EP.1",
    ]
    for q in queries:
        res = subprocess.run(
            ["yt-dlp", q, "--flat-playlist", "--dump-json", "--no-warnings"],
            capture_output=True, text=True, encoding="utf-8", errors="replace"
        )
        for line in res.stdout.splitlines():
            if not line.strip():
                continue
            item = json.loads(line)
            vid = item.get("id")
            dur = item.get("duration") or 0
            title = item.get("title", "")
            if not vid or dur < 420 or dur > 1800:
                continue
            info_res = subprocess.run(
                ["yt-dlp", f"https://www.youtube.com/watch?v={vid}", "--dump-single-json", "--skip-download", "--no-warnings"],
                capture_output=True, text=True, encoding="utf-8", errors="replace"
            )
            if info_res.returncode != 0:
                continue
            info = json.loads(info_res.stdout)
            subs = info.get("subtitles") or {}
            auto = info.get("automatic_captions") or {}
            has_en = any(k.startswith("en") for k in subs.keys())
            has_th = any(k.startswith("th") for k in subs.keys()) or any(k.startswith("th") for k in auto.keys())
            if has_en and has_th:
                print(f"[FOUND] {vid} ({dur}s) | EN manual={has_en} TH manual={any(k.startswith('th') for k in subs)} | {title}", flush=True)
                return vid, title, float(dur), any(k.startswith("th") for k in subs)
    raise RuntimeError("No Thai drama with EN+TH subtitles found")


def pick_best_window(en_cues: list[dict], lo: float, hi: float, win: float = 90.0) -> tuple[float, float]:
    best_t = lo
    best_score = -1
    t = lo
    while t + win <= hi:
        score = sum(len(c["text"]) for c in en_cues if c["start"] >= t and c["end"] <= t + win)
        if score > best_score:
            best_score = score
            best_t = t
        t += 15.0
    return best_t, best_t + win


def main():
    vid, title, dur, has_manual_th = find_candidate()
    url = f"https://www.youtube.com/watch?v={vid}"
    base = OUT_DIR / vid

    print(f"[DL] Downloading audio + EN/TH subtitles for {vid}...", flush=True)
    sub_args = ["--write-subs", "--sub-langs", "en,th", "--sub-format", "vtt"]
    if not has_manual_th:
        sub_args.append("--write-auto-subs")
    subprocess.run(
        [
            "yt-dlp", url, "-x", "--audio-format", "wav",
            "--postprocessor-args", "ffmpeg:-ar 16000 -ac 1",
            *sub_args,
            "-o", f"{base}.%(ext)s", "--no-warnings"
        ],
        check=True
    )

    wav_full = base.with_suffix(".wav")
    en_vtts = sorted(OUT_DIR.glob(f"{vid}.en*.vtt"))
    th_vtts = sorted(OUT_DIR.glob(f"{vid}.th*.vtt"))
    if not en_vtts:
        raise RuntimeError("Missing EN vtt")
    en_cues = parse_vtt(en_vtts[0])
    th_cues = parse_vtt(th_vtts[0]) if th_vtts else []
    print(f"[SUBS] EN cues={len(en_cues)} ({en_vtts[0].name}), TH cues={len(th_cues)}", flush=True)

    # Pick 3 dialogue-dense 90s scenes in early / middle / late thirds (avoiding 0..60s intro & last 60s outro)
    usable_lo = 60.0
    usable_hi = max(usable_lo + 300.0, dur - 60.0)
    span = (usable_hi - usable_lo) / 3.0
    windows = [
        pick_best_window(en_cues, usable_lo + i * span, usable_lo + (i + 1) * span, win=90.0)
        for i in range(3)
    ]

    envs = {}
    for idx, (t0, t1) in enumerate(windows, start=1):
        name = f"drama_scene{idx}"
        wav_name = f"e2e_{name}.wav"
        wav_out = DATA_DIR / wav_name
        subprocess.run(
            ["ffmpeg", "-y", "-ss", f"{t0:.2f}", "-t", f"{t1 - t0:.2f}", "-i", str(wav_full), "-ar", "16000", "-ac", "1", str(wav_out)],
            capture_output=True, check=True
        )
        scene_en = [
            {"start": round(c["start"] - t0, 2), "end": round(c["end"] - t0, 2), "text": c["text"]}
            for c in en_cues if c["end"] > t0 + 0.5 and c["start"] < t1 - 0.5
        ]
        scene_th = [
            {"start": round(c["start"] - t0, 2), "end": round(c["end"] - t0, 2), "text": c["text"]}
            for c in th_cues if c["end"] > t0 + 0.5 and c["start"] < t1 - 0.5
        ]
        en_text = " ".join(c["text"] for c in scene_en)
        th_text = " ".join(c["text"] for c in scene_th)
        envs[name] = {
            "wav": wav_name,
            "duration_sec": round(t1 - t0, 2),
            "source_start_sec": round(t0, 1),
            "source_end_sec": round(t1, 1),
            "text": th_text,
            "en_ref": en_text,
            "en_cues": scene_en,
            "th_cues": scene_th,
        }
        print(f"  [{name}] {t0:.0f}s..{t1:.0f}s | EN cues={len(scene_en)} ({len(en_text)} chars) | TH cues={len(scene_th)} ({len(th_text)} chars)", flush=True)

    manifest = {
        "video_id": vid,
        "title": title,
        "url": url,
        "has_manual_th": has_manual_th,
        "envs": envs,
    }
    manifest_path = DATA_DIR / "e2e_drama_manifest.json"
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[OK] Saved {manifest_path}", flush=True)


if __name__ == "__main__":
    main()
