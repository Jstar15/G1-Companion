import zipfile
import pathlib
import struct
import collections
import datetime

zip_path = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\bugreport_g2.zip")
out_dir = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\btsnoop2")
out_dir.mkdir(exist_ok=True)

BTSNOOP_EPOCH = 0x00dcddb30f2f8000

with zipfile.ZipFile(zip_path) as z:
    names = [n for n in z.namelist() if "btsnooz" in n or "btsnoop" in n]
    print("log entries:", names)
    for name in names:
        data = z.read(name)
        target = out_dir / pathlib.Path(name).name
        target.write_bytes(data)
        print(name, len(data), "bytes")

        d = data
        if not d.startswith(b"btsnoop\x00"):
            continue
        off = 16
        buffers = {}
        values = []
        first_ts = last_ts = None
        while off + 24 <= len(d):
            orig, incl, flags, drops = struct.unpack(">IIII", d[off:off + 16])
            ts, = struct.unpack(">Q", d[off + 16:off + 24])
            off += 24
            if incl == 0 or off + incl > len(d):
                break
            payload = d[off:off + incl]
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
                values.append(att[3:])

        def fmt(t):
            return datetime.datetime.utcfromtimestamp((t - BTSNOOP_EPOCH) / 1e6).strftime("%H:%M:%S")

        print("  window", fmt(first_ts), "->", fmt(last_ts), "writes", len(values))
        pref = collections.Counter(v[:2].hex() for v in values if len(v) >= 2)
        print("  prefixes:", pref.most_common(8))
        dashboard = [v for v in values if v[:2] == b"\x06\xbd"]
        print("  06bd frames:", len(dashboard), "sizes:", collections.Counter(len(v) for v in dashboard).most_common(4))
        if dashboard:
            (out_dir / "map_frames.txt").write_text(
                "\n".join(v.hex() for v in dashboard), encoding="utf-8"
            )
            print("  saved map frames")
