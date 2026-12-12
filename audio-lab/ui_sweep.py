from PIL import Image
import numpy as np, pathlib

REF = pathlib.Path(r"C:\Users\Jordan\workspace\G1-Companion\docs\ui-reference")
OURS = pathlib.Path(r"C:\Users\Jordan\workspace\G1-Companion\docs\ui-shots")

PAIRS = [
    ("05-settings.png", "ui_settings.png"),
    ("04-my-g1.png", "ui_my_g1.png"),
    ("03-navigate.png", "ui_navigate.png"),
    ("06-translate.png", "ui_translate.png"),
    ("07-transcribe.png", "ui_transcribe.png"),
    ("08-teleprompt.png", "ui_teleprompt.png"),
    ("09-even-ai.png", "ui_assistant.png"),
    ("10-headup-settings.png", "ui_headup.png"),
]


def load(p):
    return np.array(Image.open(p).convert("L")), np.array(Image.open(p).convert("RGB"))


def card_margin(rgb):
    # page is #2A2A2A (42), card is #232323 (35). Find the most common first dark-to-darker edge.
    edges = []
    for y in range(400, 1500, 25):
        row = rgb[y, :, :].astype(int).sum(axis=1)
        for x in range(5, 200):
            if row[x] < row[x - 1] - 4:
                edges.append(x)
                break
    if not edges:
        return None
    vals, counts = np.unique(edges, return_counts=True)
    return int(vals[np.argmax(counts)])


def ink_bbox(gray, x0, x1, y0, y1, thresh=120):
    crop = gray[y0:y1, x0:x1]
    ys, xs = np.where(crop > thresh)
    if not len(ys):
        return None
    return (ys.max() - ys.min() + 1, xs.max() - xs.min() + 1)


def title_ink(gray):
    return ink_bbox(gray, 300, 800, 130, 210)


def header_ink(gray):
    return ink_bbox(gray, 40, 320, 280, 360)


def first_row_top(gray):
    # first text cluster below the header area
    col = (gray[300:1600, 240:900] > 120).sum(axis=1)
    for i, v in enumerate(col):
        if v:
            return 300 + i
    return None


print(f"{'screen':<22}{'margin ref/ours':<20}{'title h ref/ours':<20}{'hdr h ref/ours':<18}")
for ref_name, our_name in PAIRS:
    rp, op = REF / ref_name, OURS / our_name
    if not rp.exists() or not op.exists():
        print(f"{our_name:<22}missing")
        continue
    rg, rc = load(rp)
    og, oc = load(op)
    rm, om = card_margin(rc), card_margin(oc)
    rt, ot = title_ink(rg), title_ink(og)
    rh, oh = header_ink(rg), header_ink(og)
    def fmt(a, b):
        return f"{a if a else '-'} / {b if b else '-'}"
    print(f"{our_name:<22}{fmt(rm, om):<20}{fmt(rt[0] if rt else None, ot[0] if ot else None):<20}{fmt(rh[0] if rh else None, oh[0] if oh else None):<18}")
