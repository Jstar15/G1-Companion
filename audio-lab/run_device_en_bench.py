"""Run the on-device benchmark with a longer timeout than the CLI default.

Wraps run_phone_benchmark.run_mode so the 140 s English clip + Parakeet model load fits inside
one call, then scores the transcript with the harness's own EN WER function.
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import run_phone_benchmark as h  # noqa: E402

META = h.DATA_DIR / "trimmed_en_set2_val.json"
WAV = "trimmed_en_set2_val.wav"

meta = json.loads(META.read_text(encoding="utf-8"))
ref = " ".join(u["text"] for u in meta["utterances"])

result = h.run_mode(WAV, "zipformer_onnx", "en", None, timeout_sec=900, mic_source="phone")
hyp = result.get("fullTranscript", "")
subs, dels, ins, n = h.edit_ops_en(ref, hyp)
wer = round(((subs + dels + ins) / max(n, 1)) * 100.0, 2)
print(f"\n=== ON-DEVICE (Pixel 7) parakeet-unified-en-0.6b-int8 ===")
print(f"EN WER: {wer}%  (S={subs} D={dels} I={ins} ref={n})")
print(f"phrases: {len(result.get('phrases', []))}")
for p in result.get("phrases", [])[:4]:
    print(f"  [{p.get('elapsedSec'):.1f}s] {p.get('text')}")
out = h.LOGS_DIR / "phone_en_set2_parakeet.json"
out.write_text(json.dumps({"wer_pct": wer, "subs": subs, "dels": dels, "ins": ins,
                           "ref_units": n, "result": result}, indent=2), encoding="utf-8")
print(f"wrote {out}")
