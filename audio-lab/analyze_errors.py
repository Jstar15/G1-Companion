"""Analyze exact word/character error patterns across saved BT & Hard Scenes logs."""
from __future__ import annotations

import difflib
import json
from collections import Counter
from pathlib import Path

from run_phone_benchmark import edit_ops, norm_thai

LAB_DIR = Path(__file__).resolve().parent
DATA_DIR = LAB_DIR / "data"
LOGS_DIR = LAB_DIR / "logs"

THAI_TONES = set("\u0e48\u0e49\u0e4a\u0e4b")  # ่ ้ ๊ ๋
THAI_VOWELS = set("\u0e30\u0e31\u0e32\u0e33\u0e34\u0e35\u0e36\u0e37\u0e38\u0e39\u0e40\u0e41\u0e42\u0e43\u0e44\u0e45\u0e47")
THAI_SIGNS = set("\u0e46\u0e4c\u0e4d\u0e4e")  # ๆ ์ ํ ๎


def char_class(ch: str) -> str:
    if ch in THAI_TONES:
        return "tone"
    if ch in THAI_VOWELS:
        return "vowel"
    if ch in THAI_SIGNS:
        return "sign"
    return "consonant"


def load_hyp(log_path: Path) -> str:
    if not log_path.exists():
        return ""
    data = json.loads(log_path.read_text(encoding="utf-8"))
    if "fullTranscript" in data:
        return data["fullTranscript"]
    if "phrases" in data:
        return " ".join(p.get("text", "") for p in data["phrases"])
    return ""


def analyze_suite(title: str, manifest_name: str, mode_suffix: str):
    manifest = json.loads((DATA_DIR / manifest_name).read_text(encoding="utf-8"))
    print(f"\n{'=' * 78}\n{title} ({manifest_name} | {mode_suffix})\n{'=' * 78}")
    sub_classes = Counter()
    del_classes = Counter()
    ins_classes = Counter()
    sub_pairs = Counter()
    tot_ref = tot_s = tot_d = tot_i = 0

    for env, info in manifest["envs"].items():
        stem = Path(info["wav"]).stem
        log_path = LOGS_DIR / f"phone_{stem}_{mode_suffix}.json"
        if not log_path.exists():
            continue
        ref = info["text"]
        hyp = load_hyp(log_path)
        r = norm_thai(ref)
        h = norm_thai(hyp)
        s, d, ins, _ = edit_ops(ref, hyp)
        dist = s + d + ins
        acc = max(0.0, (1.0 - dist / max(1, len(r))) * 100.0)
        tot_ref += len(r)
        tot_s += s
        tot_d += d
        tot_i += ins

        print(f"\n--- {env} | Acc={acc:.1f}% | ref={len(r)} hyp={len(h)} | S={s} D={d} I={ins} ---")
        print(f"  REF: {ref}")
        print(f"  HYP: {hyp}")

        sm = difflib.SequenceMatcher(None, r, h, autojunk=False)
        dropped_chunks = []
        replaced_chunks = []
        inserted_chunks = []
        for tag, i1, i2, j1, j2 in sm.get_opcodes():
            if tag == "delete":
                chunk = r[i1:i2]
                if len(chunk) >= 4:
                    dropped_chunks.append(chunk)
                for ch in chunk:
                    del_classes[char_class(ch)] += 1
            elif tag == "insert":
                chunk = h[j1:j2]
                if len(chunk) >= 4:
                    inserted_chunks.append(chunk)
                for ch in chunk:
                    ins_classes[char_class(ch)] += 1
            elif tag == "replace":
                rc, hc = r[i1:i2], h[j1:j2]
                if len(rc) >= 2 or len(hc) >= 2:
                    replaced_chunks.append(f"{rc}->{hc}")
                for a, b in zip(rc, hc):
                    sub_classes[char_class(a)] += 1
                    sub_pairs[(a, b)] += 1

        if dropped_chunks:
            print(f"  DROPPED ({len(dropped_chunks)}): " + " | ".join(dropped_chunks[:6]))
        if replaced_chunks:
            print(f"  SUBS    ({len(replaced_chunks)}): " + " | ".join(replaced_chunks[:8]))
        if inserted_chunks:
            print(f"  EXTRA   ({len(inserted_chunks)}): " + " | ".join(inserted_chunks[:6]))

    if tot_ref > 0:
        tot_err = tot_s + tot_d + tot_i
        print(f"\nSUMMARY {title}: Overall Acc={(1 - tot_err / tot_ref) * 100:.2f}% | S={tot_s} ({tot_s/max(1,tot_err)*100:.0f}%) D={tot_d} ({tot_d/max(1,tot_err)*100:.0f}%) I={tot_i} ({tot_i/max(1,tot_err)*100:.0f}%)")
        print(f"  Sub char classes: {dict(sub_classes)}")
        print(f"  Del char classes: {dict(del_classes)}")
        print(f"  Top char confusions: {sub_pairs.most_common(10)}")


if __name__ == "__main__":
    analyze_suite("BT Earbuds — Google SODA (v3.7 ONNX)", "bt_env_manifest.json", "onnx")
    analyze_suite("BT Earbuds — Cloud gpt-realtime-2.1-mini (v3.7)", "bt_env_manifest.json", "cloud_onnx")
    analyze_suite("Hard Drama/Cafe — Google SODA (ONNX)", "hard_scenes_manifest.json", "onnx")
