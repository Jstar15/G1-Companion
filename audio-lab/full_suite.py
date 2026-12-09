"""
Full-suite benchmark â€” every test set we own, one table, candidate vs anchor.

v2 (fast cycle): models load once per process, the v3.7 anchor is cached forever, the v3_zero
diagnostic chain is dropped, clips run in parallel, and a hard regression aborts the run immediately
so a bad generation costs seconds instead of 20 minutes.

Why each speedup is legitimate rather than a shortcut:
  * anchor cache  â€” the anchor is deterministic per clip; recomputing it every generation is pure waste
  * no v3_zero    â€” it is a diagnostic ablation, not part of the decision
  * model reuse   â€” the recogniser and VAD are stateless
  * parallel      â€” clips are independent
  * early abort   â€” a âˆ’18% clip cannot be rescued by the remaining ones

Usage:
    python full_suite.py --tier fast --label gen1
    python full_suite.py --tier full --label gen1 --jobs 4 --abort-below -6
    python full_suite.py --tier fast --refresh-anchor

Outputs:
    logs/suite/suite_<label>.json     per-clip rows + rollup
    logs/suite/anchor_cache.json      anchor accuracy, computed once
"""

from __future__ import annotations

import argparse
import json
import sys
import time
from concurrent.futures import ProcessPoolExecutor, as_completed
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

DATA_DIR = ROOT / "data"
OUT_DIR = ROOT / "logs" / "suite"
OUT_DIR.mkdir(parents=True, exist_ok=True)

PRIORS = {
    "stress_noisy_short_phrases": (0.50, 0.08, 0.48),
    "stress_heavy_street": (0.45, 0.05, 0.55),
    "stress_loud_cafe_chatter": (0.60, 0.12, 0.38),
    "stress_distant_reverb": (0.50, 0.05, 0.25),
    "stress_loud_music_bar": (0.45, 0.55, 0.18),
    "set5_thai_drama_bgm": (0.45, 0.55, 0.18),
    "set5_overlapping_restaurant": (0.60, 0.12, 0.38),
    "set5_street_vendor_scooters": (0.45, 0.05, 0.55),
    "set5_distant_whisper_reverb": (0.50, 0.05, 0.25),
    "short_phrases": (0.50, 0.08, 0.48),
    "cafe_music": (0.60, 0.30, 0.20),
    "cafe_crowd": (0.60, 0.12, 0.38),
    "music_dialogue": (0.45, 0.55, 0.18),
    "distant_soft": (0.50, 0.05, 0.25),
    "transit_rumble": (0.45, 0.05, 0.55),
    "cafe_chatter": (0.60, 0.12, 0.38),
    "busy_street": (0.45, 0.05, 0.55),
    "drama_music": (0.45, 0.55, 0.18),
    "quiet_podcast": (0.70, 0.04, 0.10),
    "heavy_thai_news_anchor": (0.75, 0.04, 0.10),
    "heavy_thai_news_report": (0.70, 0.05, 0.15),
    "heavy_thai_podcast_solo": (0.75, 0.04, 0.08),
    "heavy_thai_podcast_convo": (0.75, 0.04, 0.10),
    "heavy_thai_street_khaosan": (0.55, 0.05, 0.45),
    "heavy_thai_street_songwat": (0.55, 0.05, 0.45),
}

# Suites excluded from ASR scoring: their "reference" is auto-caption text, not ground truth.
# e2e: 20-34 chars/sec (impossible for Thai speech), contains "&gt;&gt;", mixed Latin ("for",
# "คอction", "sequนงาน") and duplicated sentences. It is a translation-content fixture, not an ASR
# benchmark. Kept on disk; still used by the e2e translation scripts, which read the manifest directly.
RETIRED_SUITES = {"e2e"}

ENV_SUITES = [
    ("set5", "fast", "set5_extreme_manifest.json"),
    ("set3", "fast", "set3_env_manifest.json"),
    ("set4-hard", "full", "set4_hard_stress_manifest.json"),
    ("set4-fresh", "full", "set4_fresh_manifest.json"),
    ("hard", "full", "hard_scenes_manifest.json"),
    ("bt", "full", "bt_env_manifest.json"),
    ("g1", "full", "g1_env_manifest.json"),
    ("real", "full", "real_env_manifest.json"),
    ("e2e", "full", "e2e_drama_manifest.json"),
    ("heavy-dialogue", "full", "heavy_dialogue_manifest.json"),
]

UTTERANCE_SUITES = [
    ("set1", "fast", "trimmed_set1_train.wav", "trimmed_set1_train.json"),
    ("set2", "fast", "trimmed_set2_val.wav", "trimmed_set2_val.json"),
]

# Canary order: the clips that historically moved the most (or broke loudly) go first, so a bad
# generation dies early. Everything else follows in suite order.
CANARY = {
    "set3/cafe_crowd": 0,
    "set5/set5_distant_whisper_reverb": 1,
    "hard/hard_cafe_voodoo": 2,
    "set4-hard/stress_distant_reverb": 3,
    "bt/quiet_podcast": 4,
    "set3/distant_soft": 5,
    "set5/set5_overlapping_restaurant": 6,
    "set3/music_dialogue": 7,
}

_ENG = None


def _init_worker(
    policy: str,
    threads: int,
    quantize_df: bool,
    segment: bool,
    trust_gate: bool,
    device_filters: bool,
    device_agc: bool,
) -> None:
    global _ENG
    from suite_engine import SuiteEngine

    _ENG = SuiteEngine(
        num_threads=threads,
        quantize_df=quantize_df,
        segment=segment,
        trust_gate=trust_gate,
        device_filters=device_filters,
        device_agc=device_agc,
    )


def _score_worker(item: tuple[dict, str]) -> tuple[dict, dict]:
    clip, policy = item
    return clip, _ENG.score(clip, Path(policy), mode="candidate")


def prior_for(env_name: str) -> tuple[float, float, float]:
    """YAMNet (speech, music, noise) prior for an environment.

    The device always has real YAMNet scores; a zero vector is out-of-distribution input and makes
    the policy choose knobs it would never choose live. `hard_*` / `g1_*` / `e2e_*` had no entry and
    silently fell back to zeros, so 11 of 49 clips were scored on a scene the phone never sees.
    """
    if env_name in PRIORS:
        return PRIORS[env_name]
    n = env_name.lower()
    if "music" in n or "drama" in n:
        return (0.45, 0.55, 0.18)
    if "cafe" in n:
        return (0.60, 0.12, 0.38)
    if "street" in n or "transit" in n:
        return (0.45, 0.05, 0.55)
    if "quiet" in n or "podcast" in n or "news" in n:
        return (0.70, 0.04, 0.10)
    if "reverb" in n or "distant" in n or "whisper" in n:
        return (0.50, 0.05, 0.25)
    return (0.50, 0.08, 0.40)


def joined_text(manifest_path: Path) -> str:
    meta = json.loads(manifest_path.read_text(encoding="utf-8"))
    return " ".join(u["text"] for u in meta["utterances"] if u.get("text"))


def build_clips(tier: str) -> list[dict]:
    want = ("fast",) if tier == "fast" else ("fast", "full")
    clips: list[dict] = []

    for suite, suite_tier, manifest_name in ENV_SUITES:
        if suite in RETIRED_SUITES:
            print(f"[RETIRED SUITE] {suite} — reference is auto-caption text, not ground truth", flush=True)
            continue
        if suite_tier not in want:
            continue
        manifest_path = DATA_DIR / manifest_name
        if not manifest_path.exists():
            print(f"[WARN] missing manifest {manifest_name}", file=sys.stderr)
            continue
        manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
        for env_name, info in manifest["envs"].items():
            if info.get("retired"):
                print(f"[RETIRED] {manifest_name}:{env_name} — {info.get('retired_reason', 'not valid')}", flush=True)
                continue
            if not info.get("wav") or not info.get("text"):
                print(f"[WARN] {manifest_name}:{env_name} has no wav/text", file=sys.stderr)
                continue
            clips.append(
                {
                    "suite": suite,
                    "name": f"{suite}/{env_name}",
                    "wav": info["wav"],
                    "text": info["text"],
                    "prior": prior_for(env_name),
                }
            )

    for suite, suite_tier, wav, meta in UTTERANCE_SUITES:
        if suite_tier not in want or not (DATA_DIR / wav).exists():
            continue
        clips.append(
            {
                "suite": suite,
                "name": f"{suite}/whole",
                "wav": wav,
                "text": joined_text(DATA_DIR / meta),
                "prior": (0.0, 0.0, 0.0),
            }
        )

    if "full" in want:
        set1_text = joined_text(DATA_DIR / "trimmed_set1_train.json")
        for db in (0, 6, 12, 18, 24, 30):
            wav = f"quiet_set1_m{db:02d}.wav"
            if (DATA_DIR / wav).exists():
                clips.append(
                    {"suite": "ladder", "name": f"ladder/m{db:02d}", "wav": wav, "text": set1_text, "prior": (0.0, 0.0, 0.0)}
                )
        for db in (0, 18, 24, 27):
            wav, meta = f"quiet_short_phrases_m{db:02d}.wav", f"quiet_short_phrases_m{db:02d}.json"
            if (DATA_DIR / wav).exists():
                clips.append(
                    {
                        "suite": "short",
                        "name": f"short/m{db:02d}",
                        "wav": wav,
                        "text": joined_text(DATA_DIR / meta),
                        "prior": (0.60, 0.02, 0.35),
                    }
                )

    clips.sort(key=lambda c: (CANARY.get(c["name"], 100), c["suite"], c["name"]))
    return clips


def fill_anchor_cache(
    clips: list[dict], policy: str, threads: int, segment: bool = True, device_agc: bool = False
) -> int:
    from suite_engine import SuiteEngine, cache_key

    eng = SuiteEngine(num_threads=threads, segment=segment, device_filters=False, device_agc=device_agc)
    missing = [c for c in clips if cache_key(c) not in eng.anchor_cache]
    if not missing:
        print(f"[ANCHOR] all {len(clips)} clips cached")
        return 0
    print(f"[ANCHOR] computing {len(missing)} missing (one-off, cached to logs/suite/anchor_cache.json)")
    for i, c in enumerate(missing, 1):
        t = time.time()
        eng.score(c, Path(policy), mode="anchor")
        eng.save_anchor_cache()
        print(f"  [{i}/{len(missing)}] {c['name']:<34s} {time.time() - t:.1f}s", flush=True)
    return len(missing)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--tier", choices=["fast", "full"], default="fast")
    ap.add_argument("--label", default="adhoc")
    ap.add_argument("--policy", default=None)
    ap.add_argument("--jobs", type=int, default=1)
    ap.add_argument("--threads", type=int, default=2)
    ap.add_argument("--threads-per-worker", type=int, default=2)
    ap.add_argument("--limit", type=int, default=None)
    ap.add_argument("--refresh-anchor", action="store_true")
    ap.add_argument(
        "--quantize-df",
        action="store_true",
        help="Mirror the device's quantised df bands instead of scoring the raw continuous mean",
    )
    ap.add_argument(
        "--no-segment",
        dest="segment",
        action="store_false",
        help="Decode whole clips instead of device-style Silero segmentation (legacy, OOMs on set1)",
    )
    ap.add_argument("--no-parallel-anchor", action="store_true", help="Anchor pass is always serial")
    ap.add_argument(
        "--device-filters",
        action="store_true",
        help="Apply the device's decode guards. OFF by default: the PC AGC mirror is still pre-fix "
        "(BUG-1b), so quiet clips freeze and the RMS guard then drops real speech (measured: "
        "short/m24 12/12 segments dropped, 95.74%% -> 0%%).",
    )
    ap.add_argument(
        "--no-device-agc",
        dest="device_agc",
        action="store_false",
        help="Use the stale pre-c0ffa49 AGC mirror (7 dB hot; only for reproducing old numbers)",
    )
    ap.set_defaults(device_agc=True)
    ap.add_argument(
        "--trust-gate",
        action="store_true",
        help="Drop segments the utterance trust gate rejects (models/utterance_gate.json)",
    )
    ap.add_argument(
        "--abort-below",
        type=float,
        default=-6.0,
        help="Abort (and revert) if any clip lands this far below the anchor. 0 disables.",
    )
    args = ap.parse_args()

    from suite_engine import SuiteEngine, ANCHOR_CACHE

    policy = (ROOT / args.policy).resolve() if args.policy else None
    if policy is None:
        import train_v3_multiknob_policy as tv

        policy = Path(tv.ONNX_OUT_PATH)
    if not policy.exists():
        raise SystemExit(f"missing policy: {policy}")

    if args.refresh_anchor and ANCHOR_CACHE.exists():
        ANCHOR_CACHE.unlink()

    clips = build_clips(args.tier)
    if args.limit:
        clips = clips[: args.limit]

    print(f"[SUITE] tier={args.tier} policy={policy.name} clips={len(clips)} jobs={args.jobs}", flush=True)
    fill_anchor_cache(clips, str(policy), args.threads, segment=args.segment, device_agc=args.device_agc)

    eng = SuiteEngine(
        num_threads=args.threads,
        quantize_df=args.quantize_df,
        segment=args.segment,
        trust_gate=args.trust_gate,
        device_filters=args.device_filters,
        device_agc=args.device_agc,
    )
    rows, aborted, reason = [], False, ""
    t0 = time.time()

    if args.jobs > 1:
        with ProcessPoolExecutor(
            max_workers=args.jobs,
            initializer=_init_worker,
            initargs=(
                str(policy),
                args.threads_per_worker,
                args.quantize_df,
                args.segment,
                args.trust_gate,
                args.device_filters,
                args.device_agc,
            ),
        ) as pool:
            futures = [pool.submit(_score_worker, (c, str(policy))) for c in clips]
            for fut in as_completed(futures):
                clip, res = fut.result()
                row = _make_row(eng, clip, res)
                rows.append(row)
                _print_row(row, len(rows), len(clips))
                if args.abort_below and row["delta"] <= args.abort_below:
                    aborted, reason = True, f"{row['name']} delta {row['delta']:+.2f}% <= {args.abort_below}%"
                    for f in futures:
                        f.cancel()
                    break
    else:
        for i, c in enumerate(clips, 1):
            res = eng.score(c, policy, mode="candidate")
            row = _make_row(eng, c, res)
            rows.append(row)
            _print_row(row, i, len(clips))
            if args.abort_below and row["delta"] <= args.abort_below:
                aborted, reason = True, f"{row['name']} delta {row['delta']:+.2f}% <= {args.abort_below}%"
                break

    report(rows, args, policy, time.time() - t0, aborted, reason)


def _make_row(eng, clip: dict, res: dict) -> dict:
    from suite_engine import cache_key

    key = cache_key(clip)
    anchor = res.get("anchor") or eng.anchor_cache.get(key, {})
    cand = res.get("candidate") or {}
    return {
        "suite": clip["suite"],
        "name": clip["name"],
        "wav": clip["wav"],
        "anchor_acc": anchor.get("acc"),
        "cand_acc": cand.get("acc"),
        "delta": round((cand.get("acc") or 0) - (anchor.get("acc") or 0), 2),
        "subs": cand.get("S", 0),
        "dels": cand.get("D", 0),
        "ins": cand.get("I", 0),
        "ref_chars": cand.get("ref_len", 0),
    }


def _print_row(row: dict, i: int, n: int) -> None:
    a = row["anchor_acc"] if row["anchor_acc"] is not None else float("nan")
    c = row["cand_acc"] if row["cand_acc"] is not None else float("nan")
    print(
        f"  [{i:2d}/{n}] {row['name']:<34s} anchor {a:6.2f}% cand {c:6.2f}% ({row['delta']:+6.2f}%) "
        f"S/D/I {row['subs']}/{row['dels']}/{row['ins']}",
        flush=True,
    )


def report(rows, args, policy, elapsed, aborted, reason) -> None:
    suites: dict[str, list[dict]] = {}
    for row in rows:
        suites.setdefault(row["suite"], []).append(row)

    print(f"\n## Suite report â€” {args.label}  ({elapsed:.0f}s)\n")
    print("| Suite | Clips | Anchor | Candidate | Delta | Verdict |")
    print("|---|---|---|---|---|---|")
    scored = []
    for suite, items in suites.items():
        ok = [r for r in items if r["anchor_acc"] is not None and r["cand_acc"] is not None]
        if not ok:
            continue
        scored.extend(ok)
        a = sum(r["anchor_acc"] for r in ok) / len(ok)
        c = sum(r["cand_acc"] for r in ok) / len(ok)
        d = c - a
        verdict = "better" if d > 0.5 else ("worse" if d < -0.5 else "flat")
        print(f"| {suite} | {len(ok)} | {a:.2f}% | {c:.2f}% | {d:+.2f}% | {verdict} |")
    aa = sum(r["anchor_acc"] for r in scored) / max(1, len(scored))
    cc = sum(r["cand_acc"] for r in scored) / max(1, len(scored))
    print(f"| **ALL** | **{len(scored)}** | **{aa:.2f}%** | **{cc:.2f}%** | **{cc - aa:+.2f}%** | |")

    worst = sorted(scored, key=lambda r: r["delta"])[:3]
    print("\nWorst rows:")
    for r in worst:
        print(f"  {r['name']:<34s} {r['delta']:+.2f}%  S/D/I {r['subs']}/{r['dels']}/{r['ins']}")

    if aborted:
        print(f"\n[DECISION] REVERT â€” aborted early: {reason}")
        print("[NEXT] git checkout -- audio-lab/models/  (candidate did not survive the canary)")
    elif len(scored) == 0:
        print("\n[DECISION] NO DATA")
    else:
        delta = cc - aa
        print(f"\n[DECISION] {'KEEP candidate' if delta > 0.5 else 'REVERT'} â€” mean delta {delta:+.2f}%")
        if delta <= 0.5:
            print("[NEXT] git checkout -- audio-lab/models/")

    out = {
        "label": args.label,
        "tier": args.tier,
        "policy": str(policy),
        "ts": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "elapsed_sec": round(elapsed, 1),
        "aborted": aborted,
        "abort_reason": reason,
        "overall": {"anchor": round(aa, 2), "cand": round(cc, 2), "delta": round(cc - aa, 2)},
        "suites": {
            s: {"n": len(v), "anchor": round(sum(r["anchor_acc"] for r in v) / len(v), 2),
                "cand": round(sum(r["cand_acc"] for r in v) / len(v), 2)}
            for s, v in suites.items()
            if all(r["anchor_acc"] is not None and r["cand_acc"] is not None for r in v)
        },
        "rows": rows,
    }
    path = OUT_DIR / f"suite_{args.label}.json"
    path.write_text(json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[OUT] {path}")


if __name__ == "__main__":
    main()

