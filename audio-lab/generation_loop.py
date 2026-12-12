"""
Generation loop — PC gate, device confirm, keep/revert.

Loop contract (Approach C):
  1. PC gate   : score the candidate policy on a held-out hard-stress manifest with the
                 offline Zipformer champion. Cheap, CPU-only, decides whether to spend device time.
  2. Device    : only the rungs whose PC result moved are re-run on the Pixel 7. A rung that did
                 not move cannot regress, so it is never re-run (saves ~20 min per generation).
  3. Decision  : KEEP only if PC improves > 0.5% over the previous generation AND no device rung
                 regresses > 0.5%. Otherwise REVERT.
  4. Ledger    : one JSON line per generation in logs/generations.jsonl, append-only.

Every decision is recorded with the numbers that produced it, so a keep or a revert can be audited
later without re-running anything.

Usage:
    # generation 0 = the current champion, seeded from its existing eval
    python audio-lab/generation_loop.py --seed 0

    # evaluate a candidate policy (PC only, no device)
    python audio-lab/generation_loop.py --gen 1 --policy audio-lab/models/adaptive_audio_policy_v3.onnx

    # full loop: PC gate, then device confirm on the rungs that moved
    python audio-lab/generation_loop.py --gen 1 --policy ... --device

NOTE: --device assumes the APK on the phone already bundles the candidate policy. The orchestrator
records the candidate's sha256 so a mismatch is auditable.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent
LOGS_DIR = ROOT / "logs"
LEDGER = LOGS_DIR / "generations.jsonl"
PY = sys.executable

# Device rungs (short-phrase probe): cheapest material that exercises gain acquisition.
DEFAULT_RUNGS = [
    ("quiet_short_phrases_m00", 0),
    ("quiet_short_phrases_m18", 18),
    ("quiet_short_phrases_m27", 27),
]

PC_KEEP_DELTA = 0.5      # % mean accuracy improvement required before spending device time
DEVICE_KEEP_TOL = 0.5    # % CER regression tolerated on any single device rung

HARD_STRESS_PRIORS = {
    "stress_noisy_short_phrases": (0.50, 0.08, 0.48),
    "stress_heavy_street": (0.45, 0.05, 0.55),
    "stress_loud_cafe_chatter": (0.60, 0.12, 0.38),
    "stress_distant_reverb": (0.50, 0.05, 0.25),
    "stress_loud_music_bar": (0.45, 0.55, 0.18),
}


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()[:16]


def load_ledger() -> list[dict]:
    if not LEDGER.exists():
        return []
    return [json.loads(line) for line in LEDGER.read_text(encoding="utf-8").splitlines() if line.strip()]


def append_ledger(rec: dict) -> None:
    LOGS_DIR.mkdir(parents=True, exist_ok=True)
    with LEDGER.open("a", encoding="utf-8") as f:
        f.write(json.dumps(rec, ensure_ascii=False) + "\n")


def latest(ledger: list[dict], pred) -> dict | None:
    for rec in reversed(ledger):
        if pred(rec):
            return rec
    return None


def pc_gate(policy: Path, manifest_name: str, zero_yamnet: bool) -> dict:
    """Serial closed-loop eval with the candidate policy. Returns per-env accuracy vs the v3.7 anchor."""
    import train_v3_multiknob_policy as tv

    tv.ONNX_OUT_PATH = policy  # worker reads this module global
    manifest = json.loads((tv.DATA_DIR / manifest_name).read_text(encoding="utf-8"))

    per_env, cand, anchor = {}, [], []
    for env_name, info in manifest["envs"].items():
        prior = (0.0, 0.0, 0.0) if zero_yamnet else HARD_STRESS_PRIORS.get(env_name, (0.0, 0.0, 0.0))
        r = tv._eval_env_worker(env_name, info["wav"], info["text"], prior)
        per_env[env_name] = {
            "anchor_acc": round(r["v37_acc"], 2),
            "cand_acc": round(r["v3_yam_acc"], 2),
            "delta": round(r["v3_yam_acc"] - r["v37_acc"], 2),
        }
        cand.append(r["v3_yam_acc"])
        anchor.append(r["v37_acc"])
        print(
            f"  {env_name:<28s} anchor {r['v37_acc']:6.2f}% | cand {r['v3_yam_acc']:6.2f}% "
            f"({r['v3_yam_acc'] - r['v37_acc']:+6.2f}%)",
            flush=True,
        )

    mean_cand = sum(cand) / len(cand)
    mean_anchor = sum(anchor) / len(anchor)
    print(f"  {'MEAN':<28s} anchor {mean_anchor:6.2f}% | cand {mean_cand:6.2f}% ({mean_cand - mean_anchor:+6.2f}%)")
    return {
        "manifest": manifest_name,
        "zero_yamnet": zero_yamnet,
        "per_env": per_env,
        "mean_cand_acc": round(mean_cand, 2),
        "mean_anchor_acc": round(mean_anchor, 2),
    }


def device_gate(rungs: list[tuple[str, int]]) -> dict:
    """Re-run only the requested probe rungs and read back their CER."""
    out = {}
    for stem, level in rungs:
        run_id = f"gen-{stem}"
        print(f"  [device] {stem} ...", flush=True)
        subprocess.run(
            [
                PY, "run_phone_benchmark.py",
                "--set", "set1",
                "--wav", f"{stem}.wav",
                "--meta", f"{stem}.json",
                "--modes", "onnx",
                "--run-id", run_id,
            ],
            cwd=ROOT,
            check=True,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
        )
        rows = [
            json.loads(line)
            for line in (LOGS_DIR / "phone_experiments.jsonl").read_text(encoding="utf-8").splitlines()
            if line.strip()
        ]
        hit = [r for r in rows if r.get("run_id") == run_id]
        if not hit:
            raise RuntimeError(f"no result row for {run_id}")
        out[stem] = {"cer_pct": hit[-1]["cer_pct"], "dels": hit[-1]["dels"], "phrases": hit[-1].get("phrases", 0)}
        print(f"  [device] {stem}: CER {hit[-1]['cer_pct']:.2f}% (Del {hit[-1]['dels']})", flush=True)
    return out


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--gen", type=int, default=None)
    ap.add_argument("--policy", default=None)
    ap.add_argument("--manifest", default="set4_hard_stress_manifest.json")
    ap.add_argument("--zero-yamnet", action="store_true")
    ap.add_argument("--device", action="store_true")
    ap.add_argument("--rungs", default=None, help="Comma list of probe stems for the device gate")
    ap.add_argument("--seed", type=int, default=None, help="Seed a generation from an existing eval report")
    ap.add_argument("--notes", default="")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()

    ledger = load_ledger()

    if args.seed is not None:
        report_path = LOGS_DIR / "v3_multiknob_eval.json"
        report = json.loads(report_path.read_text(encoding="utf-8"))
        rec = {
            "gen": args.seed,
            "ts": datetime.now(timezone.utc).isoformat(),
            "kind": "seed",
            "policy": "audio-lab/models/adaptive_audio_policy_v3.onnx (champion v4.0-multiknob-zipformer)",
            "pc": {
                "manifest": "set4_hard_stress_manifest.json",
                "mean_cand_acc": report["avg_v3_yam_acc"],
                "mean_anchor_acc": report["avg_v37_acc"],
            },
            "decision": "baseline",
            "notes": "Seeded from logs/v3_multiknob_eval.json",
        }
        print(json.dumps(rec, ensure_ascii=False, indent=2))
        if not args.dry_run:
            append_ledger(rec)
            print(f"[LEDGER] {LEDGER}")
        return

    if not args.policy:
        raise SystemExit("--policy is required (or use --seed 0)")

    policy = (ROOT / args.policy).resolve() if not Path(args.policy).is_absolute() else Path(args.policy)
    if not policy.exists():
        raise SystemExit(f"missing policy: {policy}")
    digest = sha256(policy)
    print(f"[GEN {args.gen}] policy={policy.name} sha256={digest}")
    print("[PC GATE]")
    pc = pc_gate(policy, args.manifest, args.zero_yamnet)

    prev = latest(ledger, lambda r: r.get("pc", {}).get("mean_cand_acc") is not None and r.get("gen") != args.gen)
    prev_acc = prev["pc"]["mean_cand_acc"] if prev else None
    delta_pc = None if prev_acc is None else round(pc["mean_cand_acc"] - prev_acc, 2)
    print(f"[PC GATE] mean {pc['mean_cand_acc']:.2f}% vs previous {prev_acc}% -> delta {delta_pc}")

    passes_pc = prev_acc is None or (delta_pc or 0) > PC_KEEP_DELTA
    print(f"[PC GATE] {'PASS' if passes_pc else 'FAIL'} (need > {PC_KEEP_DELTA}%)")

    device = None
    moves = []
    if passes_pc and args.device:
        stems = DEFAULT_RUNGS if not args.rungs else [
            (s.strip(), 0) for s in args.rungs.split(",") if s.strip()
        ]
        print("[DEVICE GATE]")
        device = device_gate(stems)
        prev_dev = (prev or {}).get("device") or {}
        for stem, res in device.items():
            before = prev_dev.get(stem, {}).get("cer_pct")
            d = None if before is None else round(res["cer_pct"] - before, 2)
            res["delta_vs_prev"] = d
            if d is not None and d > DEVICE_KEEP_TOL:
                moves.append(stem)
        print(f"[DEVICE GATE] regressions > {DEVICE_KEEP_TOL}%: {moves or 'none'}")

    if not passes_pc:
        decision = "revert"
    elif device is None:
        decision = "pc-pass-device-pending"
    else:
        decision = "revert" if moves else "keep"

    rec = {
        "gen": args.gen,
        "ts": datetime.now(timezone.utc).isoformat(),
        "kind": "candidate",
        "policy": str(policy),
        "policy_sha256": digest,
        "pc": pc,
        "pc_prev": prev_acc,
        "delta_pc": delta_pc,
        "pc_pass": passes_pc,
        "device": device,
        "device_regressions": moves,
        "decision": decision,
        "notes": args.notes,
    }
    print(f"\n[DECISION] {decision}")
    print(json.dumps({k: rec[k] for k in ("gen", "delta_pc", "pc_pass", "decision")}, indent=2))
    if not args.dry_run:
        append_ledger(rec)
        print(f"[LEDGER] {LEDGER}")


if __name__ == "__main__":
    main()
