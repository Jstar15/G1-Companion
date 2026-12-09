"""
Three-engine device benchmark: offline Zipformer vs Android native (SODA) vs gpt-realtime-1.5.

All runs go through the same app build with Auto-Adaptive Audio and Neural Adaptive Audio ON, so the
only variable is the ASR engine. Clips are the Set 4 clean/moderate and hard-stress suites (10 clips).

Writes a markdown report with per-clip CER, per-engine aggregates and the raw S/D/I split.

Usage:
    python bench_engines_device.py
    python bench_engines_device.py --clips set4_short_phrases,set4_quiet_convo
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

LOGS = ROOT / "logs" / "phone_experiments.jsonl"
OUT_MD = ROOT / "DEVICE_ENGINE_BENCH.md"

CLIPS = [
    # Set 4 fresh (clean / moderate)
    "set4_short_phrases", "set4_quiet_convo", "set4_busy_street", "set4_cafe_music", "set4_reverb_drama",
    # Set 4 hard stress
    "stress_noisy_short_phrases", "stress_heavy_street", "stress_loud_cafe_chatter",
    "stress_distant_reverb", "stress_loud_music_bar",
]
MODES = ["zipformer_onnx", "onnx", "cloud_onnx"]


def run_one(stem: str, mode: str) -> None:
    subprocess.run(
        [sys.executable, "run_phone_benchmark.py", "--set", "set1", "--wav", f"{stem}.wav",
         "--meta", f"{stem}.json", "--modes", mode, "--run-id", f"eng-{stem}"],
        cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace",
    )


def load_rows(stems: list[str]) -> dict:
    rows = [json.loads(l) for l in LOGS.read_text(encoding="utf-8").splitlines() if l.strip()]
    want = {f"eng-{s}" for s in stems}
    out = {}
    for r in rows:
        if r.get("run_id") in want:
            out[(r["run_id"], r["mode"])] = r
    return out


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--clips", default=",".join(CLIPS))
    args = ap.parse_args()
    stems = [c.strip() for c in args.clips.split(",") if c.strip()]

    t0 = time.time()
    for i, stem in enumerate(stems, 1):
        for mode in MODES:
            print(f"[{i}/{len(stems)}] {stem} :: {mode}", flush=True)
            run_one(stem, mode)

    rows = load_rows(stems)
    metrics = {}
    for stem in stems:
        for mode in MODES:
            r = rows.get((f"eng-{stem}", mode))
            metrics[(stem, mode)] = r

    def cer(stem, mode):
        r = metrics.get((stem, mode))
        return r["cer_pct"] if r else None

    lines = []
    lines.append("# Device ASR engine benchmark — Zipformer vs Android native vs gpt-realtime-1.5\n")
    lines.append("All runs: Pixel 7, same APK, **Auto-Adaptive Audio ON**, **Neural Adaptive Audio ON**, "
                 "language `th`, same 10 clips (Set 4 fresh + Set 4 hard stress).\n")
    lines.append(f"Measured {time.strftime('%Y-%m-%d %H:%M')} · device time {time.time()-t0:.0f}s\n")
    lines.append("| Clip | Zipformer CER | Android native CER | gpt-realtime-1.5 CER | Winner |")
    lines.append("|---|---|---|---|---|")
    for stem in stems:
        vals = {m: cer(stem, m) for m in MODES}
        ok = {m: v for m, v in vals.items() if v is not None}
        win = min(ok, key=ok.get) if ok else "—"
        pretty = {"zipformer_onnx": "Zipformer", "onnx": "Android native", "cloud_onnx": "gpt-realtime-1.5"}
        lines.append(
            f"| `{stem}` | " + " | ".join(
                (f"{vals[m]:.2f}%" if vals[m] is not None else "—") for m in MODES
            ) + f" | {pretty[win]} |"
        )

    lines.append("")
    lines.append("## Aggregate\n")
    lines.append("| Engine | Mean CER | Mean accuracy | Deletions | Insertions | Substitutions | Mean infer ms |")
    lines.append("|---|---|---|---|---|---|---|")
    for mode in MODES:
        vals = [metrics[(s, mode)] for s in stems if metrics.get((s, mode))]
        if not vals:
            lines.append(f"| {mode} | — | — | — | — | — | — |")
            continue
        mean_cer = sum(v["cer_pct"] for v in vals) / len(vals)
        lines.append(
            f"| {mode} | **{mean_cer:.2f}%** | **{max(0.0, 100-mean_cer):.2f}%** | "
            f"{sum(v['dels'] for v in vals)} | {sum(v['ins'] for v in vals)} | "
            f"{sum(v['subs'] for v in vals)} | {sum(v.get('avg_infer_ms', 0) for v in vals)/len(vals):.2f} |"
        )

    # clean vs hard split
    clean = [s for s in stems if not s.startswith("stress_")]
    hard = [s for s in stems if s.startswith("stress_")]
    lines.append("")
    lines.append("## Clean/moderate vs hard-stress split\n")
    lines.append("| Engine | Clean (5 clips) | Hard stress (5 clips) |")
    lines.append("|---|---|---|")
    for mode in MODES:
        def mean_for(group):
            vals = [metrics[(s, mode)]["cer_pct"] for s in group if metrics.get((s, mode))]
            return f"{sum(vals)/len(vals):.2f}%" if vals else "—"
        lines.append(f"| {mode} | {mean_for(clean)} | {mean_for(hard)} |")

    OUT_MD.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print("\n".join(lines[-14:]))
    print(f"\n[OUT] {OUT_MD}")


if __name__ == "__main__":
    main()
