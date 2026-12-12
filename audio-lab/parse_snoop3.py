import pathlib
import struct

p = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\btsnoop\btsnooz_hci.log")
d = p.read_bytes()
off = 16
buffers = {}
results = []
recs = 0


def try_parse(handle, sink):
    buf = bytes(buffers.get(handle, b""))
    if len(buf) < 4:
        return
    l2cap_len, cid = struct.unpack("<HH", buf[:4])
    if len(buf) < 4 + l2cap_len:
        return
    att = buf[4:4 + l2cap_len]
    if len(att) >= 3 and att[0] in (0x52, 0x12):
        value = att[3:]
        if value[:2] in (b"\x06\xbd", b"\x06\x07", b"\x06\x0c"):
            sink.append(value)
    buffers[handle] = bytearray()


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
    handle_flags, dlen = struct.unpack("<HH", acl[:4])
    handle = handle_flags & 0x0FFF
    pb = (handle_flags >> 12) & 0x3
    data = acl[4:4 + dlen]

    if pb == 0x2:
        buffers[handle] = bytearray(data)
        try_parse(handle, results)
    elif pb == 0x1:
        buffers.setdefault(handle, bytearray()).extend(data)
        try_parse(handle, results)

print("records", recs, "dashboard frames", len(results))
sizes = {}
for v in results:
    sizes[len(v)] = sizes.get(len(v), 0) + 1
print("sizes:", sorted(sizes.items(), key=lambda kv: -kv[1])[:8])
big = [v for v in results if len(v) > 100]
print("big:", len(big))
if big:
    print("sample:", big[0][:48].hex(" "), "...")
    pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\big_frames.txt").write_text(
        "\n".join(v.hex() for v in big[:40]), encoding="utf-8"
    )
