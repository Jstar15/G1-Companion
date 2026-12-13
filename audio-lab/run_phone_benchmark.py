"""
Pixel 7 Real-Device Native Android Benchmark Runner (Phase 3).

Pushes trimmed 4-environment Thai WAV benchmarks to the connected Android phone,
launches the Developer-Mode AudioBenchmarkScreen visibly via ADB Intent so you can
watch live Silero VAD + ONNX policy telemetry & Native Android Thai transcripts,
pulls result_<mode>.json, and computes exact Thai CER + sub/del/ins breakdown.

Usage:
    python audio-lab/run_phone_benchmark.py --set set1 --modes raw rules onnx
    python audio-lab/run_phone_benchmark.py --set set2 --modes raw rules onnx --run-id v1-silero
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"
LOGS_DIR = ROOT / "logs"
LOGS_DIR.mkdir(parents=True, exist_ok=True)

PKG = "com.jstar.g1companion"
DEVICE_DIR = f"/sdcard/Android/data/{PKG}/files/audio_lab"

SETS = {
    "set1": ("trimmed_set1_train.wav", "trimmed_set1_train.json"),
    "set2": ("trimmed_set2_val.wav", "trimmed_set2_val.json"),
    "en_set1": ("trimmed_en_set1_train.wav", "trimmed_en_set1_train.json"),
    "en_set2": ("trimmed_en_set2_val.wav", "trimmed_en_set2_val.json"),
}


import shutil


def find_adb() -> str:
    found = shutil.which("adb")
    if found:
        return found
    default_win = Path.home() / "AppData/Local/Android/Sdk/platform-tools/adb.exe"
    if default_win.exists():
        return str(default_win)
    return "adb"


ADB_BIN = find_adb()


def adb(args: list[str], device: str | None = None, check: bool = True) -> subprocess.CompletedProcess:
    cmd = [ADB_BIN]
    if device:
        cmd += ["-s", device]
    cmd += args
    return subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", check=check)


_THAI_NUM_WORDS = {
    "ศูนย์": 0, "หนึ่ง": 1, "เอ็ด": 1, "สอง": 2, "ยี่": 2, "สาม": 3, "สี่": 4,
    "ห้า": 5, "หก": 6, "เจ็ด": 7, "แปด": 8, "เก้า": 9,
    "สิบ": 10, "ร้อย": 100, "พัน": 1_000, "หมื่น": 10_000, "แสน": 100_000, "ล้าน": 1_000_000,
}
_THAI_NUM_RE = re.compile(
    "(?:" + "|".join(sorted(_THAI_NUM_WORDS, key=len, reverse=True)) + ")+"
)


def _parse_thai_numeral(run: str):
    """Parse a Thai numeral word run to int, or None if it doesn't decompose cleanly."""
    total, current = 0, None
    i = 0
    while i < len(run):
        for word in sorted(_THAI_NUM_WORDS, key=len, reverse=True):
            if run.startswith(word, i):
                v = _THAI_NUM_WORDS[word]
                if v >= 10:                      # multiplier: สิบ/ร้อย/พัน/…
                    total += (1 if current is None else current) * v
                    current = None
                else:                            # digit
                    total += 0 if current is None else current
                    current = v
                i += len(word)
                break
        else:
            return None
    if current is not None:
        total += current
    return total


def thai_numbers_to_digits(s: str) -> str:
    """Convert Thai numeral words (ห้าสิบ, ยี่สิบเอ็ด, …) to Arabic digits.

    Without this, `norm_thai` strips the digits from an ASR hypothesis but keeps the six characters
    of ห้าสิบ in the reference, manufacturing ~6 deletions on every short-phrase run (measured:
    the entire 4.26% CER floor). Normalising both sides to digits makes the two equal.
    """
    trans = str.maketrans("๐๑๒๓๔๕๖๗๘๙", "0123456789")
    s = s.translate(trans)

    def repl(m):
        val = _parse_thai_numeral(m.group(0))
        return str(val) if val is not None else m.group(0)

    return _THAI_NUM_RE.sub(repl, s)


def norm_thai(s: str) -> str:
    """Normalise for CER: Thai letters/vowels/tones plus Arabic digits, decomposed Sara Am fixed.

    Thai numeral words are converted to digits first so 'ห้าสิบ' and '50' score identically; Thai
    digits ๐-๙ are folded to 0-9 rather than dropped.
    """
    s = s.replace("\u0e4d\u0e32", "\u0e33")
    s = thai_numbers_to_digits(s)
    return "".join(
        ch
        for ch in s
        if (("\u0e00" <= ch <= "\u0e7f") and not ("\u0e50" <= ch <= "\u0e59")) or ch.isdigit()
    )


_EN_ONES = {
    "zero": 0, "one": 1, "two": 2, "three": 3, "four": 4,
    "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9,
    "ten": 10, "eleven": 11, "twelve": 12, "thirteen": 13, "fourteen": 14,
    "fifteen": 15, "sixteen": 16, "seventeen": 17, "eighteen": 18, "nineteen": 19,
}
_EN_TENS = {
    "twenty": 20, "thirty": 30, "forty": 40, "fifty": 50,
    "sixty": 60, "seventy": 70, "eighty": 80, "ninety": 90,
}


def en_numbers_to_digits(tokens: list[str]) -> list[str]:
    """Fold standalone English number words (0-9999) to digits so 'fifty' == '50'."""
    out: list[str] = []
    i = 0
    n = len(tokens)
    while i < n:
        tok = tokens[i]
        if tok in _EN_ONES or tok in _EN_TENS:
            total = 0
            cur = 0
            j = i
            while j < n:
                w = tokens[j]
                if w in _EN_ONES:
                    cur += _EN_ONES[w]
                elif w in _EN_TENS:
                    cur += _EN_TENS[w]
                elif w == "hundred" and cur > 0:
                    cur *= 100
                elif w == "thousand" and (cur > 0 or total > 0):
                    total += (cur if cur > 0 else 1) * 1000
                    cur = 0
                else:
                    break
                j += 1
            out.append(str(total + cur))
            i = j
        else:
            out.append(tok)
            i += 1
    return out


def norm_en_words(s: str) -> list[str]:
    """Normalize English text into lowercase alphanumeric/contraction tokens for WER."""
    s = s.lower().replace("\u2019", "'").replace("\u2018", "'")
    s = re.sub(r"[-/]+", " ", s)
    s = re.sub(r"[^a-z0-9'\s]", " ", s)
    raw_tokens = [t.strip("'") for t in s.split() if t.strip("'")]
    return en_numbers_to_digits(raw_tokens)


def norm_en_chars(s: str) -> str:
    """Normalize English text into space-separated lowercase tokens for CER."""
    return " ".join(norm_en_words(s))


def _dp_edit_ops(r, h) -> tuple[int, int, int, int]:
    n, m = len(r), len(h)
    if n == 0:
        return (0, 0, m, 0)
    dp = [[(0, 0, 0, 0)] * (m + 1) for _ in range(n + 1)]
    for i in range(1, n + 1):
        dp[i][0] = (i, 0, i, 0)
    for j in range(1, m + 1):
        dp[0][j] = (j, 0, 0, j)
    for i in range(1, n + 1):
        ri = r[i - 1]
        for j in range(1, m + 1):
            if ri == h[j - 1]:
                dp[i][j] = dp[i - 1][j - 1]
            else:
                sub = dp[i - 1][j - 1]
                dele = dp[i - 1][j]
                ins = dp[i][j - 1]
                dp[i][j] = min(
                    (sub[0] + 1, sub[1] + 1, sub[2], sub[3]),
                    (dele[0] + 1, dele[1], dele[2] + 1, dele[3]),
                    (ins[0] + 1, ins[1], ins[2], ins[3] + 1),
                    key=lambda t: t[0],
                )
    _, subs, dels, ins_c = dp[n][m]
    return subs, dels, ins_c, n


def edit_ops(ref: str, hyp: str) -> tuple[int, int, int, int]:
    return _dp_edit_ops(norm_thai(ref), norm_thai(hyp))


def edit_ops_en(ref: str, hyp: str) -> tuple[int, int, int, int]:
    """Word-level S/D/I/N for English WER."""
    return _dp_edit_ops(norm_en_words(ref), norm_en_words(hyp))


def edit_ops_en_cer(ref: str, hyp: str) -> tuple[int, int, int, int]:
    """Character-level S/D/I/N for English CER."""
    return _dp_edit_ops(norm_en_chars(ref), norm_en_chars(hyp))


def get_remote_mtime(remote_path: str, device: str | None) -> str:
    res = adb(["shell", "stat", "-c", "%Y", remote_path], device=device, check=False)
    return res.stdout.strip() if res.returncode == 0 else ""


def run_mode(wav_name: str, mode: str, lang: str, device: str | None, timeout_sec: int = 300, mic_source: str = "phone") -> dict:
    remote_result = f"{DEVICE_DIR}/result_{mode}.json"
    adb(["shell", "rm", "-f", remote_result], device=device, check=False)

    print(f"\n[PIXEL] Launching {mode.upper()} ({mic_source.upper()}) on {wav_name}...", flush=True)
    # Cold start every time: a warm activity gets the extras through onNewIntent, but the Compose
    # deep link (`ui_route`) is only read once at composition, so a running app ignored the request
    # and the run timed out. ui_shots.py force-stops for the same reason.
    adb(["shell", "am", "force-stop", PKG], device=device, check=False)
    time.sleep(0.5)
    adb([
        "shell", "am", "start",
        "-n", f"{PKG}/.MainActivity",
        "--es", "benchmark_wav", wav_name,
        "--es", "benchmark_mode", mode,
        "--es", "benchmark_lang", lang,
        "--es", "benchmark_source", mic_source,
        "--ez", "benchmark_autostart", "true",
    ], device=device)

    t0 = time.time()
    while time.time() - t0 < timeout_sec:
        time.sleep(5)
        mtime = get_remote_mtime(remote_result, device)
        if mtime:
            local_out = LOGS_DIR / f"phone_{Path(wav_name).stem}_{mode}.json"
            adb(["pull", remote_result, str(local_out)], device=device)
            return json.loads(local_out.read_text(encoding="utf-8"))
        elapsed = int(time.time() - t0)
        print(f"  ... running on Pixel ({elapsed}s)", flush=True)

    raise TimeoutError(f"Timed out waiting for {remote_result} after {timeout_sec}s")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--set", choices=sorted(SETS.keys()), default="set1")
    parser.add_argument("--wav", default=None, help="Optional custom WAV in audio-lab/data/ (e.g. real_pixel7_mic_set1.wav)")
    parser.add_argument(
        "--meta",
        default=None,
        help="Optional custom metadata JSON in audio-lab/data/ (utterances[].text/start/end/environment). "
             "Defaults to the trimmed metadata for --set.",
    )
    parser.add_argument(
        "--modes",
        nargs="+",
        default=["raw", "rules", "onnx"],
        choices=["raw", "agc_only", "rnnoise", "rules", "onnx", "cloud_onnx", "zipformer_onnx"],
    )
    parser.add_argument(
        "--source",
        default="phone",
        choices=["phone", "bluetooth", "glasses"],
        help="Which MicCalibration profile the AGC should use for this run (does not change capture).",
    )
    parser.add_argument("--lang", default=None, help="ASR language code (defaults to 'en' for en_set*, else 'th')")
    parser.add_argument("--run-id", default="v1-silero")
    parser.add_argument("--device", default=None)
    args = parser.parse_args()
    if args.lang is None:
        args.lang = "en" if args.set.startswith("en_") else "th"
    is_en = args.lang.lower().startswith("en")
    score_fn = edit_ops_en if is_en else edit_ops
    metric_label = "EN WER" if is_en else "Thai CER"

    default_wav, meta_name = SETS[args.set]
    wav_name = args.wav or default_wav
    wav_path = DATA_DIR / wav_name
    meta_path = DATA_DIR / (args.meta or meta_name)
    if not wav_path.exists() or not meta_path.exists():
        print(f"[ERR] Missing {wav_path} or {meta_path}", file=sys.stderr)
        sys.exit(1)

    meta = json.loads(meta_path.read_text(encoding="utf-8"))
    utterances = meta.get("utterances", meta.get("cues", meta.get("transcript", [])))
    ref_full = " ".join(c["text"] for c in utterances)

    # Ensure device dir exists & push WAV
    adb(["shell", "mkdir", "-p", DEVICE_DIR], device=args.device)
    print(f"[ADB] Pushing {wav_name} ({wav_path.stat().st_size / 1e6:.2f} MB) -> {DEVICE_DIR}", flush=True)
    adb(["push", str(wav_path), f"{DEVICE_DIR}/{wav_name}"], device=args.device)

    # Wake screen
    adb(["shell", "input", "keyevent", "KEYCODE_WAKEUP"], device=args.device, check=False)

    summary_rows = []
    for mode in args.modes:
        result = run_mode(wav_name, mode, args.lang, args.device, mic_source=args.source)
        hyp = result.get("fullTranscript", "")
        subs, dels, ins_c, ref_len = score_fn(ref_full, hyp)
        err_rate = (subs + dels + ins_c) / max(ref_len, 1)
        cer_pct_val = round(err_rate * 100.0, 2)
        if is_en:
            cs, cd, ci, cn = edit_ops_en_cer(ref_full, hyp)
            en_cer_pct = round(((cs + cd + ci) / max(cn, 1)) * 100.0, 2)
        else:
            en_cer_pct = cer_pct_val

        # Per-environment error rate using utterance [start, end] vs phrase elapsedSec
        env_err = {}
        phrases = result.get("phrases", [])
        envs = sorted({u.get("environment", "unknown") for u in utterances})
        last_env = max(envs, key=lambda e: max(float(u.get("end", 0.0)) for u in utterances if u.get("environment", "unknown") == e)) if envs else None
        for env in envs:
            env_utts = [u for u in utterances if u.get("environment", "unknown") == env]
            env_ref = " ".join(u["text"] for u in env_utts)
            t_min = min(float(u.get("start", 0.0)) for u in env_utts)
            # AudioBenchmarkRunner streams 6.0s of trailing silence before flushing the last partial
            tail_pad = 9.0 if env == last_env else 2.5
            t_max = max(float(u.get("end", 9999.0)) for u in env_utts) + tail_pad
            env_hyp = " ".join(p["text"] for p in phrases if t_min <= float(p.get("elapsedSec", 0.0)) <= t_max)
            es, ed, ei, er = score_fn(env_ref, env_hyp)
            env_err[env] = round(((es + ed + ei) / max(er, 1)) * 100.0, 1)

        row = {
            "ts": datetime.now(timezone.utc).isoformat(),
            "run_id": args.run_id,
            "set": args.set,
            "lang": args.lang,
            "mode": mode,
            "metric": "wer" if is_en else "cer",
            "err_pct": cer_pct_val,
            "cer_pct": en_cer_pct,
            "subs": subs,
            "dels": dels,
            "ins": ins_c,
            "ref_units": ref_len,
            "ref_chars": ref_len if not is_en else len(norm_en_chars(ref_full)),
            "env_cer": env_err,
            "sent_pct": round(float(result.get("sentPct", 100.0)), 1),
            "avg_infer_ms": round(float(result.get("avgInferMs", 0.0)), 3),
            "external_pipe": result.get("useExternalAudioPipe", False),
            "phrases": len(phrases),
        }
        summary_rows.append(row)
        with (LOGS_DIR / "phone_experiments.jsonl").open("a", encoding="utf-8") as f:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")

    print("\n================ PIXEL 7 NATIVE ANDROID BENCHMARK ================")
    print(f"Dataset: {args.set} ({wav_name}) | Lang: {args.lang} | Run ID: {args.run_id}")
    print(f"{'Mode':<8} | {metric_label:>8} | {'Sub':>4} {'Del':>4} {'Ins':>4} | {'Sent%':>6} | {'Infer ms':>8} | {'Pipe':>5} | {'Phrases':>7}")
    print("-" * 78)
    for r in summary_rows:
        print(
            f"{r['mode']:<8} | {r['err_pct']:>7.2f}% | {r['subs']:>4} {r['dels']:>4} {r['ins']:>4} | "
            f"{r['sent_pct']:>5.1f}% | {r['avg_infer_ms']:>8.3f} | {str(r['external_pipe']):>5} | {r['phrases']:>7}"
        )
    if summary_rows and summary_rows[0].get("env_cer"):
        envs = list(summary_rows[0]["env_cer"].keys())
        print(f"\nPer-Environment {metric_label} (%):")
        header = f"{'Mode':<8} | " + " | ".join(f"{e[:14]:>14}" for e in envs)
        print(header)
        print("-" * len(header))
        for r in summary_rows:
            vals = " | ".join(f"{r['env_cer'].get(e, 0.0):>13.1f}%" for e in envs)
            print(f"{r['mode']:<8} | {vals}")


if __name__ == "__main__":
    main()
