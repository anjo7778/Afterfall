"""What do the paved surfaces near a natural arrival look like? Materials, shapes and cross sections as sums, no positions.

prepare                         Write build/arrivalRoad, the unchanged SeedPreflight.java plus the lines of RoadShape.java.
report ROOT SEED:EXIT [...]     The strict verdict of arrival_seed_check.py for each seed, then the sums. Read-only.

Exit 0 every seed is measured, 1 a run failed, 2 a record is missing. This is a measurement. It approves no street and names no candidate.
"""
from pathlib import Path
import re
import sys

import arrival_seed_check
import arrival_why

TARGET = arrival_why.REPO / "build/arrivalRoad/java/dev/afreach/SeedPreflight.java"
AFTER = """                    if (actual != null) {
                        for (var line : RoadShape.explain(new RoadLand(level), land, home.getX(), home.getY(), home.getZ())) {
                            LogUtils.getLogger().info("AF_ROAD {}", line);
                        }
                        stage = Stage.SEARCHING;
                    }
"""
KINDS = ("land", "roof", "small", "unsure", "narrow", "road", "wide")


def derived(text):
    if text.count(arrival_why.BEFORE) != 1:
        raise ValueError("SeedPreflight.java has changed. Review the added lines first")
    return text.replace(arrival_why.BEFORE, AFTER)


def measure(log):
    """Return the lines of one log by their first word, or None if they are not one complete record that adds up."""
    lines = [line.strip() for line in re.findall(r"AF_ROAD (.+)", log)]
    if not lines or lines[-1] != "done" or lines.count("done") != 1:
        return None
    rows = {name: [arrival_seed_check.fields(line) for line in lines if line.startswith(name + " ")]
            for name in ("sums", "structure", "material", "total", "section")}
    if len(rows["sums"]) != 1 or sum(map(len, rows.values())) != len(lines) - 1:
        return None
    sums = rows["sums"][0]
    columns = int(sums["columns"])
    for kind in KINDS:
        if sum(int(row[kind]) for row in rows["material"]) != int(sums[kind]):
            return None
    if not columns or sum(int(sums[kind]) for kind in KINDS) != columns or sum(int(row["columns"]) for row in rows["material"]) != columns:
        return None
    return rows


def reading(sums):
    if int(sums["ring_road"]):
        return (f"Road-shaped surface: {sums['ring_road']} columns 28 to 45 blocks away, {sums['ring_level']} near the player's height, "
                f"{sums['ring_shared']} in the same ZCT structure")
    if int(sums["road"]):
        return "Road-shaped surface only closer than 28 blocks"
    if any(int(sums[kind]) for kind in ("unsure", "narrow", "wide")):
        return "No road shape. There are other long paved surfaces, see their sections"
    return "No long paved surface at all. This looks like open country or only buildings"


def report(root, runs):
    strict, missing, sections = [], 0, []
    for run in runs:
        seed, code = map(int, run.split(":"))
        path = root / f"logs/seed-{seed}.log"
        log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
        kind = arrival_seed_check.judge(log, seed, code)[0]
        strict.append(kind)
        print(f"{seed} strict verdict {kind.upper()}")
        rows = measure(log)
        if rows is None:
            missing += 1
            print("  no complete record. Without a ZCT structure at the arrival, nothing is measured")
            continue
        sums = rows["sums"][0]
        print(f"  {reading(sums)}\n  the player stands on {sums['player_block']}, shape {sums['player_on']}")
        print("  shapes:", {name: int(sums[name]) for name in KINDS})
        for row in rows["structure"]:
            print(f"  structure {row['name']} in {row['chunks']} chunks")
        for row in rows["material"]:
            print(f"  {row['columns']:>5} {row['name']}", {name: int(row[name]) for name in KINDS if int(row[name])})
        for total in rows["total"]:
            print(f"  {total['kind']}: {total['runs']} cross sections, {total['different']} different")
            for row in rows["section"]:
                if row["kind"] == total["kind"]:
                    print(f"    {row['runs']:>4} x {'diagonal ' if row['slant'] == 'true' else ''}{row['bands']}")
        sections.append({row["bands"] for row in rows["section"] if row["kind"] == "road" and row["bands"] != "mixed"})
    if len(sections) > 1:
        print("Road sections listed at every measured arrival:", sorted(set.intersection(*sections)) or "none")
    code = 1 if "failed" in strict else 2 if missing or "incomplete" in strict else 0
    print("ARRIVAL ROADS:", ("MEASURED. No street is approved by this", "FAILED", "INCOMPLETE")[code])
    return code


def main(argv):
    if argv == ["prepare"]:
        TARGET.parent.mkdir(parents=True)
        TARGET.write_text(derived(arrival_why.SOURCE.read_text(encoding="utf8")), encoding="utf8", newline="\n")
        return 0
    if len(argv) > 2 and argv[0] == "report":
        return report(Path(argv[1]), argv[2:])
    raise SystemExit(__doc__)


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
