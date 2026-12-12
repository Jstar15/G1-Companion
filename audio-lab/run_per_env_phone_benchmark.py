"""
Zero-Bleed Per-Environment Pixel 7 Benchmark Runner.

Runs each isolated environment WAV from a manifest (e.g. `real_env_manifest.json`
or `set3_env_manifest.json`) independently on the Pixel 7 via EXTRA_AUDIO_SOURCE so
Google SODA's 30s phrase boundaries never bleed across environments.

Outputs exact Character Accuracy % (`max(0, 100 - CER%)`) and Sub/Del/Ins per category.

Usage:
    python audio-lab/run_per_env_phone_benchmark.py --manifest real_env_manifest.json --modes raw rules onnx --run-id v1.3-baseline
"""

from __future__ import annotations

import argparse
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

from run_phone_benchmark import DEVICE_DIR, LOGS_DIR, DATA_DIR, adb, edit_ops, edit_ops_en, run_mode


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", default="real_env_manifest.json")
    parser.add_argument(
        "--modes",
        nargs="+",
        default=["raw", "rules", "onnx"],
        choices=["raw", "agc_only", "rnnoise", "rules", "onnx", "cloud_onnx", "zipformer_onnx"],
    )
    parser.add_argument("--lang", default="th")
    parser.add_argument("--source", choices=["phone", "bluetooth", "glasses"], default="phone")
    parser.add_argument("--run-id", default="per-env")
    parser.add_argument("--device", default=None)
    args = parser.parse_args()

    is_en = args.lang.lower().startswith("en")
    score_fn = edit_ops_en if is_en else edit_ops
    err_label = "WER" if is_en else "CER"

    manifest_path = DATA_DIR / args.manifest
    if not manifest_path.exists():
        print(f"[ERR] Missing {manifest_path}", file=sys.stderr)
        sys.exit(1)

    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    envs: dict[str, dict] = manifest["envs"]

    adb(["shell", "mkdir", "-p", DEVICE_DIR], device=args.device)
    for env_name, info in envs.items():
        wav_path = DATA_DIR / info["wav"]
        adb(["push", str(wav_path), f"{DEVICE_DIR}/{info['wav']}"], device=args.device)

    adb(["shell", "input", "keyevent", "KEYCODE_WAKEUP"], device=args.device, check=False)

    results_by_mode: dict[str, dict] = {}
    for mode in args.modes:
        per_env = {}
        tot_s = tot_d = tot_i = tot_ref = 0
        infer_vals = []
        for env_name, info in envs.items():
            res = run_mode(info["wav"], mode, args.lang, args.device, timeout_sec=180, mic_source=args.source)
            hyp = res.get("fullTranscript", "")
            ref = info["text"]
            s, d, ins_c, rlen = score_fn(ref, hyp)
            cer = (s + d + ins_c) / max(rlen, 1)
            acc = max(0.0, (1.0 - cer) * 100.0)
            per_env[env_name] = {
                "cer_pct": round(cer * 100.0, 1),
                "acc_pct": round(acc, 1),
                "subs": s,
                "dels": d,
                "ins": ins_c,
                "ref_chars": rlen,
                "hyp": hyp,
                "ref": ref,
            }
            tot_s += s
            tot_d += d
            tot_i += ins_c
            tot_ref += rlen
            if res.get("avgInferMs", 0.0) > 0:
                infer_vals.append(float(res["avgInferMs"]))

        overall_cer = (tot_s + tot_d + tot_i) / max(tot_ref, 1)
        overall_acc = max(0.0, (1.0 - overall_cer) * 100.0)
        entry = {
            "ts": datetime.now(timezone.utc).isoformat(),
            "run_id": args.run_id,
            "manifest": args.manifest,
            "mode": mode,
            "overall_cer_pct": round(overall_cer * 100.0, 2),
            "overall_acc_pct": round(overall_acc, 2),
            "subs": tot_s,
            "dels": tot_d,
            "ins": tot_i,
            "ref_chars": tot_ref,
            "avg_infer_ms": round(sum(infer_vals) / max(len(infer_vals), 1), 3) if infer_vals else 0.0,
            "per_env": per_env,
        }
        results_by_mode[mode] = entry
        with (LOGS_DIR / "per_env_experiments.jsonl").open("a", encoding="utf-8") as f:
            f.write(json.dumps(entry, ensure_ascii=False) + "\n")

    env_names = list(envs.keys())
    print(f"\n================ ZERO-BLEED PER-ENV PIXEL 7 BENCHMARK ({args.run_id} | {args.lang}) ================")
    header = f"{'Mode':<9} | {'Overall Acc':>11} | {err_label:>6} | " + " | ".join(f"{e[:13]:>13}" for e in env_names)
    print(header)
    print("-" * len(header))
    for mode in args.modes:
        e = results_by_mode[mode]
        cols = " | ".join(f"{e['per_env'][k]['acc_pct']:>12.1f}%" for k in env_names)
        print(f"{mode:<9} | {e['overall_acc_pct']:>10.2f}% | {e['overall_cer_pct']:>5.1f}% | {cols}")


if __name__ == "__main__":
    main()
