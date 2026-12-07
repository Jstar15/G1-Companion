import json, sys
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8", errors="replace")
n = int(sys.argv[1]) if len(sys.argv) > 1 else 3
lines = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\logs\per_env_experiments.jsonl").read_text(encoding="utf-8").splitlines()
for ln in lines[-n:]:
    d = json.loads(ln)
    print(f"=== {d['run_id']} | {d['mode']} | Overall {d['overall_acc_pct']}% (S={d['subs']} D={d['dels']} I={d['ins']} / {d['ref_chars']}) ===")
    for env, info in d["per_env"].items():
        print(f"  {env:<14s}: {info['acc_pct']:5.1f}% (S={info['subs']:3d} D={info['dels']:3d} I={info['ins']:3d} / {info['ref_chars']:3d}) | {info['hyp'][:72]}")
