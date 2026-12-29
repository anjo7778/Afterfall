"""Hosted synthetic worlds only. Select whole committed files before Minecraft opens a world."""
import gzip
import hashlib
import os
from pathlib import Path
import shutil
import struct
import zlib


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


root = Path(os.environ["RUNNER_TEMP"]) / "food-restart"
order = os.environ["AF_TORN_ORDER"]
require(os.environ.get("AF_LIVE_RUNNER") == "github-hosted" and
        os.environ.get("AF_ROOM_GUARD") == "true" and os.environ.get("GITHUB_ACTIONS") == "true"
        and order in ("A", "B", "C", "D", "E") and not root.is_symlink(), "Wrong trial")
require((root / "live-cut-marker").read_text() == "active-86", "Missing active interruption")
base = root / "committed"
region = Path("region/r.0.0.mca")
expected = {}
for line in (root / "committed.sha256").read_text().splitlines():
    digest, name = line.split("  ", 1)
    key = Path(name)
    require(not key.is_absolute() and ".." not in key.parts and key not in expected, "Invalid manifest")
    expected[key] = digest


def scan(folder):
    found = {}
    for path in folder.rglob("*"):
        require(not path.is_symlink(), "Unexpected link")
        if path.is_file():
            with path.open("rb") as stream:
                found[path.relative_to(folder)] = hashlib.file_digest(stream, "sha256").hexdigest()
    require(found.keys() == expected.keys(), "Incomplete generation")
    return {key for key in found if found[key] != expected[key]}


def record(data, lane):
    # The two real controllers are at chunk 16,0 and 17,0.
    entry = struct.unpack_from(">I", data, (16 + lane) * 4)[0]
    offset = (entry >> 8) * 4096
    size, codec = struct.unpack_from(">IB", data, offset)
    require(codec == 2 and 5 < size <= (entry & 255) * 4096 - 4, "Unexpected record")
    return offset + 5, offset + 4 + size


def read_chunk(data, lane):
    start, end = record(data, lane)
    return zlib.decompress(data[start:end])


def recover(source, target):
    # No per-controller credit, no graph merge and no use of the assertion witnesses.
    require(not scan(base), "Damaged rollback generation")
    changed = scan(source)
    target.mkdir()
    for key in expected:
        dest = target / key
        dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile((base if key in changed else source) / key, dest)
    require(not scan(target), "Repair failed verification")
    return changed


require(not scan(base) and region in expected, "Invalid checkpoint")
old = (base / region).read_bytes()
source = root / ("fault-" + order)
if order in ("A", "B"):
    lane = int(order == "B")
    shutil.copytree(root / ("torn-" + order), source)
    data = (source / region).read_bytes()
    require(read_chunk(data, lane) != read_chunk(old, lane) and
            read_chunk(data, 1 - lane) == read_chunk(old, 1 - lane), "Expected opposite versions")
    tail = (record(data, lane)[1] + 4095) // 4096 * 4096
    size, codec = struct.unpack_from(">IB", data, tail)
    require(codec == 2 and len(data) - tail - 5 == (size - 1) // 2, "Missing half write")
    damaged = region
elif order in ("C", "D"):
    lane = int(order == "D")
    shutil.copytree(base, source)
    data = bytearray(old)
    start, end = record(data, lane)
    data[end - 1] ^= 1  # Damage the checksum of the indexed payload without changing its header.
    (source / region).write_bytes(data)
    require(read_chunk(data, 1 - lane) == read_chunk(old, 1 - lane), "Other lane changed")
    try:
        read_chunk(data, lane)
    except zlib.error:
        pass
    else:
        raise RuntimeError("Published record still readable")
    damaged = region
else:
    shutil.copytree(base, source)
    graphs = []
    for key in expected:
        if key.suffix == ".dat" and "data" in key.parts:
            blob = (base / key).read_bytes()
            if blob.startswith(b"\x1f\x8b") and b"\x09\x00\x07Buffers" in gzip.decompress(blob):
                graphs.append(key)
    require(len(graphs) == 1, "Expected a unique saved copper graph")
    damaged = graphs[0]
    data = bytearray((source / damaged).read_bytes())
    data[-8] ^= 1
    (source / damaged).write_bytes(data)
    try:
        gzip.decompress(data)
    except gzip.BadGzipFile:
        pass
    else:
        raise RuntimeError("Published graph still readable")

require(scan(source) == {damaged}, "Unexpected damage scope")
ready = root / ("ready-" + order)
require(recover(source, ready) == {damaged}, "Incorrect fallback")
require(not recover(ready, root / "world"), "Repeated recovery changed state")
print("AF_GUARD", order, "replaced=1 repeat=0 verified=true")
