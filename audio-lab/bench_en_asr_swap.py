"""A/B the offline English ASR engines on the held-out English validation set.

Decodes `trimmed_en_set2_val.json` utterances (gold text from build_english_dataset.py)
with every requested ONNX bundle, then reports word error rate and decode speed.

Usage:
    python audio-lab/bench_en_asr_swap.py \
        --zipformer-dir data/models/zipformer_en/sherpa-onnx-zipformer-en-libriheavy-20230830-medium-punct-case \
        --parakeet-dir  data/models/parakeet/sherpa-onnx-nemo-parakeet-unified-en-0.6b-int8-non-streaming

Pure measurement: no device, no Android. Mirrors what SherpaZipformerThaiTranscriber does
(one utterance -> createStream -> acceptWaveform -> decode -> result.text).
"""
from __future__ import annotations

import argparse
import json
import re
import time
import wave
from pathlib import Path

import numpy as np
import sherpa_onnx

ROOT = Path(__file__).resolve().parent
DATA = ROOT / "data"


def read_16k_mono(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as w:
        assert w.getnchannels() == 1, f"{path} is not mono"
        assert w.getsampwidth() == 2, f"{path} is not 16-bit"
        sr = w.getframerate()
        raw = w.readframes(w.getnframes())
    audio = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
    if sr != 16000:
        raise SystemExit(f"{path}: expected 16 kHz, got {sr}")
    return audio


def normalize(text: str) -> str:
    text = text.lower().replace("’", "'")
    text = re.sub(r"[^a-z0-9' ]", " ", text)
    return re.sub(r"\s+", " ", text).strip()


def word_errors(ref: str, hyp: str) -> tuple[int, int]:
    r, h = normalize(ref).split(), normalize(hyp).split()
    # Levenshtein on words
    prev = list(range(len(h) + 1))
    for i, rw in enumerate(r, 1):
        cur = [i]
        for j, hw in enumerate(h, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (rw != hw)))
        prev = cur
    return prev[-1], max(len(r), 1)


def build(dir_path: Path, model_type: str, decoding: str, threads: int):
    d = dir_path
    files = {p.name: p for p in d.glob("*.onnx")}
    enc = next((files[n] for n in files if n.startswith("encoder") and n.endswith(".int8.onnx")), None) \
        or next((files[n] for n in files if n.startswith("encoder")), None)
    dec = next((files[n] for n in files if n.startswith("decoder") and n.endswith(".int8.onnx")), None) \
        or next((files[n] for n in files if n.startswith("decoder")), None)
    joi = next((files[n] for n in files if n.startswith("joiner") and n.endswith(".int8.onnx")), None) \
        or next((files[n] for n in files if n.startswith("joiner")), None)
    return sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=str(enc),
        decoder=str(dec),
        joiner=str(joi),
        tokens=str(d / "tokens.txt"),
        num_threads=threads,
        decoding_method=decoding,
        max_active_paths=4,
        blank_penalty=0.5,
        model_type=model_type,
    )


def run(name: str, engine, audio: np.ndarray, utts: list[dict]) -> dict:
    errs = words = 0
    decode_s = audio_s = 0.0
    rows = []
    for i, u in enumerate(utts):
        s = int(u["start"] * 16000)
        e = int(u["end"] * 16000)
        clip = audio[s:e]
        # Warm the graph once so the first (lazy) allocation is not charged to utterance 0.
        if i == 0:
            st = engine.create_stream()
            st.accept_waveform(16000, clip[: 16000 * 2])
            engine.decode_stream(st)
        t0 = time.perf_counter()
        st = engine.create_stream()
        st.accept_waveform(16000, clip)
        engine.decode_stream(st)
        dt = time.perf_counter() - t0
        hyp = st.result.text.strip()
        err, n = word_errors(u["text"], hyp)
        errs += err
        words += n
        decode_s += dt
        audio_s += len(clip) / 16000
        rows.append({
            "id": u["id"],
            "env": u["environment"],
            "wer_pct": round(100.0 * err / n, 2),
            "decode_s": round(dt, 2),
            "rtf": round(dt / (len(clip) / 16000), 3),
            "hyp": hyp,
        })
        print(f"  [{name}] {u['id']} ({u['environment']}): WER {rows[-1]['wer_pct']:5.2f}%  "
              f"{dt:5.2f}s  RTF {rows[-1]['rtf']:.3f}")
    summary = {
        "model": name,
        "wer_pct": round(100.0 * errs / max(words, 1), 2),
        "decode_s": round(decode_s, 2),
        "audio_s": round(audio_s, 2),
        "rtf": round(decode_s / max(audio_s, 1e-9), 3),
        "utterances": rows,
    }
    print(f"== {name}: WER {summary['wer_pct']}%  RTF {summary['rtf']}  "
          f"({decode_s:.2f}s decode / {audio_s:.1f}s audio)")
    return summary


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--zipformer-dir", type=Path)
    ap.add_argument("--parakeet-dir", type=Path)
    ap.add_argument("--threads", type=int, default=4)
    ap.add_argument("--manifest", type=Path, default=DATA / "trimmed_en_set2_val.json")
    ap.add_argument("--wav", type=Path, default=DATA / "baseline_english_mix_2_16k.wav")
    ap.add_argument("--out", type=Path, default=ROOT / "logs" / "en_asr_swap.json")
    args = ap.parse_args()

    manifest = json.loads(args.manifest.read_text(encoding="utf-8"))
    utts = manifest["utterances"]
    audio = read_16k_mono(args.wav)

    results = []
    if args.zipformer_dir:
        engine = build(args.zipformer_dir, "transducer", "modified_beam_search", args.threads)
        results.append(run("zipformer-en-libriheavy-medium (current)", engine, audio, utts))
        del engine
    if args.parakeet_dir:
        engine = build(args.parakeet_dir, "nemo_transducer", "greedy_search", args.threads)
        results.append(run("parakeet-unified-en-0.6b-int8 (new)", engine, audio, utts))

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps({"manifest": str(args.manifest), "results": results}, indent=2),
                        encoding="utf-8")
    print(f"\nwrote {args.out}")


if __name__ == "__main__":
    main()
