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
        and order in ("A", "B", "C", "D", "E", "F", "G", "H", "I", "J") and not root.is_symlink(), "Wrong trial")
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


def graph_key():
    graphs = []
    for key in expected:
        if key.suffix == ".dat" and "data" in key.parts:
            blob = (base / key).read_bytes()
            if blob.startswith(b"\x1f\x8b") and b"\x09\x00\x07Buffers" in gzip.decompress(blob):
                graphs.append(key)
    require(len(graphs) == 1, "Expected a unique saved copper graph")
    return graphs[0]


def damage_graph(path):
    data = bytearray(path.read_bytes())
    data[-8] ^= 1
    path.write_bytes(data)
    try:
        gzip.decompress(path.read_bytes())
    except gzip.BadGzipFile:
        return
    raise RuntimeError("Published graph still readable")


def damage_records(path, lanes):
    original = path.read_bytes()
    data = bytearray(original)
    for lane in lanes:
        read_chunk(original, lane)
        _, end = record(original, lane)
        data[end - 1] ^= 1
    path.write_bytes(data)
    published = path.read_bytes()
    for lane in range(2):
        if lane not in lanes:
            require(read_chunk(published, lane) == read_chunk(original, lane), "Other lane changed")
            continue
        try:
            read_chunk(published, lane)
        except zlib.error:
            continue
        raise RuntimeError("Published record still readable")


require(not scan(base) and region in expected, "Invalid checkpoint")
old = (base / region).read_bytes()
source = root / ("fault-" + order)
damaged = set()
if order in ("A", "B", "G", "H"):
    lane = int(order in ("B", "H"))
    shutil.copytree(root / ("torn-B" if lane else "torn-A"), source)
    data = (source / region).read_bytes()
    require(read_chunk(data, lane) != read_chunk(old, lane) and
            read_chunk(data, 1 - lane) == read_chunk(old, 1 - lane), "Expected opposite versions")
    tail = (record(data, lane)[1] + 4095) // 4096 * 4096
    size, codec = struct.unpack_from(">IB", data, tail)
    require(codec == 2 and len(data) - tail - 5 == (size - 1) // 2, "Missing half write")
    damaged.add(region)
else:
    shutil.copytree(base, source)
    require((source / region).read_bytes() == old, "Expected both old records")

if order in ("C", "D", "I", "J"):
    lanes = (0, 1) if order in ("I", "J") else (int(order == "D"),)
    damage_records(source / region, lanes)
    damaged.add(region)
    print("AF_DAMAGE", order, "indexed_records_unreadable=", len(lanes))

if order in ("E", "I"):
    graph = graph_key()
    damage_graph(source / graph)
    damaged.add(graph)
    print("AF_DAMAGE", order, "graph_unreadable=true")
elif order in ("F", "G", "H", "J"):
    graph = graph_key()
    later = root / "later-graph.dat"
    shutil.copyfile(later, source / graph)
    require((source / graph).read_bytes() == later.read_bytes() and
            gzip.decompress(later.read_bytes()) != gzip.decompress((base / graph).read_bytes()),
            "Expected verified newer graph")
    damaged.add(graph)
    print("AF_DAMAGE", order, "newer_graph=true")

require(damaged and scan(source) == damaged, "Unexpected damage scope")
if os.environ.get("AF_RECOVERY_TRIAL") == "true":
    from restart_guard import exercise
    exercise(graph_key(), region, scan, damage_graph, damage_records)
    raise SystemExit(0)

ready = root / ("ready-" + order)
require(recover(source, ready) == damaged, "Incorrect fallback")
require(not recover(ready, root / "world"), "Repeated recovery changed state")
print("AF_GUARD", order, f"replaced={len(damaged)} repeat=0 verified=true")
