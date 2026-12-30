"""Which materials and edges repeat on the road-shaped surfaces near a natural arrival? Sums only, no positions.

prepare                         Write build/arrivalEdge: SeedPreflight.java as in arrival_road.py, and RoadShape.java opened for RoadEdges.java.
report ROOT SEED:EXIT [...]     The strict verdict for each seed, then the pieces and the signatures that repeat. Read-only.

Exit 0 every seed is measured, 1 a run failed, 2 a record is missing. This is a measurement. It approves no street and names no candidate.
"""
from collections import defaultdict
from pathlib import Path
import re
import sys

import arrival_road
import arrival_seed_check
import arrival_why

SHAPE = arrival_why.REPO / "src/arrivalroad/java/dev/afreach/RoadShape.java"
TARGET = arrival_why.REPO / "build/arrivalEdge/java/dev/afreach"
OPENED = ("static final int[][] WAYS = ", "record Run(", "record Shape(", "final Column[][] columns = ", "Shape shape(", "Run run(", "boolean joined(",
          "static boolean inside(")
DONE = '        lines.add("done");\n'
CALL = "        lines.addAll(RoadEdges.lines(this, cities, atX, atY, atZ));\n"
NEW = ("edges", "guess", "piece")
STEADY = 60


def derived(text):
    """RoadShape with eight members no longer private and one more call. Its rules stay as they are."""
    for old, new in [("    private " + member, "    " + member) for member in OPENED] + [(DONE, CALL + DONE)]:
        if text.count(old) != 1:
            raise ValueError(f"RoadShape.java has changed. Review the copy first: {old.strip()}")
        text = text.replace(old, new)
    return text


def measure(log):
    """Return the rows of RoadShape and of RoadEdges for one log, or None if they are not one complete record that adds up."""
    old = arrival_road.measure(re.sub(rf"AF_ROAD (?:{'|'.join(NEW)}) .*", "", log))
    rows = {name: [arrival_seed_check.fields(line) for line in re.findall(rf"AF_ROAD {name} (.+)", log)] for name in NEW}
    if old is None or len(rows["edges"]) != 1:
        return None
    edges, sums = rows["edges"][0], old["sums"][0]
    kept = int(edges["kept"])
    if sum(int(row["columns"]) for row in rows["guess"]) != kept or sum(int(row["pieces"]) for row in rows["guess"]) != int(edges["pieces"]):
        return None
    if kept > min(int(sums["ring_level"]), int(sums["ring_shared"])) or len(rows["piece"]) != min(8, int(edges["pieces"])):
        return None
    return old | rows


def signature(piece):
    """Surface and the two outer edges, by their most common block. None if one of them is not steady."""
    parts = []
    for name in ("surface", "edge1", "edge2"):
        block, share = piece[name].split(",")[0].rsplit("*", 1)
        if name != "surface" and int(share) < STEADY:
            return None
        parts.append(f"{name} {block}")
    return ", ".join(parts)


def report(root, runs):
    strict, missing, repeats = [], 0, defaultdict(list)
    for run in runs:
        seed, code = map(int, run.split(":"))
        path = root / f"logs/seed-{seed}.log"
        log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
        strict.append(arrival_seed_check.judge(log, seed, code)[0])
        print(f"{seed} strict verdict {strict[-1].upper()}")
        rows = measure(log)
        if rows is None:
            missing += 1
            print("  no complete record")
            continue
        sums, edges = rows["sums"][0], rows["edges"][0]
        print(f"  {arrival_road.reading(sums)}\n  {edges['kept']} columns meet all of this at once, in {edges['pieces']} pieces")
        print("  hints:", {row["name"]: f"{row['pieces']} pieces, {row['columns']} columns" for row in rows["guess"] if int(row["pieces"])})
        for row in rows["material"]:
            if int(row["road"]):
                print(f"  {row['road']:>5} road columns of {row['name']}, {row['columns']} in all")
        for row in rows["piece"]:
            print("  piece", " ".join(f"{name}={value}" for name, value in row.items()))
            found = signature(row)
            if row["guess"] == "road" and found:
                repeats[found].append(seed)
    print("Signatures of road pieces:" if repeats else "No road piece has a steady edge")
    for found, seeds in sorted(repeats.items(), key=lambda row: (-len(set(row[1])), -len(row[1]), row[0])):
        print(f"  {len(seeds)} pieces at {len(set(seeds))} arrivals: {found}")
    code = 1 if "failed" in strict else 2 if missing or "incomplete" in strict else 0
    print("ARRIVAL EDGES:", ("MEASURED. No street is approved by this", "FAILED", "INCOMPLETE")[code])
    return code


def main(argv):
    if argv == ["prepare"]:
        TARGET.mkdir(parents=True)
        for source, change in ((arrival_why.SOURCE, arrival_road.derived), (SHAPE, derived)):
            (TARGET / source.name).write_text(change(source.read_text(encoding="utf8")), encoding="utf8", newline="\n")
        return 0
    if len(argv) > 2 and argv[0] == "report":
        return report(Path(argv[1]), argv[2:])
    raise SystemExit(__doc__)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
