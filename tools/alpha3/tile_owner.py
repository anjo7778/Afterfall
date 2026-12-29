"""City or mine? A second reading of structure_trace.py for boxes that reach from the bottom of the world to its top. Read-only.

ZCT saves its city as zct_cities:city_tile pieces from y -64 to 319. Every place below the city lies in one, so such a box names no owner.
structure_trace.py gave all material in it to the city, also mines. Its verdict and exit stay as they are. Here a full-height box counts for
nothing. What counts is the block itself, the exact boxes of mines, and whether a building block was there before.

log FILE    The kept job log of alpha3-city-street.sh. No game, no save. Each filled place, by what the log proves:
            CITY       a block of a mod is in sight
            IN MINE    the place lies in a saved mine piece, and every building block in sight is one that this kind of mine uses
            MINE WOOD  the same blocks, but the place lies beside the mine's boxes. A hint, only a save can prove the owner
            OTHER      other Minecraft building blocks, or another box
            GAP        a direction ends at a chunk that is not complete
            LAND       no building block in sight
saves ROOT  For the next job that is due anyway, after its own checks. structure_trace.py saves with its rules for the exact places
            of a mine's blocks, but without full-height boxes. Each mine block in sight is printed with its piece. Requires nbtlib 2.0.4.

Exit 1 a building block was lost, or a possibly flooded room is not a mine, 2 something is open, 0 neither. No exit is a release.
"""
import argparse
import ast
from collections import Counter
from pathlib import Path
import re
from unittest import mock

from explore_interiors import SIDES
from explore_places import name
from explore_triage import PREFIX
import structure_trace
from structure_trace import BOTTOM, IN_MINE, NOTHING, SEEN, TOP, WOOD

LINE = re.compile(r"  (INSIDE|BETWEEN|STRUCTURE|UNKNOWN|OPEN|LOST|ALTERED|LOOK|LAND|SIDES) \((-?\d+), (-?\d+), (-?\d+)\): (.+?) to (.+?); (.*); history (.*)$")
VIEW = re.compile(r"(?:^|; )(north .+); in ([^;]+)$")
HEIGHT = re.compile(r"  (\S+): y (-?\d+) to (-?\d+)$")
SUM = "Places by verdict "
BLOCKS = re.compile(r"BUILDING BLOCKS in .+ (\d+) lost, (\d+) altered, ")
LISTED = "INSIDE", "BETWEEN", "STRUCTURE", "UNKNOWN", "OPEN", "LOST", "ALTERED", "LOOK"
VINES = {"minecraft:cave_vines", "minecraft:cave_vines_plant"}, {"minecraft:kelp", "minecraft:kelp_plant"}
KNOWN_RULE, KNOWN_PIECES, KNOWN_FILLED = structure_trace.step_rule, structure_trace.read_pieces, structure_trace.judge_filled


def step_rule(before, after, cause):
    """GrowingPlantHeadBlock and GrowingPlantBodyBlock: a stem becomes a tip when the part next to it ends, and a tip a stem."""
    code = cause.split(">")[0]
    if (code.startswith("silent after ") or code == "LevelChunk.postProcessGeneration") and {name(before), name(after)} in VINES:
        return "plant adapted to its other part"
    return KNOWN_RULE(before, after, cause)


def cause(before, after, history):
    chain = [] if history == "none" else [tuple(part.split(" by ", 1)) for part in history.split(" | ")]
    with mock.patch.object(structure_trace, "step_rule", step_rule):
        return structure_trace.cause(before, after, chain)


def fits(before, after):
    """An act that the game does not announce, so the recorder cannot see it. It fits, but it is not proven."""
    a, b = name(before), name(after)
    if a == "minecraft:grass_block" and b == "minecraft:dirt":
        return "a sheep that ate the grass"
    if a == b and a in VINES[0] and "berries=true" in before and "berries=false" in after:
        return "a fox or player that picked the berries"
    return "none known"


def classify(view, boxes, full):
    """Return the class and the building blocks in sight. boxes are all structures around the place, full those that say nothing."""
    seen = [match.groups() for part in view.replace(NOTHING, "no end").split(", ") if (match := SEEN.match(part))]
    if len(seen) != len(SIDES):
        return "NOT READ", set()
    built = {block for block, own in seen if own}
    if any(not block.startswith("minecraft:") for block in built):
        return "CITY", built
    mines, rest = boxes & WOOD.keys(), boxes - full - WOOD.keys()
    if any(not box.startswith("minecraft:") for box in rest) or built and rest:
        return "OTHER", built
    woods = {WOOD[box] for box in mines} or set(WOOD.values())
    if any(built <= IN_MINE | {f"{wood}_{part}" for part in ("planks", "fence", "log")} for wood in woods):
        if mines:
            return "IN MINE", built
        if built:
            return "MINE WOOD", built
        return "GAP" if NOTHING in view else "LAND", built
    return "OTHER", built


def judge_log(text):
    lines = [PREFIX.sub("", line) for line in text.splitlines()]
    rows = [(match[1], tuple(map(int, match.groups()[1:4])), *match.groups()[4:]) for line in lines if (match := LINE.match(line))]
    heights = {match[1]: (int(match[2]), int(match[3])) for line in lines if (match := HEIGHT.match(line))}
    sums = [line for line in lines if line.startswith(SUM)]
    lost = [tuple(map(int, match.groups())) for line in lines if (match := BLOCKS.match(line))]
    problems = [] if len(sums) == len(lost) == 1 else [f"Expected one report of structure_trace.py saves, found {len(sums)} and {len(lost)}"]
    total = Counter(ast.literal_eval(sums[0][len(SUM):])) if len(sums) == 1 else Counter()
    listed = Counter(row[0] for row in rows)
    if any(listed[key] != total[key] for key in LISTED):
        problems.append(f"The report lists {dict(listed)}, but its sum says {dict(total)}")
    full = {kind for kind, (low, high) in heights.items() if not kind.startswith("minecraft:") and low <= BOTTOM and high >= TOP - 1}
    print("Boxes from the bottom to the top of the world, which name no owner:", ", ".join(sorted(full)) or "none")

    groups, open_causes, unproven = {}, 0, 0
    for verdict, pos, before, after, text, history in rows:
        if verdict in ("INSIDE", "BETWEEN", "STRUCTURE", "UNKNOWN"):
            view = VIEW.search(text)
            kind, built = classify(view[1], set(view[2].split(", ")) - {"no structure"}, full) if view else ("NOT READ", set())
            groups.setdefault((verdict, kind), []).append((pos, before, after, text, built))
        if text.startswith("cause open") or verdict == "OPEN" and name(after) == "minecraft:bubble_column":
            unproven += 1
            proven, problem = cause(before, after, history)
            open_causes += proven is None
            print(f"  CAUSE {pos}: {before} to {after}, building block before: {'yes' if structure_trace.material(before) else 'no'}; "
                  + (proven or f"open, {problem}. Fits: {fits(before, after)}") + f"; history {history}")
        if verdict in ("LOST", "ALTERED", "LOOK", "OPEN"):
            print(f"  {verdict} {pos}: {before} to {after}; {text}; history {history}")
    if unproven != total["cause open"]:
        problems.append(f"The report lists {unproven} open causes, but its sum says {total['cause open']}")
    for (verdict, kind), places in sorted(groups.items()):
        blocks = Counter(block for *_, built in places for block in built)
        print(f"{kind}, {verdict} in the strict report: {len(places)}, y {min(row[0][1] for row in places)} to {max(row[0][1] for row in places)}, "
              f"building blocks in sight {dict(blocks.most_common()) or 'none'}")
        for pos, before, after, text, _ in places if verdict == "INSIDE" or kind not in ("LAND", "IN MINE") else ():
            print(f"    {pos}: {before} to {after}; {text}")
    for problem in problems:
        print("MISSING", problem)
    found = Counter()
    for (_, kind), places in groups.items():
        found[kind] += len(places)
    gone = lost[0] if len(lost) == 1 else ("?", "?")
    print(f"TILE OWNERS: {dict(found)}. Building blocks lost {gone[0]}, altered {gone[1]}. Open causes {open_causes}")
    print("DIAGNOSIS ONLY. The strict exits stay as they are. RELEASE: BLOCKED")
    rooms = any(verdict == "INSIDE" and kind not in ("IN MINE", "MINE WOOD", "LAND") for verdict, kind in groups)
    if total["LOST"] or total["LOOK"] or rooms:
        return 1
    return 2 if problems or open_causes or total["ALTERED"] or total["OPEN"] or found.keys() - {"LAND", "IN MINE"} else 0


# The saves

def read_pieces(world, keys):
    found, lost_starts = KNOWN_PIECES(world, keys)
    kept = [row for row in found if row[0].startswith("minecraft:") or row[2][1] > BOTTOM or row[2][4] < TOP - 1]
    print(f"Left out {len(found) - len(kept)} pieces from the bottom to the top of the world:",
          dict(Counter(row[0] for row in set(found) - set(kept))) or "none")
    return kept, lost_starts


def judge_filled(pos, look, pieces):
    """The same verdict, with the piece that proves each mine block."""
    result, text = KNOWN_FILLED(pos, look, pieces)
    for side in SIDES:
        block, at = structure_trace.ray(pos, side, look)
        for start, piece, box in pieces:
            if start in WOOD and structure_trace.mine(at, block, piece, box, WOOD[start]):
                text += f"; {block} at {at} belongs to {piece} {box}"
                break
    return result, text


def judge_saves(root):
    print("=== TILE OWNERS. The verdict of structure_trace.py saves stays as it is")
    with mock.patch.multiple(structure_trace, read_pieces=read_pieces, judge_filled=judge_filled, step_rule=step_rule):
        return structure_trace.judge_saves(root)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("log").add_argument("path", type=Path)
    commands.add_parser("saves").add_argument("path", type=Path)
    args = parser.parse_args(argv)
    return judge_log(args.path.read_text(encoding="utf-8-sig", errors="replace")) if args.command == "log" else judge_saves(args.path)


if __name__ == "__main__":
    raise SystemExit(main())
