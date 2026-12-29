"""Was a finished structure damaged, and whose was it? Read-only. No earlier verdict changes and nothing is waived.

Each changed place counts by what the block was BEFORE:
LOST     a building block is gone or was replaced. Damage
ALTERED  the same building block with other values. Open. If only its sides changed, its neighbours decide
FILLED   there was air, a plant or fluid. No structure block changed, but a room could be flooded, see below
LAND     there was land, such as ore or gravel

log FILE    The kept job log of alpha3-city-night.sh. No game, no save. Counts the above, and groups the INSIDE and BETWEEN places of
            explore_rooms.py by the material that was seen. A log cannot prove an owner.
saves ROOT  A stopped game directory with copies 1 and 2. Requires nbtlib 2.0.4. Also names the owner of each building block:
            a mod        its own block, or a block in a saved structure of a mod
            a mine       only where Minecraft's code puts exactly this block, see mine(). explore_rooms.py looked only inside the saved
                         boxes, but the floor lies one block below its box, and log pillars reach further down
            a structure  a Minecraft block in a saved box of another Minecraft structure
            unknown      anything else. Never counted as a mine
  A filled place is then
  INSIDE     material that no Minecraft structure owns above and below, or in four directions. Possible flooding
  BETWEEN    such material in fewer directions, or the place lies in a structure of a mod
  STRUCTURE  only material of Minecraft structures, or the place lies in one
  LAND       no building material in any of the six directions
  UNKNOWN    as LAND, but a direction ends at a chunk that is not complete

Exit 1 damage or possible flooding, 2 something is open or missing, 0 neither. No exit is a release.
"""
import argparse
from collections import Counter
from functools import lru_cache
from pathlib import Path
import re
from unittest import mock

import explore_check
import explore_interiors
import explore_places
import explore_rooms
from explore_interiors import AREA, OPEN_SPACE, PLACE, SIDES, TOTAL, beside, sides
from explore_places import name, names
from explore_triage import FLUIDS, PREFIX
import save_check

STEPS = (1, 2), (2, 3), (3, 4)  # Of the job whose log is read.
REACH = 64
BOTTOM, TOP = -64, 320
NOTHING = "no section"
ROOM = re.compile(r"    (INSIDE|BETWEEN) \((-?\d+), (-?\d+), (-?\d+)\): ([^;]+); (.+); in (.+)$")
SEEN = re.compile(r"(?:north|south|west|east|up|down) (no end|\S+?)(?: of (\S+))?$")
WOOD = {"minecraft:mineshaft": "minecraft:oak", "minecraft:mineshaft_mesa": "minecraft:dark_oak"}
CORRIDOR, CROSSING = "minecraft:mscorridor", "minecraft:mscrossing"
IN_MINE = names("rail cobweb spawner chain wall_torch")
AZALEAS = names("azalea flowering_azalea")
KNOWN_RULE = explore_places.step_rule
material = lru_cache(maxsize=None)(explore_interiors.material)


def effect(before, after):
    if material(before):
        return "LOST" if name(before) != name(after) else "SIDES" if sides(before, after) else "ALTERED"
    return "FILLED" if name(before) in OPEN_SPACE else "LAND"


def step_rule(before, after, cause):
    """Two more acts of the game, found in the first night. The submitted check does not know them, and its verdict stays."""
    code, a, b = cause.split(">")[0], name(before), name(after)
    if code == "RedStoneOreBlock.interact" and a == b and "lit=false" in before and "lit=true" in after:
        return "ore lit by a step"
    if code == "FlowingFluid.spreadTo" and a in AZALEAS and b in FLUIDS:
        return "plant washed away"
    return KNOWN_RULE(before, after, cause)


def cause(before, after, chain):
    """The proven acts from the first block to the last, or None and the reason."""
    with mock.patch.object(explore_places, "step_rule", step_rule):
        rules, problem = explore_places.follow(before, after, chain)
    return ", ".join(dict.fromkeys(rules)) if rules else None, problem


# The kept log

def read_log(text):
    """Return the listed places, the listed rooms, and what is missing."""
    places, rooms, problems, step, since, found = [], [], [], None, Counter(), set()
    for line in (PREFIX.sub("", line) for line in text.splitlines()):
        if match := AREA.match(line):
            step = int(match[1]), int(match[2])
            found.add(step)
        elif step and (match := PLACE.match(line)):
            since[match[1]] += 1
            places.append((step, match[1], tuple(map(int, match.groups()[1:4])), *match.groups()[4:]))
        elif match := TOTAL.match(line):
            if (since["BUILDING"], since["UNRESOLVED"]) != (int(match[1]), int(match[2])):
                problems.append(f"The log lists {dict(since)}, but its sum says {match[1]} and {match[2]}")
            step, since = None, Counter()
        elif match := ROOM.match(line):
            rooms.append((match[1], tuple(map(int, match.groups()[1:4])), match[5], match[6], match[7]))
    if found != set(STEPS) or step:
        problems.append(f"Expected complete lists for the copies {STEPS}, found {sorted(found)}")
    return places, rooms, problems


def group(text, box):
    """What a room line proves. Material after 'of' lies in a box of a Minecraft structure."""
    seen = [match.groups() for part in text.split(", ") if (match := SEEN.match(part))]
    if len(seen) != len(SIDES):
        return "NOT READ", set()
    other = {block for block, own in seen if not own and block != "no end" and material(block)}
    wood = IN_MINE | {f"{kind}_{part}" for kind in WOOD.values() for part in ("planks", "fence", "log")}
    if not other:
        return ("NO MATERIAL" if box == "no structure" else "IN A BOX"), other
    return "MINE WOOD" if other <= wood else "OTHER MATERIAL", other


def judge_log(text):
    places, rooms, problems = read_log(text)
    total, open_places = Counter(), 0
    for step, verdict, pos, before, after, note, history in places:
        kind = effect(before, after)
        total[kind] += 1
        if verdict == "UNRESOLVED" and explore_interiors.kind_of(before, after) != "bubble":  # Magma was proven from the saves.
            chain = [] if history == "none" else [tuple(part.split(" by ", 1)) for part in history.split(" | ")]
            proven, problem = cause(before, after, chain)
            open_places += not proven
            print(f"  CAUSE {pos}, copy {step[0]} to {step[1]}: {before} to {after}: {proven or 'open, ' + problem}")
        if kind in ("LOST", "ALTERED"):
            print(f"  {kind} {pos}, copy {step[0]} to {step[1]}: {before} to {after}; {note}; history {history}")
    groups = {}
    for verdict, pos, change, text, box in rooms:
        kind, other = group(text, box)
        groups.setdefault((verdict, kind), []).append((pos, change, text, box, other))
    for (verdict, kind), rows in sorted(groups.items()):
        print(f"ROOMS {verdict}, {kind}: {len(rows)}, y {min(row[0][1] for row in rows)} to {max(row[0][1] for row in rows)}, material "
              f"{', '.join(sorted(set().union(*(row[4] for row in rows)))) or 'none'}")
        for pos, change, text, box, _ in rows if kind != "NO MATERIAL" else ():
            print(f"    {pos}: {change}; {text}; in {box}")
    if not rooms:
        problems.append("The log lists no places of explore_rooms.py")
    for problem in problems:
        print("MISSING", problem)
    print("Listed places by the block before", dict(total))
    print(f"BUILDING BLOCKS in the log: {total['LOST']} lost, {total['ALTERED']} altered, {total['SIDES']} changed only their sides. "
          "Places that the run called natural held land, plants, fluid or air before, by its rules")
    print("OWNERS OPEN. MINE WOOD is only a hint, the saves must prove it. RELEASE: BLOCKED")
    return 1 if total["LOST"] else 2 if total["ALTERED"] or open_places or problems or any(kind != "NO MATERIAL" for _, kind in groups) else 0


# The saves

def within(pos, box):
    return all(box[i] <= pos[i] <= box[i + 3] for i in range(3))


def mine(pos, block, piece, box, wood):
    """MineshaftPieces of Minecraft 1.21.1. Pillars and chains stand only at the edges of a corridor, two blocks from either end."""
    (x, y, z), (x0, y0, z0, x1, y1, z1) = pos, box
    if not (x0 <= x <= x1 and z0 <= z <= z1):
        return False
    if y0 <= y <= y1:
        return block in IN_MINE or block in (f"{wood}_planks", f"{wood}_fence")
    if y == y0 - 1:
        return piece in (CORRIDOR, CROSSING) and block == f"{wood}_planks"
    if piece != CORRIDOR:
        return False
    across, along = ((x, x0, x1), (z, z0, z1)) if x1 - x0 == 2 else ((z, z0, z1), (x, x0, x1))
    if across[0] not in across[1:] or along[0] not in (along[1] + 2, along[2] - 2):
        return False
    return block == f"{wood}_log" and y0 - 21 <= y <= y0 - 2 or block == "minecraft:chain" and y1 < y <= y0 + 49


def owner(pos, block, pieces):
    """Who placed this block: a mod, a Minecraft structure, or None."""
    if not block.startswith("minecraft:"):
        return block.partition(":")[0]
    for start, _, box in pieces:
        if not start.startswith("minecraft:") and within(pos, box):
            return start
    for start, piece, box in pieces:
        if start in WOOD:
            if mine(pos, block, piece, box, WOOD[start]):
                return start
        elif start.startswith("minecraft:") and within(pos, box):
            return start
    return None


def position(value):
    """The two signed halves of a saved chunk position."""
    return tuple((int(value) >> shift & 0xFFFFFFFF ^ 0x80000000) - 0x80000000 for shift in (0, 32))


def read_pieces(world, keys):
    """All saved structure pieces, and the starts that chunks in keys refer to but that the save does not hold."""
    found, starts, wanted = set(), set(), set()
    for key, raw in save_check.records(world / "region"):
        if b"Children" not in raw and key not in keys:
            continue
        saved = save_check.parse(raw).get("structures", {})
        for start in saved.get("starts", {}).values():
            for piece in start.get("Children", []):
                starts.add((str(start["id"]), key))
                if len(box := tuple(map(int, piece.get("BB", [])))) == 6:
                    found.add((str(start["id"]), str(piece["id"]), box))
        if key in keys:
            wanted |= {(str(kind), position(value)) for kind, values in saved.get("References", {}).items() for value in values}
    return sorted(found), sorted(wanted - starts)


def ray(pos, side, look):
    """The first block that is not open space, as (block, place)."""
    at = pos
    for _ in range(REACH):
        at = beside(at, side)
        if not BOTTOM <= at[1] < TOP:
            break
        if (block := name(look(at))) not in OPEN_SPACE:
            return block, at
    return "no end", at


def judge_filled(pos, look, pieces):
    other, own, text, gap = {}, set(), [], False
    for side in SIDES:
        block, at = ray(pos, side, look)
        gap |= block == NOTHING
        if block in (NOTHING, "no end") or not material(block):
            text.append(f"{side} {block}")
            continue
        who = owner(at, block, pieces)
        if who and who.startswith("minecraft:"):
            own.add(who)
        else:
            other[side] = who
        text.append(f"{side} {block} of {who or 'unknown'}")
    boxes = {start for start, _, box in pieces if within(pos, box)}
    text = ", ".join(text) + f"; in {', '.join(sorted(boxes)) or 'no structure'}"
    if {"up", "down"} <= other.keys() or len(other) >= 4:
        return "INSIDE", text
    if other or any(not start.startswith("minecraft:") for start in boxes):
        return "BETWEEN", text
    return "STRUCTURE" if own or boxes else "UNKNOWN" if gap else "LAND", text


def census(chunks, keys):
    """The building blocks of finished chunks by namespace, so that a count of zero lost blocks has a size."""
    found = Counter()
    for key in keys:
        for section in save_check.decode(save_check.parse(chunks[key])).values():
            found.update(block.partition(":")[0] for block in map(section, range(4096)) if material(block))
    return found


def judge_saves(root, step=(1, 2)):
    copies = [root / "copies" / str(number) for number in step]
    if not all((copy / "level.dat").is_file() for copy in copies):
        print(f"MISSING The copies {step} do not both exist")
        return 2
    total, problems, keys = Counter(), [], explore_check.area(0)
    complete = [save_check.full_chunks(copy) for copy in copies]
    looks = [explore_places.finder(chunks) for chunks in complete]
    unfinished = {key: raw for key, raw in save_check.records(copies[0] / "region") if key not in complete[0]}
    keys = keys & complete[0].keys() & complete[1].keys()
    if keys != explore_check.area(0):
        problems.append(f"Only {len(keys)} chunks of the site are complete in both copies")

    def early(key):
        return f"unfinished, {save_check.parse(unfinished[key])['Status']}" if key in unfinished else "not there yet"

    chains, problem = explore_places.read_trace(root, step[1])
    if problem:
        problems.append(f"The history is {problem}")
    pieces, lost_starts = read_pieces(copies[1], keys)
    print("Structure pieces in the save", dict(Counter(start for start, _, _ in pieces)) or "none")
    for kind in sorted({start for start, _, _ in pieces if not start.startswith("minecraft:")}):  # A whole city in one box would own all caves below.
        boxes = [box for start, _, box in pieces if start == kind]
        print(f"  {kind}: y {min(box[1] for box in boxes)} to {max(box[4] for box in boxes)}")
    for kind, at in lost_starts:
        problems.append(f"The site refers to a {kind} that starts in chunk {at}, but the save does not hold it. Its blocks count as unknown")
    blocks = census(complete[0], keys)
    for pos, before, after, _ in explore_places.changed(*complete, keys):
        kind, chain = effect(before, after), chains.get(pos, [])
        verdict, _ = explore_places.judge_place(pos, before, after, chain, looks[0])
        if verdict == "NATURAL":
            total[f"{kind}, natural and far from any building"] += 1
            if kind in ("FILLED", "LAND"):
                continue
        proven, why = cause(before, after, chain)
        text = proven or f"cause open, {why}"
        if explore_interiors.kind_of(before, after) == "bubble":
            result, text = explore_interiors.judge_bubble(pos, after, *looks)
            result, proven = ("LAND", text) if result == "MAGMA" else ("OPEN", None)
        elif kind == "SIDES":
            result, note = explore_rooms.judge_connection(pos, before, after, looks, complete, early)
            result = "SIDES" if result == "ADAPTED" else result  # LOOK if a neighbour changed, else OPEN.
            text += f"; {note}"
        elif kind == "FILLED":
            result, note = judge_filled(pos, looks[0], pieces)
            text += f"; {note}"
        else:
            result = kind
            text += f"; owner {owner(pos, name(before), pieces) or 'unknown'}" if kind in ("LOST", "ALTERED") else ""
        total[result] += 1
        total["cause open"] += proven is None
        if result not in ("SIDES", "LAND") or proven is None:
            print(f"  {result} {pos}: {before} to {after}; {text}; history "
                  + (" | ".join(f"{state} by {code}" for state, code in chain) or "none"))
    for problem in problems:
        print("MISSING", problem)
    print("Places by verdict", dict(total))
    print(f"BUILDING BLOCKS in {len(keys)} finished chunks of the site, copy {step[0]} to {step[1]}: {blocks.total()} before {dict(blocks.most_common(6))}, "
          f"{total['LOST']} lost, {total['ALTERED']} altered, {total['SIDES']} changed only their sides. {total['INSIDE']} places may be a flooded room")
    print("RELEASE: BLOCKED. The strict checks keep their own verdicts")
    if total["LOST"] or total["LOOK"] or total["INSIDE"]:
        return 1
    return 2 if problems or any(total[key] for key in ("ALTERED", "BETWEEN", "UNKNOWN", "OPEN", "cause open")) else 0


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("log").add_argument("path", type=Path)
    commands.add_parser("saves").add_argument("path", type=Path)
    args = parser.parse_args(argv)
    return judge_log(args.path.read_text(encoding="utf-8-sig", errors="replace")) if args.command == "log" else judge_saves(args.path)


if __name__ == "__main__":
    raise SystemExit(main())
