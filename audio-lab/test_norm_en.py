"""
Regression tests for the English WER/CER normaliser in `run_phone_benchmark.py`.

Run:  audio-lab/.venv/python.exe audio-lab/test_norm_en.py
"""

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from run_phone_benchmark import edit_ops_en, edit_ops_en_cer, norm_en_words


CASES = [
    ("case and punctuation folded", "Hello, world! How are you?", "hello world how are you", 0, 0, 0),
    ("contraction apostrophe preserved", "I don't know what it's doing.", "i don't know what it's doing", 0, 0, 0),
    ("curly apostrophe folded", "It\u2019s great, isn\u2019t it?", "it's great isn't it", 0, 0, 0),
    ("hyphen split", "well-known coffee shop", "well known coffee shop", 0, 0, 0),
    ("number words to digits", "I ordered fifty two coffees", "i ordered 52 coffees", 0, 0, 0),
    ("hundreds number conversion", "one hundred twenty five people", "125 people", 0, 0, 0),
    ("single substitution", "the cat sat on the mat", "the dog sat on the mat", 1, 0, 0),
    ("genuine deletion", "good morning everyone here", "good morning here", 0, 1, 0),
    ("genuine insertion", "good morning", "good morning everyone", 0, 0, 1),
]


def main() -> int:
    failures = 0
    for desc, ref, hyp, exp_s, exp_d, exp_i in CASES:
        s, d, i, _ = edit_ops_en(ref, hyp)
        ok = (s, d, i) == (exp_s, exp_d, exp_i)
        if not ok:
            failures += 1
        print(
            f"{'PASS' if ok else 'FAIL'}  {desc:<36s} -> S/D/I {s}/{d}/{i}"
            + ("" if ok else f"  expected {exp_s}/{exp_d}/{exp_i} (ref={norm_en_words(ref)}, hyp={norm_en_words(hyp)})")
        )

    cs, cd, ci, cn = edit_ops_en_cer("hello world", "hello word")
    ok_cer = (cs, cd, ci, cn) == (0, 1, 0, 11)
    if not ok_cer:
        failures += 1
    print(f"{'PASS' if ok_cer else 'FAIL'}  {'english char CER check':<36s} -> S/D/I/N {cs}/{cd}/{ci}/{cn}")

    print(f"\n{'ALL PASS' if failures == 0 else f'{failures} FAILURES'}")
    return 0 if failures == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
