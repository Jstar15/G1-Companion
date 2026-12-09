"""
Acoustic ceiling test: is 17.28% CER the model or the audio?

Both engines get identical input â€” the raw 16 kHz Set-4 WAVs, segmented by the same Silero rules â€”
and the same Thai normaliser. The only variable is the acoustic model, so the gap answers "how much
headroom is left in the model choice" rather than "which pipeline is better".

Note: this is NOT the device benchmark. The device numbers in DEVICE_ENGINE_BENCH.md run through the
phone's DSP; here both engines see untouched source audio.
"""

from __future__ import annotations

import json
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))

DATA = ROOT / "data"
OUT = ROOT / "logs" / "ceiling_test.json"

CLIPS = [
    ("set4_short_phrases", "clean"), ("set4_quiet_convo", "clean"), ("set4_busy_street", "clean"),
    ("set4_cafe_music", "clean"), ("set4_reverb_drama", "clean"),
    ("stress_noisy_short_phrases", "hard"), ("stress_heavy_street", "hard"),
    ("stress_loud_cafe_chatter", "hard"), ("stress_distant_reverb", "hard"),
    ("stress_loud_music_bar", "hard"),
]


def main() -> None:
    from faster_whisper import WhisperModel
    from eval_offline_thai_asr import load_audio_16k
    from run_phone_benchmark import edit_ops, norm_thai
    from suite_engine import SuiteEngine

    eng = SuiteEngine(quantize_df=False, segment=True, device_filters=False)
    whisper = WhisperModel("medium", device="cpu", compute_type="int8")

    rows = []
    print(f"{'clip':<30s} {'whisper':>8s} {'zipformer':>9s} {'winner':>9s}")
    for stem, group in CLIPS:
        meta = json.loads((DATA / f"{stem}.json").read_text(encoding="utf-8"))
        ref = " ".join(u["text"] for u in meta["utterances"])
        raw, _ = load_audio_16k(DATA / f"{stem}.wav")

        t0 = time.time()
        segs, _ = whisper.transcribe(raw, language="th", beam_size=5, vad_filter=False)
        hyp_w = "".join(s.text for s in segs).strip()
        tw = time.time() - t0
        Sw, Dw, Iw, rlw = edit_ops(ref, hyp_w)
        cer_w = (Sw + Dw + Iw) / max(1, rlw) * 100

        t0 = time.time()
        segs_z = eng._segment(raw)
        hyp_z = "".join(eng._decode(s[2])[0] for s in segs_z)
        tz = time.time() - t0
        Sz, Dz, Iz, rlz = edit_ops(ref, hyp_z)
        cer_z = (Sz + Dz + Iz) / max(1, rlz) * 100

        rows.append({"clip": stem, "group": group, "whisper_cer": round(cer_w, 2),
                     "zipformer_cer": round(cer_z, 2), "whisper_s": round(tw, 1),
                     "zipformer_s": round(tz, 1), "ref_chars": rlz,
                     "whisper_sdi": [Sw, Dw, Iw], "zipformer_sdi": [Sz, Dz, Iz]})
        print(f"{stem:<30s} {cer_w:7.2f}% {cer_z:8.2f}% {'whisper' if cer_w < cer_z else 'zipformer':>9s}")

    def mean(key, group=None):
        v = [r[key] for r in rows if group is None or r["group"] == group]
        return sum(v) / len(v)

    print(f"\n{'':<30s} {'whisper':>8s} {'zipformer':>9s}")
    print(f"{'ALL 10':<30s} {mean('whisper_cer'):7.2f}% {mean('zipformer_cer'):8.2f}%")
    print(f"{'clean 5':<30s} {mean('whisper_cer','clean'):7.2f}% {mean('zipformer_cer','clean'):8.2f}%")
    print(f"{'hard 5':<30s} {mean('whisper_cer','hard'):7.2f}% {mean('zipformer_cer','hard'):8.2f}%")
    print(f"\nmean decode time: whisper {mean('whisper_s'):.1f}s  zipformer {mean('zipformer_s'):.1f}s")

    OUT.write_text(json.dumps(rows, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"[OUT] {OUT}")


if __name__ == "__main__":
    main()


