import re
import pathlib
import collections

log = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\widget_capture.log")
text = log.read_text(encoding="utf-8", errors="ignore")

frames = []
for m in re.finditer(r"sent status ([0-9a-f]{2})\s+\w 0 , sent size: (\d+)\s+sent: ([0-9a-f ]+)", text):
    cmd = m.group(1)
    size = int(m.group(2))
    hexpart = m.group(3).strip()
    data = bytes.fromhex(hexpart.replace(" ", ""))
    frames.append((cmd, size, data))

by_size = collections.Counter(size for _, size, _ in frames)
print("count:", len(frames))
print("sizes:", sorted(by_size.items(), key=lambda kv: -kv[1])[:10])

# Show a few full 189-byte frames
big = [d for _, s, d in frames if s == 189]
print("big frames:", len(big))
if big:
    for i in range(3):
        d = big[i]
        print(f"--- frame {i} len={len(d)}")
        print(d[:32].hex(" "))
        print("tail:", d[-16:].hex(" "))

# 185/144 samples headers
for target in (185, 144, 174):
    sample = [d for _, s, d in frames if s == target][:1]
    for d in sample:
        print(f"=== size {target} header:", d[:24].hex(" "))
