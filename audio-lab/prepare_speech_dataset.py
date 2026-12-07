import json
import wave
from pathlib import Path
import numpy as np
from faster_whisper import WhisperModel

BASE_DIR = Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\data")
SR = 16_000
PAD_BEFORE_SEC = 0.45
PAD_AFTER_SEC = 0.45
MERGE_GAP_SEC = 1.8


def read_wav_16k(path: Path) -> np.ndarray:
    with wave.open(str(path), "rb") as wf:
        assert wf.getnchannels() == 1 and wf.getframerate() == SR and wf.getsampwidth() == 2
        raw = wf.readframes(wf.getnframes())
    return np.frombuffer(raw, dtype=np.int16).astype(np.float32) / 32768.0


def write_wav_16k(path: Path, samples: np.ndarray):
    clipped = np.clip(samples * 32767.0, -32768, 32767).astype(np.int16)
    with wave.open(str(path), "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(SR)
        wf.writeframes(clipped.tobytes())


def fmt_srt_ts(sec: float) -> str:
    h = int(sec // 3600)
    m = int((sec % 3600) // 60)
    s = int(sec % 60)
    ms = int(round((sec - int(sec)) * 1000))
    if ms >= 1000:
        s += 1
        ms -= 1000
    return f"{h:02d}:{m:02d}:{s:02d},{ms:03d}"


def find_env(ts: float, segments: list) -> str:
    for seg in segments:
        if seg["start_sec"] <= ts <= seg["end_sec"]:
            return seg["environment"]
    return "gap"


def process_set(model: WhisperModel, base_name: str, out_prefix: str):
    manifest_path = BASE_DIR / f"{base_name}.json"
    wav_path = BASE_DIR / f"{base_name}_16k.wav"
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    audio = read_wav_16k(wav_path)
    total_sec = len(audio) / SR

    print(f"\n=== Transcribing & VAD-trimming {base_name} ({total_sec:.1f}s) ===", flush=True)
    segments_iter, _ = model.transcribe(
        str(wav_path),
        language="th",
        beam_size=5,
        vad_filter=True,
        vad_parameters=dict(min_silence_duration_ms=700, speech_pad_ms=250),
    )

    full_cues = []
    for seg in segments_iter:
        txt = seg.text.strip()
        if not txt:
            continue
        start = round(float(seg.start), 3)
        end = round(float(seg.end), 3)
        env = find_env((start + end) / 2.0, manifest["segments"])
        if env == "gap":
            continue
        full_cues.append({
            "start": start,
            "end": end,
            "text": txt,
            "environment": env,
        })

    # Update full baseline JSON & SRT with clean Whisper Thai ground truth across all 4 segments
    for s in manifest["segments"]:
        s["cue_count"] = sum(1 for c in full_cues if c["environment"] == s["environment"])
    manifest["transcript_source"] = "faster-whisper-small-th"
    manifest["transcript"] = full_cues
    manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2), encoding="utf-8")

    srt_path = BASE_DIR / f"{base_name}.srt"
    srt_lines = [
        f"{i}\n{fmt_srt_ts(c['start'])} --> {fmt_srt_ts(c['end'])}\n[{c['environment']}] {c['text']}\n"
        for i, c in enumerate(full_cues, 1)
    ]
    srt_path.write_text("\n".join(srt_lines), encoding="utf-8")

    # Group consecutive cues within the same environment when gap <= MERGE_GAP_SEC,
    # dropping long non-speech stretches to speed up training!
    utterances = []
    for cue in full_cues:
        if utterances and utterances[-1]["environment"] == cue["environment"] and (cue["start"] - utterances[-1]["orig_end"]) <= MERGE_GAP_SEC:
            u = utterances[-1]
            u["orig_end"] = cue["end"]
            u["text"] = (u["text"] + " " + cue["text"]).strip()
        else:
            utterances.append({
                "environment": cue["environment"],
                "orig_start": cue["start"],
                "orig_end": cue["end"],
                "text": cue["text"],
            })

    # Slice & stitch trimmed WAV (with 0.45s context pad around each speech utterance)
    trimmed_chunks = []
    trimmed_utterances = []
    cursor = 0.0
    for idx, u in enumerate(utterances):
        s_sec = max(0.0, u["orig_start"] - PAD_BEFORE_SEC)
        e_sec = min(total_sec, u["orig_end"] + PAD_AFTER_SEC)
        s_idx = int(round(s_sec * SR))
        e_idx = int(round(e_sec * SR))
        chunk = audio[s_idx:e_idx]
        if len(chunk) < int(0.6 * SR):
            continue
        dur = len(chunk) / SR
        trimmed_chunks.append(chunk)
        trimmed_utterances.append({
            "id": f"{out_prefix}_{idx:02d}",
            "environment": u["environment"],
            "start": round(cursor, 3),
            "end": round(cursor + dur, 3),
            "duration": round(dur, 3),
            "text": u["text"],
        })
        cursor += dur

    trimmed_audio = np.concatenate(trimmed_chunks) if trimmed_chunks else np.zeros(SR, dtype=np.float32)
    out_wav = BASE_DIR / f"{out_prefix}.wav"
    out_json = BASE_DIR / f"{out_prefix}.json"
    write_wav_16k(out_wav, trimmed_audio)
    out_json.write_text(
        json.dumps({
            "source_baseline": base_name,
            "original_duration_sec": round(total_sec, 2),
            "trimmed_duration_sec": round(len(trimmed_audio) / SR, 2),
            "saved_percent": round(100.0 * (1.0 - (len(trimmed_audio) / SR) / max(total_sec, 0.1)), 1),
            "utterances": trimmed_utterances,
        }, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )

    print(
        f"[OK] {out_prefix}: {total_sec:.1f}s -> {len(trimmed_audio)/SR:.1f}s "
        f"({len(trimmed_utterances)} active speech utterances, dropped {total_sec - len(trimmed_audio)/SR:.1f}s dead air)"
    )
    for s in manifest["segments"]:
        print(f"  - {s['label']}: {s['cue_count']} Thai cues")


def main():
    print("Loading faster-whisper 'small' model (CPU int8)...", flush=True)
    model = WhisperModel("small", device="cpu", compute_type="int8")
    process_set(model, "baseline_thai_mix", "trimmed_set1_train")
    process_set(model, "baseline_thai_mix_2", "trimmed_set2_val")


if __name__ == "__main__":
    main()
