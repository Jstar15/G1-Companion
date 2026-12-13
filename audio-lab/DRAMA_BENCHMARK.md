# Thai Drama Long-Form Benchmark

Three **90 s** clips from a Thai TV drama, used to measure the long-form/music-bed path rather than
only the short benchmark suites.

- Source: YouTube `https://www.youtube.com/watch?v=87ZIk_zLP34` — “[Eng Sub] มีสติหน่อยคุณธีร์ Me and Thee | EP.1 [1/4]”
- Clips: `e2e_drama_scene1.wav`, `e2e_drama_scene2.wav`, `e2e_drama_scene3.wav` in `audio-lab/data/`
  (media is gitignored; the original upload is in `data/e2e_drama_manifest.json`).
- Gold text: Whisper-1 Thai, one full-clip reference per scene. The original YouTube auto-captions were
  **33.7 chars/sec** on scene1 and contained speaker labels/English, which produced a fake 68.98% CER.
  Whisper-1 gold is **10.6 / 6.8 / 6.9 chars/sec** and gives a realistic baseline.
- Stored references: `audio-lab/drama_gold/drama_scene{1,2,3}.json` + `*_meta.json`.

## Baseline vs current (Zipformer Thai, Pixel 7)

| Scene | Duration | Baseline CER | DF0.14 CER | Delta |
|---|---:|---:|---:|---:|
| scene1 | 90 s | 23.65% | **20.27%** | -3.38 |
| scene2 | 90 s | 17.99% | **17.46%** | -0.53 |
| scene3 | 90 s | 28.72% | **28.72%** | 0.00 |
| **Mean** | | **23.45%** | **22.15%** | **-1.30** |

Short reverb drama (`set4_reverb_drama`) also improved **16.42% -> 16.04%**; cafe crowd
(`set3_cafe_crowd`) stayed **53.62%**, short phrases stayed **4.38%**.

## Reproduce

```powershell
cd G1-Companion\audio-lab
# copy the three WAVs and meta JSONs into data/ first (meta files are in drama_gold/)
Copy-Item ..\drama_gold\drama_scene1_meta.json .\data\   # adjust path
& .\.venv\python.exe run_phone_benchmark.py --wav e2e_drama_scene1.wav `
    --meta drama_scene1_meta.json --modes zipformer_onnx --lang th `
    --run-id drama-check
```

Repeat for scenes 2 and 3. Results land in `logs/phone_experiments.jsonl`; combined JSON rows include
CER, sub/del/ins and inference time.

## What has been tried

See `MEMORY.md` §3 for the full reject list. In short: longer `MAX_UTT` (12/15 s), lower
`blankPenalty`, music DF 0.24/0.36/0.60/0.0, music EQ 0.55, music dereverb 0.30/0.80, and shorter
minimum utterances were all tested on this set. Only the **music-scene DF 0.14 floor** was kept.
