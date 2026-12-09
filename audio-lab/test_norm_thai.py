"""
Regression tests for the Thai CER normaliser.

Run:  python audio-lab/test_norm_thai.py      (from audio-lab/ with the venv python)

These are the cases that have actually bitten us. The headline one: the reference says ห้าสิบ and the
ASR writes 50. Before the fix, `norm_thai` stripped the digits and kept the six Thai characters, so
every short-phrase run carried a 6-character deletion floor and 4.26% CER that no model could beat.
"""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from run_phone_benchmark import edit_ops, norm_thai, thai_numbers_to_digits

CASES = [
    # (description, reference, hypothesis, expected substitution, deletion, insertion)
    ("digit hero: Thai word vs Arabic digits", "เขาพูดว่าห้าสิบ", "เขาพูดว่า50", 0, 0, 0),
    ("compound: ยี่สิบเอ็ด vs 21", "ยี่สิบเอ็ด", "21", 0, 0, 0),
    ("hundreds: หนึ่งร้อย vs 100", "หนึ่งร้อย", "100", 0, 0, 0),
    ("thousands + tens: หนึ่งพันสองร้อย", "หนึ่งพันสองร้อย", "1200", 0, 0, 0),
    ("ทศนิยม-ish: สามสิบห้า vs 35", "สามสิบห้า", "35", 0, 0, 0),
    ("both Thai digits ๕๐ vs 50", "๕๐", "50", 0, 0, 0),
    ("plain text unchanged", "สวัสดีครับ", "สวัสดีครับ", 0, 0, 0),
    ("genuine deletion still counted", "สวัสดีครับ", "สวัสดี", 0, 4, 0),
    ("genuine insertion still counted", "สวัสดี", "สวัสดีครับ", 0, 0, 4),
    ("sara am decomposed forms match", "นำ", "น\u0e4d\u0e32", 0, 0, 0),
]


def main() -> int:
    failures = 0
    for desc, ref, hyp, exp_s, exp_d, exp_i in CASES:
        s, d, i, _ = edit_ops(ref, hyp)
        ok = (s, d, i) == (exp_s, exp_d, exp_i)
        if not ok:
            failures += 1
        print(f"{'PASS' if ok else 'FAIL'}  {desc:<44s} ref={ref!r} hyp={hyp!r} -> S/D/I {s}/{d}/{i}"
              + ("" if ok else f"  expected {exp_s}/{exp_d}/{exp_i}"))

    # explicit conversion checks
    conversions = {
        "ห้าสิบ": "50", "ยี่สิบเอ็ด": "21", "หนึ่งร้อย": "100",
        "หนึ่งพันสองร้อย": "1200", "สิบ": "10", "ศูนย์": "0", "เก้า": "9",
    }
    for word, want in conversions.items():
        got = thai_numbers_to_digits(word)
        ok = got == want
        failures += 0 if ok else 1
        print(f"{'PASS' if ok else 'FAIL'}  numeral {word:<16s} -> {got!r} (want {want!r})")

    print(f"\n{'ALL PASS' if failures == 0 else f'{failures} FAILURES'}")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
