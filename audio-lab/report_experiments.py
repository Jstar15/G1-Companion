"""Compact table of phone benchmark runs from logs/phone_experiments.jsonl.

Usage:
    python audio-lab/report_experiments.py --prefix short- quiet-ladder
"""

from __future__ import annotations

import argparse
import json
from pathlib import Path

LOGS = Path(__file__).resolve().parent / "logs" / "phone_experiments.jsonl"


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--prefix", nargs="+", default=None, help="Only run_ids starting with one of these")
    ap.add_argument("--last", type=int, default=0, help="Only the last N matching rows")
    args = ap.parse_args()

    rows = [json.loads(line) for line in LOGS.read_text(encoding="utf-8").splitlines() if line.strip()]
    if args.prefix:
        rows = [r for r in rows if str(r.get("run_id", "")).startswith(tuple(args.prefix))]
    if args.last:
        rows = rows[-args.last:]

    print(f"{'run_id':<30}{'mode':<17}{'CER%':>7}{'sub':>5}{'del':>5}{'ins':>5}{'phr':>5}{'sent%':>7}")
    print("-" * 83)
    for r in rows:
        print(
            f"{str(r.get('run_id')):<30}{str(r.get('mode')):<17}{r.get('cer_pct', 0):>7.2f}"
            f"{r.get('subs', 0):>5}{r.get('dels', 0):>5}{r.get('ins', 0):>5}"
            f"{r.get('phrases', 0):>5}{r.get('sent_pct', 0):>7.1f}"
        )


if __name__ == "__main__":
    main()
