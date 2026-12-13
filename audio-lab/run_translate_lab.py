"""
Self-Recursive Translation Lab Harness (Token-Efficient)
Drives the real in-app Kotlin TranslationEngine on the Pixel 7 over the captured
81-phrase Thai drama benchmark (e2e_drama_input.json), pulls results, and prints
a compact quantitative scorecard vs baseline_v0.
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(r"C:\Users\Jordan\workspace\G1-Companion")
AUDIO_LAB = ROOT / "audio-lab"
LOGS = AUDIO_LAB / "logs"
DATA = AUDIO_LAB / "data"
ADB = Path(os.environ["USERPROFILE"]) / r"AppData\Local\Android\Sdk\platform-tools\adb.exe"
GRADLE = Path(r"C:\Users\Jordan\.gradle\wrapper\dists\gradle-8.10.2-all\7iv73wktx1xtkvlq19urqw1wm\gradle-8.10.2\bin\gradle.bat")
REMOTE_DIR = "/sdcard/Android/data/com.jstar.g1companion/files/audio_lab"

# 14 general-purpose diagnostic probes from real failure modes in baseline_v0
# (scene_id, phrase_1based_idx, label, good_any_regex, bad_any_regex)
PROBES = [
    ("drama_scene1", 2,  "S1P02 Plub nickname (not Grandma)", r"plub|sister", r"grandma|grandmother"),
    ("drama_scene1", 11, "S1P11 pose (not post)", r"\bpose\b", r"\bpost\b"),
    ("drama_scene1", 12, "S1P12 perfume/scent (not dish)", r"perfume|spray|scent|fragrance", r"\bdish\b|taste my"),
    ("drama_scene1", 16, "S1P16 reflector/softbox (not refocus/block)", r"reflector|softbox|soft box", r"refocus|soft block"),
    ("drama_scene2", 1,  "S2P01 Fall Collection party (not homework)", r"party|event|gala|collection", r"homework"),
    ("drama_scene2", 24, "S2P24 Plub couldn't come (not 'I')", r"plub|she|work|came up", r"so i couldn"),
    ("drama_scene2", 29, "S2P29 Cheers (not Crash)", r"cheers|clink|toast", r"\bcrash\b|collide"),
    ("drama_scene3", 2,  "S3P02 talk trash/like that (not dogs)", r"trash|crap|hell|rude|nonsense|garbage|like that", r"\bdogs?\b"),
    ("drama_scene3", 6,  "S3P06 buy people cheaply (not literal veg/fish)", r"cheap|nothing|anyone|everyone|throw|money|bought", r"vegetables? and fish"),
    ("drama_scene3", 8,  "S3P08 blank check (not 'check it')", r"blank check|blank cheque", r"check it or not|should i check"),
    ("drama_scene3", 18, "S3P18 rhetorical Q guns", r"didn't|don't|can't you|\?", r"^lun can't see"),
    ("drama_scene3", 20, "S3P20 punch their boss (not 'my boss')", r"their boss|his boss|the boss", r"my boss"),
    ("drama_scene3", 29, "S3P29 Tawan name (not 'the east')", r"tawan|sense|reasonable|saved", r"the east|in the east"),
    ("drama_scene3", 29, "S3P29 multi-speaker split", r"/|\n|saved|sense", r"helping out, right"),
]

STOPWORDS = {
    "a", "an", "the", "to", "of", "in", "on", "at", "is", "are", "was", "were",
    "be", "been", "am", "it", "its", "this", "that", "and", "or", "but", "so",
    "for", "with", "as", "by", "from", "just", "very", "really", "then", "now",
    "oh", "ah", "uh", "um", "hmm", "hey", "yeah", "yes", "ok", "okay", "like",
}


def tokenize(text: str) -> set:
    words = re.findall(r"[a-z']+", text.lower())
    return {w.strip("'") for w in words if len(w.strip("'")) > 1 and w.strip("'") not in STOPWORDS}


def build_and_install():
    env = os.environ.copy()
    env["ANDROID_HOME"] = str(Path(os.environ["USERPROFILE"]) / r"AppData\Local\Android\Sdk")
    print("[BUILD] :app:assembleDebug ...", flush=True)
    r = subprocess.run([str(GRADLE), ":app:assembleDebug"], cwd=str(ROOT), env=env, capture_output=True, text=True)
    if r.returncode != 0:
        print(r.stdout[-1500:])
        print(r.stderr[-1500:])
        sys.exit(1)
    print("[INSTALL] adb install -r ...", flush=True)
    r2 = subprocess.run([str(ADB), "install", "-r", str(ROOT / r"app\build\outputs\apk\debug\app-debug.apk")], capture_output=True, text=True)
    if r2.returncode != 0:
        print(r2.stdout, r2.stderr)
        sys.exit(1)


def run_on_pixel(model: str, out_path: Path):
    inp = LOGS / "e2e_drama_input.json"
    subprocess.run([str(ADB), "shell", f"mkdir -p {REMOTE_DIR}; svc power stayon usb; rm -f {REMOTE_DIR}/e2e_translate_result.json"], check=True)
    subprocess.run([str(ADB), "push", str(inp), f"{REMOTE_DIR}/e2e_drama_input.json"], check=True, capture_output=True)
    subprocess.run([str(ADB), "logcat", "-c"], check=True)
    subprocess.run([
        str(ADB), "shell",
        f"am start -n com.jstar.g1companion/.MainActivity --es benchmark_translate_json e2e_drama_input.json --es benchmark_translate_model {model}"
    ], check=True, capture_output=True)
    t0 = time.time()
    while time.time() - t0 < 200:
        r = subprocess.run([str(ADB), "shell", f"if [ -f {REMOTE_DIR}/e2e_translate_result.json ]; then echo YES; fi"], capture_output=True, text=True)
        if "YES" in r.stdout:
            break
        time.sleep(3)
    else:
        raise TimeoutError("Timed out waiting for e2e_translate_result.json on Pixel 7")
    subprocess.run([str(ADB), "pull", f"{REMOTE_DIR}/e2e_translate_result.json", str(out_path)], check=True, capture_output=True)


def evaluate(res_path: Path, manifest: dict):
    data = json.loads(res_path.read_text(encoding="utf-8"))
    if "error" in data:
        raise RuntimeError(f"Pixel translate error: {data['error']}")
    scenes_by_id = {s["id"]: s for s in data["scenes"]}

    all_lats = []
    ellipsis_starts = 0
    corrections = 0
    total_phrases = 0
    scene_f1 = {}

    for sid, m in manifest["envs"].items():
        s = scenes_by_id[sid]
        phrases = s["phrases"]
        total_phrases += len(phrases)
        for p in phrases:
            all_lats.append(p["latencyMs"])
            t = p["finalTranslation"].strip()
            if t.startswith("...") or t.startswith("…"):
                ellipsis_starts += 1
            if p.get("wasCorrected"):
                corrections += 1
        ref_toks = tokenize(" ".join(c["text"] for c in m["en_cues"]))
        hyp_toks = tokenize(" ".join(p["finalTranslation"] for p in phrases))
        inter = len(ref_toks & hyp_toks)
        prec = inter / len(hyp_toks) if hyp_toks else 0.0
        rec = inter / len(ref_toks) if ref_toks else 0.0
        f1 = 2 * prec * rec / (prec + rec) if (prec + rec) else 0.0
        scene_f1[sid] = (f1 * 100, rec * 100, prec * 100)

    probe_results = []
    probe_pass = 0
    for sid, idx, label, good_re, bad_re in PROBES:
        p = scenes_by_id[sid]["phrases"][idx - 1]
        txt = p["finalTranslation"]
        good = bool(re.search(good_re, txt, re.I))
        bad = bool(re.search(bad_re, txt, re.I))
        ok = good and not bad
        if ok:
            probe_pass += 1
        probe_results.append((label, ok, txt))

    all_lats.sort()
    avg_lat = sum(all_lats) / len(all_lats) if all_lats else 0
    p95_lat = all_lats[int(0.95 * (len(all_lats) - 1))] if all_lats else 0
    avg_f1 = sum(v[0] for v in scene_f1.values()) / len(scene_f1)

    return {
        "model": data.get("model"),
        "phrases": total_phrases,
        "avg_lat": avg_lat,
        "p95_lat": p95_lat,
        "ellipsis_starts": ellipsis_starts,
        "corrections": corrections,
        "scene_f1": scene_f1,
        "avg_f1": avg_f1,
        "probe_pass": probe_pass,
        "probe_total": len(PROBES),
        "probes": probe_results,
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--run-id", required=True)
    ap.add_argument("--model", default="gpt-4o-mini")
    ap.add_argument("--skip-build", action="store_true")
    ap.add_argument("--eval-only", action="store_true")
    args = ap.parse_args()

    manifest = json.loads((DATA / "e2e_drama_manifest.json").read_text(encoding="utf-8"))
    out_path = LOGS / f"e2e_translate_{args.run_id}.json"

    if not args.eval_only:
        if not args.skip_build:
            build_and_install()
        run_on_pixel(args.model, out_path)

    cur = evaluate(out_path, manifest)
    base_path = LOGS / "e2e_translate_baseline_v0.json"
    base = evaluate(base_path, manifest) if base_path.exists() and args.run_id != "baseline_v0" else None

    print(f"\n================ TRANSLATE LAB: {args.run_id} ({cur['model']}) ================")
    def d(val, bval, fmt="{:+.1f}"):
        return f" ({fmt.format(val - bval)})" if base else ""

    print(f"Probes Passed  : {cur['probe_pass']}/{cur['probe_total']}" + (f" ({cur['probe_pass']-base['probe_pass']:+d} vs v0)" if base else ""))
    print(f"Content-Word F1: {cur['avg_f1']:.1f}%{d(cur['avg_f1'], base['avg_f1'] if base else 0)}  "
          f"[S1={cur['scene_f1']['drama_scene1'][0]:.1f}% S2={cur['scene_f1']['drama_scene2'][0]:.1f}% S3={cur['scene_f1']['drama_scene3'][0]:.1f}%]")
    print(f"Leading '...'  : {cur['ellipsis_starts']}/{cur['phrases']}" + (f" ({cur['ellipsis_starts']-base['ellipsis_starts']:+d} vs v0)" if base else ""))
    print(f"Corrections    : {cur['corrections']}/{cur['phrases']}")
    print(f"Latency Avg/P95: {cur['avg_lat']:.0f}ms / {cur['p95_lat']:.0f}ms")
    print("--- 14 HARD-CASE PROBES ---")
    for label, ok, txt in cur["probes"]:
        mark = "PASS" if ok else "FAIL"
        print(f"  [{mark}] {label:42s} -> {txt[:95]}")


if __name__ == "__main__":
    main()
