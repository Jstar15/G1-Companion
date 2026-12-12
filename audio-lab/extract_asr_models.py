"""Extract only the sherpa-onnx files the Android app keeps:
encoder*.int8.onnx, decoder*.onnx, joiner*.onnx, tokens.txt.
Mirrors ZipformerModelSpec.isWantedModelFile so the PC bench loads exactly what the phone would.
"""
import pathlib
import tarfile

MODELS = pathlib.Path(r"C:\Users\Jordan\workspace\G1-Companion\audio-lab\data\models")


def wanted(base: str) -> bool:
    if base == "tokens.txt":
        return True
    if not base.endswith(".onnx"):
        return False
    if base.startswith("encoder"):
        return base.endswith(".int8.onnx")
    return base.startswith("decoder") or base.startswith("joiner")


def extract(archive: pathlib.Path) -> None:
    print(f"== {archive.name}")
    with tarfile.open(archive, "r:bz2") as tf:
        members = [m for m in tf.getmembers() if m.isfile()]
        for m in members:
            base = pathlib.PurePosixPath(m.name).name
            if not wanted(base):
                continue
            # model dir name = the archive's top-level directory
            top = pathlib.PurePosixPath(m.name).parts[0]
            dest_dir = MODELS / top
            dest_dir.mkdir(parents=True, exist_ok=True)
            dest = dest_dir / base
            with tf.extractfile(m) as src, open(dest, "wb") as out:
                while True:
                    chunk = src.read(8 * 1024 * 1024)
                    if not chunk:
                        break
                    out.write(chunk)
            print(f"   {base:32s} {dest.stat().st_size/1e6:8.1f} MB")


for name in ["parakeet.tar.bz2", "zipformer_en.tar.bz2"]:
    extract(MODELS / name)

print("\n== extracted trees ==")
for d in sorted(MODELS.iterdir()):
    if d.is_dir():
        total = sum(f.stat().st_size for f in d.rglob("*") if f.is_file())
        print(f"{d.name}: {total/1e6:.1f} MB, {len(list(d.iterdir()))} files")
