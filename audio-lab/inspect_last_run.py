import json
import sys
from pathlib import Path

n = int(sys.argv[1]) if len(sys.argv) > 1 else 3
p = Path(__file__).resolve().parent / "logs" / "per_env_experiments.jsonl"
lines = p.read_text(encoding="utf-8").strip().splitlines()
for line in lines[-n:]:
    d = json.loads(line)
    print(f"=== {d['run_id']} | {d['mode'].upper()} | Acc={d['overall_acc_pct']}% | CER={d['overall_cer_pct']}% ===")
    for env, v in d["per_env"].items():
        hyp = v.get("hyp", "")[:65]
        print(f"  {env:<16s} acc={v['acc_pct']:5.1f}% (S={v['subs']:3d} D={v['dels']:3d} I={v['ins']:3d}/{v['ref_chars']:3d}) | {hyp}")
