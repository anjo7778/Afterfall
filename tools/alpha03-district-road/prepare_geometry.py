"""Prepare two observer sources from pinned public inputs on a disposable GitHub runner."""
from hashlib import sha1, sha256
from pathlib import Path
import os
import subprocess
import sys

PHASE3 = "c44c5746d77f77fd73a45c0641b35172613d7671"
# Checkout, exact tree path, Git blob, SHA-256 of original bytes.
INPUTS = (
    ("phase3", "src/arrivalcity/java/dev/afreach/ResidentStreet.java",
     "c4606106751493a5617fec06218d904e4b94c05c", "40c466b584d2a495c65378ea44e2e492d47d8d4ed729bcc78d0959e648d718f0"),
    ("phase3", "src/arrivalroad/java/dev/afreach/RoadLand.java",
     "6dc639e31fe86bd3d9007ad4e73794cf1bc74a1a", "4001f0074caf8eb1370de77ab187c6495928b5cde2665158ae47b34570e43f73"),
    ("phase3", "src/arrivalroad/java/dev/afreach/RoadShape.java",
     "e3cf40c86f7b0d1ac7d84e0b1b12cecc3bd09e34", "26efc2200077ac18ead3390fa450661720f6197a73d28020a788c1feff3c5aca"),
    ("qa", "tools/alpha03-district-road/RoadEdges.java",
     "b08ba7afa63105f5330b02c80c0e54bb93854d5b", "c279b0e24a527c44d7950a33780f04b92cc6492c42e84b874f313b5265a3af48"),
    ("qa", "tools/alpha03-district-road/RoadRows.java",
     "2db2cf05d5e50943b79b22698c7cb1493712be1d", "e2af783815ce5b2430294c63fb0a71cdcb0e6d4e1e233db97fa9d2c30d0787ea"),
    ("qa", "tools/alpha03-district-road/RoadBirths.java",
     "51dedadba95a38ce970899f06201acc6600c8617", "b085f46000a7f8e77cb5ea37d5279fa6deaf263e3763927d51357727b24e1dc5"),
)
OUTPUTS = {
    "RoadShape.java": ("f71451921d4c64878433b7467606bfd322e39945",
                       "13089d1f09ddfca2dbc2f5f8c899ac2a43027555fafec12ed6de06a6f1ba19d6", 11372),
    "RoadEdges.java": ("e265e937effc4fdfee9519acfcdef55c6c2fea3e",
                       "7d288e62319ac54ee03293e2ae085f2b516353b8b2e19e1f3135585ff69c2cdb", 9851),
}
SHAPE = (
    b"static final int[][] WAYS = ", b"record Run(", b"record Shape(",
    b"final Column[][] columns = ", b"Shape shape(", b"Run run(",
    b"boolean joined(", b"static boolean inside(", b"RoadShape() {}",
)
EDGES = (
    b"enum Guess {", b"static final class Piece {", b"final Map<RoadShape.Run, Piece> rows = ",
    b"RoadEdges(RoadShape road) {", b"List<String> explain(",
)


def require(ok):
    if not ok:
        raise ValueError()


def fingerprints(data):
    header = b"blob %d\0" % len(data)
    return sha1(header + data, usedforsecurity=False).hexdigest(), sha256(data).hexdigest()


def git(root, *args):
    return subprocess.run(
        ["git", "--no-replace-objects", "-C", str(root), *args], check=True, timeout=15,
        stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
        env={**os.environ, "GIT_NO_LAZY_FETCH": "1", "GIT_TERMINAL_PROMPT": "0"},
    ).stdout


def open_members(data, members, count):
    require(len(set(members)) == len(members) == count)
    for member in members:
        marker = b"\n    private " + member
        require(data.count(marker) == 1)
        data = data.replace(marker, b"\n    " + member, 1)
    return data


def prepare():
    global stage
    require(len(sys.argv) == 1 and sys.platform == "linux")
    require(os.environ["GITHUB_ACTIONS"] == "true" and os.environ["RUNNER_ENVIRONMENT"] == "github-hosted")
    require(os.environ["GITHUB_REPOSITORY"] == "anjo7778/Afterfall")
    require(os.environ["GITHUB_REF"] == "refs/heads/codex/ci-alpha03-combined")
    require(os.environ["GITHUB_EVENT_NAME"] == "push" and os.environ["GITHUB_RUN_ATTEMPT"] == "1")
    workspace = Path(os.environ["GITHUB_WORKSPACE"]).resolve(strict=True)
    temp = Path(os.environ["RUNNER_TEMP"]).resolve(strict=True)
    stage = "revision"
    for key, commit in (("phase3", PHASE3), ("qa", os.environ["GITHUB_SHA"])):
        root = workspace / key
        require(root.resolve(strict=True) == root and (root / ".git").is_dir())
        require(git(root, "rev-parse", "HEAD") == commit.encode("ascii") + b"\n")

    stage = "source"
    sources = {}
    for key, path, blob, digest in INPUTS:
        name = Path(path).name
        require(name not in sources)
        root = workspace / key
        expected = f"100644 blob {blob}\t{path}\n".encode("ascii")
        require(git(root, "ls-tree", "HEAD", "--", path) == expected)
        raw = git(root, "cat-file", "blob", blob)
        require(fingerprints(raw) == (blob, digest))
        sources[name] = raw
    require(len(sources) == 6)

    stage = "layout"
    target = temp / "district-input/tools/alpha1-open-day"
    require(target.resolve(strict=True) == target and target.is_dir() and not target.is_relative_to(workspace))
    for name, raw in sources.items():
        path = target / name
        require(not path.is_symlink())
        if name in OUTPUTS:
            require(not path.exists())
        else:
            require(path.is_file() and path.read_bytes() == raw)

    stage = "shape"
    shape = open_members(sources["RoadShape.java"], SHAPE, 9)
    end = b'\n        lines.add("done");\n'
    report = b"\n        lines.addAll(RoadEdges.lines(this, cities, atX, atY, atZ));"
    require(shape.count(end) == 1 and report not in shape)
    shape = shape.replace(end, report + end, 1)
    stage = "edges"
    edges = open_members(sources["RoadEdges.java"], EDGES, 5)

    stage = "output-pins"
    prepared = {"RoadShape.java": shape, "RoadEdges.java": edges}
    for name, raw in prepared.items():
        blob, digest, length = OUTPUTS[name]
        require(len(raw) == length and fingerprints(raw) == (blob, digest))
    stage = "write"
    for name, raw in prepared.items():
        with (target / name).open("xb") as stream:
            require(stream.write(raw) == len(raw))
    stage = "readback"
    for name, raw in (sources | prepared).items():
        path = target / name
        require(path.is_file() and not path.is_symlink() and path.read_bytes() == raw)


if __name__ == "__main__":
    stage = "host"
    try:
        prepare()
    except Exception:
        sys.exit("AF_ROAD_GEOMETRY HOLD stage=" + stage)
    print("AF_ROAD_GEOMETRY READY inputs=6 copies=2 shape=9 report=1 edges=5")
