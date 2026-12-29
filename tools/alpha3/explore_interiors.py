"""Does the fluid of an exploration run reach rooms, or only caves near some material? Also checks connections and bubble columns.

Works on the places that explore_places.py did not call natural. A diagnosis only. No verdict changes and nothing is waived.

log FILE    The kept report or job log of explore_places.py. No game, no save. It decides:
            connections  A fence, pane, bar or wall changed only its sides. The run printed EVERY changed block within two blocks of
                         such a block, so a lost neighbour would be in the log. None there means that it adapted to blocks that
                         were there before
            fluids       Joined into pools. Without any building material nearby a pool is land. Mineshaft material is only a hint
            bubbles      The shape of the column. The log does not show what is below
saves ROOT  Decides the rest in a stopped game directory, for a run of alpha3-explore-places.sh. Requires nbtlib 2.0.4:
            fluids       INSIDE      building material above and below, or in four of the six directions
                         STRUCTURE   inside a saved piece of a Minecraft structure, and no material of a mod in any direction
                         OUTSIDE     only land in all six directions
                         BETWEEN     anything else
            connections  each neighbour in both copies
            bubbles      the magma block below in both copies

Exit 1 a place may be damage, 2 something is open or missing, 0 everything is decided and harmless. No exit is a release.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import entity_life
import explore_check
import explore_far_check
import explore_places
from explore_places import PLANTS, name, names
from explore_triage import AIR, AREAS, FLUIDS, PREFIX, STEPS

AREA = re.compile(r"--- Places, copy (\d) to (\d), (.+)$")
PLACE = re.compile(r"  (BUILDING|UNRESOLVED) \((-?\d+), (-?\d+), (-?\d+)\): (.+?) to (.+?); (.*); history (.*)$")
NEAR = re.compile(r"Near: ([^;]+)")
TOTAL = re.compile(r"PLACES: \d+ changed, \d+ natural, (\d+) at building material, (\d+) unresolved")
SIDES = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0), "up": (0, 1, 0), "down": (0, -1, 0)}
MARKED = "marked for finishing"
CUT = 6  # The log names at most six materials for a place.
JOIN = 2
REACH = 32
# Land that the list of explore_places.py does not know. Cobblestone is missing on purpose, buildings use it too.
MORE_LAND = names("infested_stone infested_deepslate raw_iron_block raw_copper_block sculk_sensor sculk_shrieker sculk_catalyst "
                  "amethyst_cluster large_amethyst_bud medium_amethyst_bud small_amethyst_bud lily_pad sweet_berry_bush bamboo cactus "
                  "pumpkin melon mycelium allium red_tulip orange_tulip white_tulip pink_tulip lily_of_the_valley rose_bush lilac peony")
MINESHAFT = names("oak_log oak_planks oak_fence dark_oak_log dark_oak_planks dark_oak_fence rail cobweb spawner chain wall_torch")
OPEN_SPACE = AIR | FLUIDS | PLANTS | {"minecraft:bubble_column"}


def material(state):
    return not explore_places.terrain(state) and name(state) not in MORE_LAND


def sides(before, after):
    """The directions that a change of connections depends on, or None if anything else changed."""
    (a, old), (b, new) = map(entity_life.state, (before, after))
    keys = {value.split("=")[0] for value in set(old) ^ set(new)}
    if a != b or not keys or not keys <= SIDES.keys():
        return None
    return sorted(SIDES.keys() - {"down"} if a.endswith("_wall") else keys)  # The post and height of a wall depend on all of them.


def kind_of(before, after):
    a, b = name(before), name(after)
    if sides(before, after):
        return "connection"
    if {a, b} <= AIR | FLUIDS:
        return "fluid"
    if a == "minecraft:water" and b == "minecraft:bubble_column":
        return "bubble"
    return "plant" if a in PLANTS and b in AIR | FLUIDS else "other"


def beside(pos, side):
    return tuple(value + step for value, step in zip(pos, SIDES[side]))


def chunk(pos):
    return pos[0] // 16, pos[2] // 16


def read_log(text):
    """Return the places by step, each as (verdict, before, after, note, history), and what is missing."""
    lines = [PREFIX.sub("", line) for line in text.splitlines()]
    starts = [i for i, line in enumerate(lines) if line.startswith("=== PLACES.")]
    found, areas, count, total, problems, step = {step: {} for step in STEPS}, set(), Counter(), None, [], None
    for line in lines[starts[-1]:] if starts else ():
        if match := AREA.match(line):
            step = int(match[1]), int(match[2])
            areas.add((step, match[3]))
        elif step and (match := PLACE.match(line)):
            found[step][tuple(map(int, match.groups()[1:4]))] = match[1], *match.groups()[4:]
            count[match[1]] += 1
        elif match := TOTAL.match(line):
            total = int(match[1]), int(match[2])
            break
        elif line.startswith("MISSING"):
            problems.append(f"The run itself reported: {line}")
    if areas != {(step, area) for step in STEPS for area in AREAS}:
        problems.append("Not all four areas are in the log")
    if total != (count["BUILDING"], count["UNRESOLVED"]):
        problems.append(f"The log lists {count['BUILDING']} and {count['UNRESOLVED']} places, but its sum says {total}")
    return found, problems


def pools(places):
    """Join places that are at most two blocks apart."""
    left, result = set(places), []
    while left:
        queue = [left.pop()]
        pool = set(queue)
        while queue:
            pos = queue.pop()
            near = {other for other in left if all(abs(a - b) <= JOIN for a, b in zip(pos, other))}
            left -= near
            pool |= near
            queue += near
        result.append(sorted(pool))
    return sorted(result, key=lambda pool: (-len(pool), pool))


def check_connections(rows, places, site):
    """Return the counts by verdict. places holds every listed change of this step."""
    found = Counter()
    for pos, (_, before, after, note, _) in rows:
        problem = None if MARKED in note else "the earlier copy had not marked it"
        for side in sides(before, after):
            other = beside(pos, side)
            change = places.get(other)
            if change and name(change[1]) != name(change[2]) and not {name(change[1]), name(change[2])} <= OPEN_SPACE:
                problem = f"its neighbour {side} changed from {change[1]} to {change[2]}"
                break
            if chunk(other) != chunk(pos) and chunk(other) not in site:
                problem = problem or f"its neighbour {side} is in a chunk that may not have been compared"
        verdict = "ADAPTED" if not problem else "LOOK" if problem.startswith("its neighbour") and "changed from" in problem else "OPEN"
        found[verdict] += 1
        old, new = (dict(value.split("=") for value in entity_life.state(state)[1]) for state in (before, after))
        found["with a side that ended"] += any(old[key] not in ("false", "none") and new[key] in ("false", "none") for key in old)
        if problem:
            print(f"  {verdict} {pos}: {before} to {after}; {problem}")
    print(f"  Connections: {found['ADAPTED']} adapted to blocks that did not change, {found['LOOK']} beside a changed block, {found['OPEN']} open, "
          f"{found['with a side that ended']} have a side that ended")
    return found


def check_pools(places):
    """places maps a position to (before, after, materials). Return the number of places by verdict."""
    found, floor = Counter(), min(box[1] for box in explore_check.BOXES)
    for pool in pools(places):
        near = set().union(*(places[pos][2] for pos in pool))
        built = {block for block in near if material(block)}
        cut = any(len(places[pos][2]) >= CUT for pos in pool)
        foreign = {block for block in built if not block.startswith("minecraft:")}
        if foreign or built - MINESHAFT:
            verdict = "LOOK"
        elif built or cut:
            verdict = "HINT"
        else:
            verdict = "LAND"
        found[verdict] += len(pool)
        low, high = ([limit(pos[axis] for pos in pool) for axis in range(3)] for limit in (min, max))
        changes = Counter(f"{name(places[pos][0])} to {name(places[pos][1])}" for pos in pool)
        print(f"  {verdict} pool of {len(pool)}, {tuple(low)} to {tuple(high)}, top {floor - high[1]} below the lowest known room floor: "
              + ", ".join(f"{count}x {text}" for text, count in changes.most_common()))
        print(f"    material: {', '.join(sorted(built)) or 'none'}{', and maybe more, the log names only six' if cut else ''}")
    return found


def check_bubbles(places):
    """places maps a position to (before, after). Return how many fit one column each, and how many do not."""
    found = Counter()
    fits = {pos for pos, (before, after) in places.items() if before == "minecraft:water[level=0]" and after == "minecraft:bubble_column[drag=true]"}
    found["LOOK"] = len(places) - len(fits)
    for x, y, z in sorted(fits):
        if (x, y - 1, z) not in fits:
            top = y
            while (x, top + 1, z) in fits:
                top += 1
            found["HINT"] += top - y + 1
            print(f"  HINT column at x {x}, z {z}, y {y} to {top}: water sources, pulls down. Needs a magma block at y {y - 1}, or an older column there")
    return found


def finish(look, open_places, problems, decided):
    for problem in problems:
        print("MISSING", problem)
    code = 1 if look else 2 if open_places or problems else 0
    print(f"INTERIORS: {decided} places decided and harmless, {look} may be damage, {open_places} open")
    print("DIAGNOSIS ONLY. The strict verdict stays as it is, and the release stays blocked")
    return code


def judge_log(text):
    found, problems = read_log(text)
    total, site = Counter(), explore_check.area(0)
    fluids, bubbles = {}, {}
    for step, places in found.items():
        print(f"--- Copy {step[0]} to {step[1]}")
        groups = {}
        for pos, row in sorted(places.items()):
            groups.setdefault(kind_of(row[1], row[2]), []).append((pos, row))
        connections = check_connections(groups.get("connection", []), places, site)
        total.update({verdict: connections[verdict] for verdict in ("ADAPTED", "LOOK", "OPEN")})
        for pos, (verdict, before, after, note, _) in groups.get("fluid", []):
            if verdict == "UNRESOLVED":  # Without a proven history its surroundings decide nothing.
                print(f"  OPEN {pos}: {before} to {after}; {note}")
                total["OPEN"] += 1
                continue
            near = NEAR.search(note)
            fluids[step, pos] = before, after, set(near[1].split(", ")) if near else set()
        for pos, (_, before, after, _, _) in groups.get("bubble", []):
            bubbles[step, pos] = before, after
        for pos, (verdict, before, after, note, _) in groups.get("plant", []):
            print(f"  {'PLANT' if verdict == 'BUILDING' else 'OPEN'} {pos}: {before} to {after}; {note}")
            total["PLANT" if verdict == "BUILDING" else "OPEN"] += 1
        for pos, (_, before, after, note, _) in groups.get("other", []):
            print(f"  LOOK {pos}: {before} to {after}; {note}")
            total["LOOK"] += 1
        total.update(check_pools({pos: row for (at, pos), row in fluids.items() if at == step}))
        total.update(check_bubbles({pos: row for (at, pos), row in bubbles.items() if at == step}))
    return finish(total["LOOK"], total["HINT"] + total["OPEN"], problems, total["ADAPTED"] + total["LAND"] + total["PLANT"])


def pieces(world):
    """The id and box of every structure piece in a save, also from chunks that are not finished."""
    import save_check

    found = []
    for _, raw in save_check.records(world / "region"):
        if b"Children" not in raw:
            continue
        for start in save_check.parse(raw).get("structures", {}).get("starts", {}).values():
            for piece in start.get("Children", []):
                if len(box := tuple(map(int, piece.get("BB", [])))) == 6:
                    found.append((str(start["id"]), box))
    return found


def rays(pos, look):
    """The first block that is not open space in each direction, or None."""
    found = {}
    for side in SIDES:
        at = pos
        found[side] = None
        for _ in range(REACH):
            at = beside(at, side)
            if name(state := look(at)) not in OPEN_SPACE | {"no section"}:
                found[side] = name(state)
                break
    return found


def judge_fluid(pos, look, structures):
    """Return the verdict and the evidence."""
    hits = rays(pos, look)
    built = {side for side, block in hits.items() if block and material(block)}
    inside = sorted({kind for kind, box in structures if all(box[i] <= pos[i] <= box[i + 3] for i in range(3))})
    text = ", ".join(f"{side} {block}" for side, block in hits.items()) + f"; structures {inside or 'none'}"
    own = all(hits[side].startswith("minecraft:") for side in built) and all(kind.startswith("minecraft:") for kind in inside)
    if inside and own:
        return "STRUCTURE", text
    if {"up", "down"} <= built or len(built) >= 4:
        return "INSIDE", text
    if not built and not inside and all(hits.values()):
        return "OUTSIDE", text
    return "BETWEEN", text


def judge_connection(pos, before, after, old, new):
    changed = [side for side in sides(before, after) if name(old(beside(pos, side))) != name(new(beside(pos, side)))
               and not {name(old(beside(pos, side))), name(new(beside(pos, side)))} <= OPEN_SPACE]
    return ("LOOK", f"neighbours changed: {', '.join(changed)}") if changed else ("ADAPTED", "all its neighbours stayed")


def judge_bubble(pos, after, old, new):
    """A column that pulls down needs magma below its lowest block, and nothing but the column in between."""
    x, y, z = pos
    while name(new((x, y, z))) == "minecraft:bubble_column":
        y -= 1
    base = name(old((x, y, z))), name(new((x, y, z)))
    fine = after == "minecraft:bubble_column[drag=true]" and base == ("minecraft:magma_block",) * 2
    return "MAGMA" if fine else "LOOK", f"below the column at y {y}: {base[0]}, later {base[1]}"


def judge_saves(root):
    import save_check

    total, problems, seen = Counter(), [], Counter()
    site = explore_check.area(0)
    land = set().union(*map(explore_check.area, {east for trip in explore_far_check.TRIPS.values() for east in trip})) - site
    for step in STEPS:
        copies = [root / "copies" / str(number) for number in step]
        if not all((copy / "level.dat").is_file() for copy in copies):
            problems.append(f"Copy {step[0]} to {step[1]}: one of them does not exist")
            continue
        chunks = [save_check.full_chunks(copy) for copy in copies]
        old, new = map(explore_places.finder, chunks)
        chains, problem = explore_places.read_trace(root, step[1])
        if problem:
            problems.append(f"Copy {step[0]} to {step[1]}: the history is {problem}")
        structures = pieces(copies[1])
        seen.update(kind for kind, _ in structures)
        print(f"--- Copy {step[0]} to {step[1]}")
        for pos, before, after, _ in explore_places.changed(*chunks, site | land):
            verdict, why = explore_places.judge_place(pos, before, after, chains.get(pos, []), old)
            if verdict == "NATURAL":
                continue
            kind = kind_of(before, after)
            if kind == "bubble":
                result, text = judge_bubble(pos, after, old, new)
            elif verdict == "UNRESOLVED":
                result, text = "OPEN", why
            elif kind == "connection":
                result, text = judge_connection(pos, before, after, old, new)
            elif kind == "fluid":
                result, text = judge_fluid(pos, old, structures)
            else:
                result, text = ("PLANT" if kind == "plant" else "LOOK"), why
            total[result] += 1
            if result != "ADAPTED":
                print(f"  {result} {pos}: {before} to {after}; {text}")
    print("Structure pieces in the saves, both steps together:", dict(seen.most_common(15)) or "none")
    print("Places by verdict", dict(total))
    return finish(total["LOOK"] + total["INSIDE"], total["OPEN"] + total["BETWEEN"], problems,
                  sum(total[key] for key in ("ADAPTED", "PLANT", "MAGMA", "OUTSIDE", "STRUCTURE")))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("log").add_argument("path", type=Path)
    commands.add_parser("saves").add_argument("path", type=Path)
    args = parser.parse_args(argv)
    if args.command == "log":
        return judge_log(args.path.read_text(encoding="utf-8-sig", errors="replace"))
    return judge_saves(args.path)


if __name__ == "__main__":
    raise SystemExit(main())
