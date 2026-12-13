"""Replay the exact ASR chunk sequence that produced duplicated lines on device.

Drives the real in-app TranslationEngine over adb (`benchmark_translate_json`), pulls the result,
and checks every consecutive pair for the echo pattern: row N+1 starting with row N's translation
(or repeating it outright).
"""
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(r"C:\Users\Jordan\workspace\G1-Companion")
LOGS = ROOT / "audio-lab" / "logs"
ADB = Path(os.environ["USERPROFILE"]) / r"AppData\Local\Android\Sdk\platform-tools\adb.exe"
REMOTE = "/sdcard/Android/data/com.jstar.g1companion/files/audio_lab"
INPUT = "e2e_en_dup_input.json"
MODEL = "gpt-4.1-mini"


def norm(text: str) -> str:
    text = text.lower().replace("\u2019", "'")
    return re.sub(r"\s+", " ", re.sub(r"[^a-z0-9' ]+", " ", text)).strip()


def main() -> int:
    subprocess.run([str(ADB), "shell", f"mkdir -p {REMOTE}; rm -f {REMOTE}/e2e_translate_result.json"], check=True)
    subprocess.run([str(ADB), "push", str(LOGS / INPUT), f"{REMOTE}/{INPUT}"], check=True, capture_output=True)
    subprocess.run([str(ADB), "shell", "am force-stop com.jstar.g1companion"], check=True)
    subprocess.run([str(ADB), "logcat", "-c"], check=True)
    subprocess.run([
        str(ADB), "shell",
        f"am start -n com.jstar.g1companion/.MainActivity "
        f"--es benchmark_translate_json {INPUT} --es benchmark_translate_model {MODEL}"
    ], check=True, capture_output=True)

    t0 = time.time()
    while time.time() - t0 < 240:
        r = subprocess.run([str(ADB), "shell", f"if [ -f {REMOTE}/e2e_translate_result.json ]; then echo YES; fi"],
                           capture_output=True, text=True)
        if "YES" in r.stdout:
            break
        time.sleep(3)
    else:
        print("timed out waiting for e2e_translate_result.json", file=sys.stderr)
        return 1

    out = LOGS / "e2e_en_dup_result.json"
    subprocess.run([str(ADB), "pull", f"{REMOTE}/e2e_translate_result.json", str(out)], check=True, capture_output=True)
    data = json.loads(out.read_text(encoding="utf-8"))
    if "error" in data:
        print(f"device error: {data['error']}", file=sys.stderr)
        return 1

    phrases = data["scenes"][0]["phrases"]
    print(f"\n{len(phrases)} rows\n")
    dups = 0
    for i, p in enumerate(phrases):
        prev = phrases[i - 1]["finalTranslation"] if i > 0 else ""
        cur = p["finalTranslation"]
        flag = ""
        if prev:
            a, b = norm(prev), norm(cur)
            if a and (b == a or b.startswith(a + " ")):
                flag = "  <-- DUPLICATE/ECHO"
                dups += 1
        print(f"{i + 1:2d}. '{p['originalText']}'")
        print(f"     -> {cur}{flag}")

    print(f"\nconsecutive duplicate/echo rows: {dups}")
    print("RESULT:", "PASS - no duplicate lines" if dups == 0 else "FAIL - duplicates remain")
    logcat = subprocess.run([str(ADB), "logcat", "-d"], capture_output=True, text=True).stdout
    dropped = logcat.count("Dropped echo translation of previous line")
    skipped = logcat.count("Skipped repeated ASR fragment")
    print(f"engine dropped full-echo rows: {dropped}, suppressed repeat fragments: {skipped}")
    return 0 if dups == 0 else 2


if __name__ == "__main__":
    raise SystemExit(main())
