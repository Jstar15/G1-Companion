import json
from pathlib import Path
import numpy as np
from train_v2_soda_policy import CausalFeatureExtractorV2, read_wav_16k
from dsp_core import SileroVadOnnx, compute_rms_db

ROOT = Path(__file__).resolve().parent
DATA = ROOT / "data"
vad = SileroVadOnnx(ROOT.parent / "app/src/main/assets/silero_vad.onnx")

names = ["rawN", "nfN", "snr", "low", "spch", "high", "flat", "zcr", "crest", "emaSil"]
idxs = [0, 1, 2, 3, 4, 5, 6, 7, 17, 19]
print(f"{'Env':<16s} | " + " | ".join(f"{n:>6s}" for n in names))
print("-" * 96)

for mname in ("set3_env_manifest.json", "real_env_manifest.json"):
    m = json.loads((DATA / mname).read_text(encoding="utf-8"))
    for env, info in m["envs"].items():
        w = read_wav_16k(DATA / info["wav"])
        ext = CausalFeatureExtractorV2("phone")
        feats = []
        for i in range(len(w) // 1600):
            rf = w[i * 1600 : (i + 1) * 1600]
            rdb = compute_rms_db(rf)
            pg = float(np.clip(10.0 ** ((-22.0 - rdb) / 20.0), 1.0, 18.0)) if -68 < rdb < -24 else 1.0
            sp = float(vad.probs_100ms(np.clip(rf * pg, -1, 1))[0])
            feats.append(ext.extract_frame(rf, rdb - 2.0, 0.0, sp))
        F = np.mean(feats, axis=0)
        print(f"{env:<16s} | " + " | ".join(f"{F[k]:6.2f}" for k in idxs))
