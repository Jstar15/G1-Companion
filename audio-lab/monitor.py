import json
import sys
from pathlib import Path

LOG_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\logs")
STATUS_FILE = LOG_DIR / "status.json"
RUNS_FILE = LOG_DIR / "runs.jsonl"


def main():
    if not STATUS_FILE.exists():
        print("STATUS: No training run started yet.")
        return

    st = json.loads(STATUS_FILE.read_text(encoding="utf-8"))
    print(f"PHASE    : {st.get('phase', 'unknown')} ({st.get('state', 'unknown')})")
    print(f"PROGRESS : {st.get('done', 0)}/{st.get('total', 0)} ({st.get('percent', 0):.1f}%) | elapsed {st.get('elapsed_s', 0):.0f}s")
    if st.get("best_cer") is not None:
        print(f"BEST CER : {st['best_cer']*100:.1f}% | sent={st.get('best_sent_pct', 100):.1f}% | cfg={st.get('best_cfg', '-')}")
    if st.get("message"):
        print(f"INFO     : {st['message']}")
    if st.get("error"):
        print(f"ERROR    : {st['error']}")

    if RUNS_FILE.exists():
        lines = [ln for ln in RUNS_FILE.read_text(encoding="utf-8").splitlines() if ln.strip()]
        if lines:
            print(f"RECENT ({min(3, len(lines))} of {len(lines)}):")
            for ln in lines[-3:]:
                r = json.loads(ln)
                print(f"  - {r.get('label', '?')}: CER={r.get('cer', 0)*100:.1f}% sent={r.get('sent_pct', 100):.1f}% ({r.get('note', '')})")


if __name__ == "__main__":
    main()
