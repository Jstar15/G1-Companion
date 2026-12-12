"""Translate Pixel 7 Zipformer Thai drama phrases via exact TranslationPromptBuilder + gpt-4o-mini."""
from __future__ import annotations

import json
import urllib.request
from pathlib import Path

LAB_DIR = Path(__file__).resolve().parent
REPO_DIR = LAB_DIR.parent
DATA_DIR = LAB_DIR / "data"
LOGS_DIR = LAB_DIR / "logs"

SYSTEM_PROMPT = (
    "Live interpreter (Thai -> English). Fast, noisy ASR chunks may be mid-sentence "
    "(homophones, tonal/phonetic errors, dropped subjects); multiple speakers may talk.\n"
    "Tags: [cont]=same speaker; [pause]=pause; [new speaker]=different speaker started.\n"
    "Rules:\n"
    "1. Translate naturally into conversational English. On [cont], bridge obvious missing grammar words "
    "BEFORE/BETWEEN words to flow from the prior line (avoid leading/trailing \"...\").\n"
    "2. NEVER finish or predict unspoken words at the end of a fragment—keep short connectors short.\n"
    "3. Fix high-probability phonetic/contextual ASR errors using history. Never invent facts/names. "
    "On [pause], don't force prior speaker's subject.\n"
    "4. Set \"correction\" only if LAST translation was clearly wrong (append \" (corrected)\"); else \"\".\n"
    "JSON: {\"translation\":\"...\",\"confidence\":\"high|medium|low\",\"correction\":\"\"}"
)


def load_api_key() -> str:
    props = REPO_DIR / "local.properties"
    if props.exists():
        for line in props.read_text(encoding="utf-8", errors="ignore").splitlines():
            if line.strip().startswith("OPENAI_API_KEY="):
                return line.split("=", 1)[1].strip()
    raise RuntimeError("OPENAI_API_KEY not found in local.properties")


def call_gpt_translate(api_key: str, raw_th: str, timing_tag: str, history: list[tuple[str, str, str]]) -> tuple[dict, dict]:
    ctx = "Start of conversation." if not history else "\n".join(f"{t} {r} => {tr}" for t, r, tr in history)
    user_msg = f"History:\n{ctx}\n\nCurrent ASR {timing_tag}: {raw_th}"
    payload = {
        "model": "gpt-4o-mini",
        "temperature": 0.2,
        "max_tokens": 200,
        "response_format": {"type": "json_object"},
        "messages": [
            {"role": "system", "content": SYSTEM_PROMPT},
            {"role": "user", "content": user_msg},
        ],
    }
    req = urllib.request.Request(
        "https://api.openai.com/v1/chat/completions",
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Authorization": f"Bearer {api_key}",
            "Content-Type": "application/json",
        },
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    content = data["choices"][0]["message"]["content"]
    usage = data.get("usage", {})
    return json.loads(content), usage


def main():
    api_key = load_api_key()
    manifest = json.loads((DATA_DIR / "e2e_drama_manifest.json").read_text(encoding="utf-8"))
    out_scenes = {}
    tot_prompt_tok = 0
    tot_comp_tok = 0

    for scene_name, info in manifest["envs"].items():
        stem = Path(info["wav"]).stem
        asr_log = LOGS_DIR / f"phone_{stem}_zipformer_onnx.json"
        if not asr_log.exists():
            print(f"[SKIP] Missing {asr_log}")
            continue
        asr = json.loads(asr_log.read_text(encoding="utf-8"))
        phrases = asr.get("phrases", [])
        history: list[tuple[str, str, str]] = []
        last_sec = -1.0
        translated_rows = []

        print(f"\n=== Translating {scene_name} ({len(phrases)} Pixel 7 Zipformer phrases) ===", flush=True)
        for p in phrases:
            raw_th = p["text"].strip()
            sec = float(p.get("elapsedSec", 0.0))
            if not raw_th:
                continue
            if last_sec < 0:
                tag = "[start]"
            else:
                gap = max(0.0, sec - last_sec)
                tag = "[cont]" if gap < 3.5 else f"[pause {gap:.1f}s]"
            last_sec = sec

            parsed, usage = call_gpt_translate(api_key, raw_th, tag, history[-8:])
            tot_prompt_tok += usage.get("prompt_tokens", 0)
            tot_comp_tok += usage.get("completion_tokens", 0)
            tr = parsed.get("translation", "").strip()
            conf = parsed.get("confidence", "medium")
            corr = parsed.get("correction", "").strip()
            if corr and history:
                clean_corr = corr.replace(" (corrected)", "").strip()
                t0, r0, _ = history[-1]
                history[-1] = (t0, r0, clean_corr)
            history.append((tag, raw_th, tr))
            if len(history) > 8:
                history.pop(0)
            translated_rows.append({
                "elapsedSec": round(sec, 2),
                "timingTag": tag,
                "asr_th": raw_th,
                "gpt_en": tr,
                "confidence": conf,
                "correction": corr,
            })

        out_scenes[scene_name] = {
            "source_window": f"{info['source_start_sec']}s..{info['source_end_sec']}s",
            "en_cues": info["en_cues"],
            "th_ref": info["text"],
            "asr_full_th": asr.get("fullTranscript", ""),
            "translated_phrases": translated_rows,
        }
        print(f"  Done {scene_name}: {len(translated_rows)} translated phrases", flush=True)

    est_cost = (tot_prompt_tok * 0.15 + tot_comp_tok * 0.60) / 1_000_000.0
    result = {
        "video_id": manifest["video_id"],
        "title": manifest["title"],
        "prompt_tokens": tot_prompt_tok,
        "completion_tokens": tot_comp_tok,
        "est_cost_usd": round(est_cost, 5),
        "scenes": out_scenes,
    }
    out_path = LOGS_DIR / "e2e_drama_translated.json"
    out_path.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n[OK] Saved {out_path} | Tokens: {tot_prompt_tok} in / {tot_comp_tok} out | Est cost: ${est_cost:.5f}", flush=True)


if __name__ == "__main__":
    main()
