import zipfile
import pathlib
import struct
import collections
import datetime
import glob

BTSNOOP_EPOCH = 0x00dcddb30f2f8000
out_lines = []


def parse_btsnoop(data):
    if not data.startswith(b"btsnoop\x00"):
        return None
    off = 16
    buffers = {}
    writes = []
    first_ts = last_ts = None
    while off + 24 <= len(data):
        orig, incl, flags, drops = struct.unpack(">IIII", data[off:off + 16])
        ts, = struct.unpack(">Q", data[off + 16:off + 24])
        off += 24
        if incl == 0 or off + incl > len(data):
            break
        payload = data[off:off + incl]
        off += incl
        if first_ts is None:
            first_ts = ts
        last_ts = ts
        if payload[:1] != b"\x02" or len(payload) < 5:
            continue
        acl = payload[1:]
        hf, dlen = struct.unpack("<HH", acl[:4])
        handle = hf & 0x0FFF
        pb = (hf >> 12) & 0x3
        chunk = acl[4:4 + dlen]
        if pb == 0x2:
            buffers[handle] = bytearray(chunk)
        elif pb == 0x1:
            buffers.setdefault(handle, bytearray()).extend(chunk)
        else:
            continue
        buf = bytes(buffers.get(handle, b""))
        if len(buf) < 4:
            continue
        l2len = struct.unpack("<H", buf[:2])[0]
        if len(buf) < 4 + l2len:
            continue
        buffers[handle] = bytearray()
        att = buf[4:4 + l2len]
        if len(att) >= 3 and att[0] in (0x52, 0x12):
            writes.append(att[3:])
    return first_ts, last_ts, writes


def fmt(t):
    return datetime.datetime.utcfromtimestamp((t - BTSNOOP_EPOCH) / 1e6).strftime("%H:%M:%S")


for path in sorted(glob.glob(str(pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp") / "bugrep_*.zip"))):
    try:
        with zipfile.ZipFile(path) as z:
            names = [n for n in z.namelist() if "btsnooz" in n or "btsnoop" in n]
            for name in names:
                parsed = parse_btsnoop(z.read(name))
                if not parsed:
                    continue
                first, last, writes = parsed
                pref = collections.Counter(w[:2].hex() for w in writes if len(w) >= 2)
                maps = [w for w in writes if w[:2] == b"\x06\xbd"]
                line = (
                    f"{pathlib.Path(path).name} {pathlib.Path(name).name} "
                    f"[{fmt(first)}-{fmt(last)}] writes={len(writes)} "
                    f"06bd={len(maps)} top={pref.most_common(4)}"
                )
                print(line)
                out_lines.append(line)
                if maps:
                    best = max(maps, key=len)
                    print("   longest 06bd:", len(best), best[:40].hex(" "))
                    target = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\map_frames.txt")
                    target.write_text("\n".join(w.hex() for w in maps), encoding="utf-8")
                    print("   saved", len(maps), "frames ->", target)
    except Exception as exc:  # noqa: BLE001
        print(path, "error", exc)
