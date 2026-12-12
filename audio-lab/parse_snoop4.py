import pathlib
import struct
import collections

p = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\btsnoop\btsnooz_hci.log")
d = p.read_bytes()
off = 16
buffers = {}
values = []
recs = 0


def drain(handle):
    buf = bytes(buffers.get(handle, b""))
    if len(buf) < 4:
        return None
    l2len = struct.unpack("<H", buf[:2])[0]
    if len(buf) < 4 + l2len:
        return None
    att = buf[4:4 + l2len]
    buffers[handle] = bytearray()
    return att


while off + 24 <= len(d):
    orig, incl, flags, drops = struct.unpack(">IIII", d[off:off + 16])
    off += 24
    if incl == 0 or off + incl > len(d):
        break
    payload = d[off:off + incl]
    off += incl
    recs += 1
    if payload[:1] != b"\x02" or len(payload) < 5:
        continue
    acl = payload[1:]
    hf, dlen = struct.unpack("<HH", acl[:4])
    handle = hf & 0x0FFF
    pb = (hf >> 12) & 0x3
    data = acl[4:4 + dlen]

    if pb == 0x2:
        buffers[handle] = bytearray(data)
    elif pb == 0x1:
        buffers.setdefault(handle, bytearray()).extend(data)
    else:
        continue

    att = drain(handle)
    if att and len(att) >= 3 and att[0] in (0x52, 0x12):
        values.append(att[3:])

print("records", recs, "att writes", len(values))
prefix = collections.Counter(v[:2].hex() for v in values if len(v) >= 2)
print("top prefixes:", prefix.most_common(8))
dashboard = [v for v in values if v[:2] == b"\x06\xbd"]
print("06 bd frames:", len(dashboard))
sizes = collections.Counter(len(v) for v in dashboard)
print("sizes:", sizes.most_common(5))
if dashboard:
    pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\map_frames_hex.txt").write_text(
        "\n".join(v.hex() for v in dashboard), encoding="utf-8"
    )
    print("saved", len(dashboard), "frames")
