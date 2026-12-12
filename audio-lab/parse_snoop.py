import pathlib
import struct

for name in ("btsnooz_hci.log", "btsnooz_hci.log.last"):
    p = pathlib.Path(r"C:\Users\Jordan\AppData\Local\Temp\btsnoop") / name
    if not p.exists():
        continue
    d = p.read_bytes()
    offset = 16
    records = 0
    att_writes = 0
    found = []
    while offset + 24 <= len(d):
        orig, incl, flags, drops = struct.unpack(">IIII", d[offset:offset + 16])
        offset += 16
        if incl == 0 or offset + incl > len(d):
            break
        payload = d[offset:offset + incl]
        offset += incl
        records += 1
        # H4 packet type 0x02 = ACL
        if not payload or payload[0] != 0x02:
            continue
        acl = payload[1:]
        if len(acl) < 5:
            continue
        handle_flags, data_len = struct.unpack("<HH", acl[:4])
        l2cap = acl[4:4 + data_len]
        if len(l2cap) < 4:
            continue
        # ATT opcode directly (some stacks omit L2CAP header in these logs); try both layouts
        for candidate in (l2cap, l2cap[4:]):
            if len(candidate) < 3:
                continue
            opcode = candidate[0]
            if opcode in (0x52, 0x12):  # write cmd / write req
                value = candidate[3:]
                att_writes += 1
                if value[:2] == b"\x06\xbd" or value[:2] == b"\x06\x07":
                    found.append((value[:2].hex(), len(value), value))
                break
    print(f"{name}: records={records} att_writes={att_writes} dashboard={len(found)}")
    for cmd, length, value in found[:6]:
        print("   ", cmd, length, value[:48].hex(" "))
