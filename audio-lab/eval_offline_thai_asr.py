"""Stage 3 PC-only benchmark: Offline Thai ONNX ASR vs Google SODA & Cloud 2.1.

Zero Android/Kotlin changes — evaluates candidate offline Thai models on our exact
Pixel 7 BT Earbuds, Hard Drama/Cafe, and Set 3 manifests using pure-Thai Unicode
scoring (U+0E00..U+0E7F) from run_phone_benchmark.py.
"""
from __future__ import annotations

import argparse
import json
import tarfile
import time
import urllib.request
import wave
from pathlib import Path

import numpy as np

from run_phone_benchmark import edit_ops, norm_thai

LAB_DIR = Path(__file__).resolve().parent
DATA_DIR = LAB_DIR / "data"
TMP_MODELS_DIR = LAB_DIR / "tmp_asr_models"

ZIPFORMER_URL = (
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
    "sherpa-onnx-zipformer-thai-2024-06-20.tar.bz2"
)
ZIPFORMER_DIR = TMP_MODELS_DIR / "sherpa-onnx-zipformer-thai-2024-06-20"
SILERO_VAD_PATH = LAB_DIR.parent / "app" / "src" / "main" / "assets" / "silero_vad.onnx"


def ensure_zipformer() -> Path:
    TMP_MODELS_DIR.mkdir(parents=True, exist_ok=True)
    if ZIPFORMER_DIR.exists() and any(ZIPFORMER_DIR.glob("*.onnx")):
        return ZIPFORMER_DIR
    archive = TMP_MODELS_DIR / "sherpa-onnx-zipformer-thai-2024-06-20.tar.bz2"
    if not archive.exists():
        print(f"Downloading {ZIPFORMER_URL} ...", flush=True)
        urllib.request.urlretrieve(ZIPFORMER_URL, archive)
    print(f"Extracting {archive.name} ...", flush=True)
    with tarfile.open(archive, "r:bz2") as tf:
        tf.extractall(TMP_MODELS_DIR)
    archive.unlink(missing_ok=True)
    return ZIPFORMER_DIR


def load_audio_16k(wav_path: Path) -> tuple[np.ndarray, int]:
    with wave.open(str(wav_path), "rb") as wf:
        sr = wf.getframerate()
        nch = wf.getnchannels()
        sw = wf.getsampwidth()
        raw = wf.readframes(wf.getnframes())
    if sw == 2:
        audio = np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0
    elif sw == 4:
        audio = np.frombuffer(raw, dtype=np.int32).astype(np.float32) / 2147483648.0
    else:
        raise ValueError(f"Unsupported sample width: {sw}")
    if nch > 1:
        audio = audio.reshape(-1, nch).mean(axis=1)
    if sr != 16000:
        n_out = int(round(len(audio) * 16000 / sr))
        x_old = np.linspace(0.0, 1.0, len(audio), endpoint=False)
        x_new = np.linspace(0.0, 1.0, n_out, endpoint=False)
        audio = np.interp(x_new, x_old, audio).astype(np.float32)
        sr = 16000
    return audio, sr


def build_zipformer(int8: bool = True):
    import sherpa_onnx

    model_dir = ensure_zipformer()
    if int8:
        encoder = next(model_dir.glob("encoder-*.int8.onnx"))
        decoder = next(model_dir.glob("decoder-*.int8.onnx"))
        joiner = next(model_dir.glob("joiner-*.int8.onnx"))
    else:
        encoder = next(p for p in model_dir.glob("encoder-*.onnx") if ".int8." not in p.name)
        decoder = next(p for p in model_dir.glob("decoder-*.onnx") if ".int8." not in p.name)
        joiner = next(p for p in model_dir.glob("joiner-*.onnx") if ".int8." not in p.name)
    tokens = model_dir / "tokens.txt"
    size_mb = sum(p.stat().st_size for p in [encoder, decoder, joiner, tokens]) / (1024 * 1024)
    recognizer = sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=str(encoder),
        decoder=str(decoder),
        joiner=str(joiner),
        tokens=str(tokens),
        num_threads=4,
        decoding_method="greedy_search",
        provider="cpu",
    )

    def transcribe(audio: np.ndarray, sr: int) -> str:
        stream = recognizer.create_stream()
        stream.accept_waveform(sr, audio)
        recognizer.decode_stream(stream)
        return stream.result.text.strip()

    return transcribe, size_mb


def build_zipformer_vad(int8: bool = True, threshold: float = 0.35):
    import sherpa_onnx

    base_transcribe, size_mb = build_zipformer(int8=int8)
    vad_config = sherpa_onnx.VadModelConfig()
    vad_config.silero_vad.model = str(SILERO_VAD_PATH)
    vad_config.silero_vad.threshold = threshold
    vad_config.silero_vad.min_silence_duration = 0.45
    vad_config.silero_vad.min_speech_duration = 0.25
    vad_config.silero_vad.max_speech_duration = 10.0
    vad_config.sample_rate = 16000
    window_size = vad_config.silero_vad.window_size

    def transcribe(audio: np.ndarray, sr: int) -> str:
        vad = sherpa_onnx.VoiceActivityDetector(vad_config, buffer_size_in_seconds=60)
        parts: list[str] = []
        offset = 0
        n = len(audio)
        while offset + window_size <= n:
            vad.accept_waveform(audio[offset : offset + window_size])
            offset += window_size
            while not vad.empty():
                seg = np.asarray(vad.front.samples, dtype=np.float32)
                vad.pop()
                if len(seg) >= int(0.20 * sr):
                    txt = base_transcribe(seg, sr)
                    if txt:
                        parts.append(txt)
        vad.flush()
        while not vad.empty():
            seg = np.asarray(vad.front.samples, dtype=np.float32)
            vad.pop()
            if len(seg) >= int(0.20 * sr):
                txt = base_transcribe(seg, sr)
                if txt:
                    parts.append(txt)
        return " ".join(parts).strip()

    return transcribe, size_mb


def build_faster_whisper(model_name: str):
    from faster_whisper import WhisperModel

    model = WhisperModel(model_name, device="cpu", compute_type="int8", cpu_threads=4)

    def transcribe(audio: np.ndarray, sr: int) -> str:
        segments, _ = model.transcribe(
            audio,
            language="th",
            beam_size=1,
            vad_filter=True,
            condition_on_previous_text=False,
        )
        return " ".join(seg.text.strip() for seg in segments).strip()

    return transcribe, None


def eval_manifest(name: str, manifest_path: Path, transcribe_fn) -> dict:
    data = json.loads(manifest_path.read_text(encoding="utf-8"))
    envs = data["envs"]
    total_ref = 0
    total_err = 0
    total_audio_sec = 0.0
    total_infer_sec = 0.0
    rows = []

    for env_name, info in envs.items():
        wav_path = DATA_DIR / info["wav"]
        ref = info["text"]
        audio, sr = load_audio_16k(wav_path)
        dur_sec = len(audio) / sr

        t0 = time.perf_counter()
        hyp = transcribe_fn(audio, sr)
        dt = time.perf_counter() - t0

        subs, dels, ins, ref_len = edit_ops(ref, hyp)
        dist = subs + dels + ins
        acc = max(0.0, (1.0 - dist / max(1, ref_len)) * 100.0)
        total_ref += ref_len
        total_err += dist
        total_audio_sec += dur_sec
        total_infer_sec += dt
        rows.append(
            {
                "env": env_name,
                "acc": acc,
                "ref_len": ref_len,
                "S": subs,
                "D": dels,
                "I": ins,
                "rtf": dt / max(0.01, dur_sec),
                "hyp": hyp[:90],
            }
        )

    overall_acc = max(0.0, (1.0 - total_err / max(1, total_ref)) * 100.0)
    overall_rtf = total_infer_sec / max(0.01, total_audio_sec)
    print(f"\n=== {name} | Overall Acc: {overall_acc:.2f}% | RTF: {overall_rtf:.3f}x ===")
    for r in rows:
        print(
            f"  {r['env']:22s} | Acc {r['acc']:5.1f}% | S={r['S']:3d} D={r['D']:3d} I={r['I']:3d} "
            f"| RTF {r['rtf']:.3f}x | {r['hyp']}"
        )
    return {"manifest": name, "overall_acc": overall_acc, "overall_rtf": overall_rtf, "rows": rows}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--models",
        default="zipformer-int8,whisper-small",
        help="Comma-separated: zipformer-int8, zipformer-fp32, whisper-small, whisper-base, whisper-tiny",
    )
    parser.add_argument(
        "--manifests",
        default="bt_env_manifest.json,hard_scenes_manifest.json,set3_env_manifest.json",
    )
    args = parser.parse_args()

    manifests = [m.strip() for m in args.manifests.split(",") if m.strip()]
    models = [m.strip() for m in args.models.split(",") if m.strip()]

    for m in models:
        print(f"\n{'=' * 72}\nMODEL: {m}\n{'=' * 72}", flush=True)
        if m == "zipformer-int8":
            fn, size_mb = build_zipformer(int8=True)
            print(f"Model footprint: {size_mb:.1f} MB (INT8 ONNX)", flush=True)
        elif m == "zipformer-int8-vad":
            fn, size_mb = build_zipformer_vad(int8=True)
            print(f"Model footprint: {size_mb:.1f} MB (INT8 ONNX + Silero VAD)", flush=True)
        elif m == "zipformer-fp32":
            fn, size_mb = build_zipformer(int8=False)
            print(f"Model footprint: {size_mb:.1f} MB (FP32 ONNX)", flush=True)
        elif m.startswith("whisper-"):
            wname = m.replace("whisper-", "", 1)
            fn, _ = build_faster_whisper(wname)
        else:
            fn, _ = build_faster_whisper(m)

        for mf in manifests:
            eval_manifest(mf, DATA_DIR / mf, fn)


if __name__ == "__main__":
    main()
