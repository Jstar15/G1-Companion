import zipfile
import pathlib
import struct
import zlib

zip_path = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\bugreport_g1.zip")
out_dir = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\btsnoop")
out_dir.mkdir(exist_ok=True)

with zipfile.ZipFile(zip_path) as z:
    for name in ("FS/data/misc/bluetooth/logs/btsnooz_hci.log",
                 "FS/data/misc/bluetooth/logs/btsnooz_hci.log.last"):
        try:
            data = z.read(name)
        except KeyError:
            continue
        target = out_dir / pathlib.Path(name).name
        target.write_bytes(data)
        print(name, "->", len(data), "bytes; magic:", data[:7])

        # btsnooz: 7-byte magic "btsnooz", then repeated [4-byte BE length][deflate payload]
        payload = data[7:]
        out = bytearray()
        offset = 0
        chunks = 0
        while offset + 4 <= len(payload):
            (length,) = struct.unpack(">I", payload[offset:offset + 4])
            offset += 4
            if length == 0 or offset + length > len(payload):
                break
            block = payload[offset:offset + length]
            offset += length
            try:
                out += zlib.decompress(block)
                chunks += 1
            except zlib.error:
                break
        print("  decompressed chunks:", chunks, "bytes:", len(out))
        if out:
            (out_dir / (target.name + ".btsnoop")).write_bytes(out)
