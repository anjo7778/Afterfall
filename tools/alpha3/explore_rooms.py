"""The saves mode of explore_interiors.py with two corrections. Read-only, a diagnosis, nothing is waived.

1. A neighbour in a chunk that is not complete in both copies says nothing there, and must not count as unchanged. Two panes at
   x 3120 stand at such an edge. Here the state of that chunk in the earlier copy is shown. If it was unfinished, the pane adapted to
   land that was generated later, and its side must fit the block that stands there now.
2. Material near a fluid counts only against a room if it does not belong to a structure of Minecraft. Each block that is seen
   from the fluid is looked up in the saved boxes of all structure pieces.

Fluids, seen up to 64 blocks in six directions:
INSIDE     other building material above and below, or in four directions. Possible flooding
BETWEEN    other building material in fewer directions, a box of a mod's structure, or no end in some direction
STRUCTURE  in or beside a saved piece of a Minecraft structure, and no other building material
CAVE       only land in all six directions

Usage: explore_rooms.py ROOT, after alpha3-explore-places.sh in the same job. Requires nbtlib 2.0.4.
Exit 1 a place may be damage, 2 something is open or missing, 0 everything is decided and harmless.
"""
from collections import Counter
from pathlib import Path
import sys

import entity_life
import explore_check
import explore_far_check
import explore_interiors
import explore_places
from explore_interiors import OPEN_SPACE, SIDES, beside, chunk, material
from explore_places import name
from explore_triage import STEPS
import save_check

REACH = 64
NOTHING = "no section"
STATES = "INSIDE", "BETWEEN", "STRUCTURE", "CAVE"


def owners(pos, structures):
    return {kind for kind, box in structures if all(box[i] <= pos[i] <= box[i + 3] for i in range(3))}


def judge_fluid(pos, look, structures):
    """Return the verdict, the evidence and the building material that was seen."""
    hits, foreign, owned, text = 0, {}, {}, []
    for side in SIDES:
        at = pos
        for _ in range(REACH):
            at = beside(at, side)
            if (block := name(look(at))) in OPEN_SPACE or block == NOTHING:
                continue
            hits += 1
            own = {kind for kind in owners(at, structures) if kind.startswith("minecraft:")}
            if material(block):
                (owned if own and block.startswith("minecraft:") else foreign)[side] = block
            text.append(f"{side} {block}" + (f" of {min(own)}" if own else ""))
            break
        else:
            text.append(f"{side} no end")
    boxes = owners(pos, structures)
    text = ", ".join(text) + f"; in {sorted(boxes) or 'no structure'}"
    if {"up", "down"} <= foreign.keys() or len(foreign) >= 4:
        verdict = "INSIDE"
    elif foreign or any(not kind.startswith("minecraft:") for kind in boxes):
        verdict = "BETWEEN"
    elif owned or boxes:
        verdict = "STRUCTURE"
    else:
        verdict = "CAVE" if hits == len(SIDES) else "BETWEEN"
    return verdict, text, set(foreign.values())


def judge_connection(pos, before, after, looks, complete, early):
    """looks and complete hold both copies. early names the state of a chunk that the earlier copy holds unfinished."""
    props = dict(value.split("=") for value in entity_life.state(after)[1])
    notes = []
    for side in explore_interiors.sides(before, after):
        other = beside(pos, side)
        a, b = (name(look(other)) for look in looks)
        if all(chunk(other) in chunks for chunks in complete):
            if a != b and not {a, b} <= OPEN_SPACE | {NOTHING}:
                return "LOOK", f"its neighbour {side} changed from {a} to {b}"
        elif chunk(other) not in complete[1]:
            return "OPEN", f"its neighbour {side} is in chunk {chunk(other)}, which is not complete in the later copy"
        elif props.get(side) not in (None, "false", "none") and b in OPEN_SPACE | {NOTHING}:
            return "OPEN", f"it points {side}, but {b} is there"
        else:
            notes.append(f"{side} is new land: chunk {chunk(other)} was {early(chunk(other))}, now {b} is there")
    return "ADAPTED", "; ".join(notes)


def report_fluids(places):
    """places maps a position to (verdict, evidence, material, change). One line for each pool, and each place that is not decided."""
    for pool in explore_interiors.pools(places):
        rows = [places[pos] for pos in pool]
        low, high = ([limit(pos[axis] for pos in pool) for axis in range(3)] for limit in (min, max))
        found = Counter(row[0] for row in rows)
        print(f"  POOL of {len(pool)}, {tuple(low)} to {tuple(high)}: " + ", ".join(f"{found[state]} {state}" for state in STATES if found[state])
              + f"; other material: {', '.join(sorted(set().union(*(row[2] for row in rows)))) or 'none'}")
        print(f"    for example {pool[0]}: {rows[0][3]}; {rows[0][1]}")
        for pos, (verdict, text, _, change) in zip(pool, rows):
            if verdict in ("INSIDE", "BETWEEN"):
                print(f"    {verdict} {pos}: {change}; {text}")


def judge(root):
    total, problems, seen = Counter(), [], Counter()
    keys = set().union(*map(explore_check.area, {0, *(east for trip in explore_far_check.TRIPS.values() for east in trip)}))
    for step in STEPS:
        copies = [root / "copies" / str(number) for number in step]
        if not all((copy / "level.dat").is_file() for copy in copies):
            problems.append(f"Copy {step[0]} to {step[1]}: one of them does not exist")
            continue
        complete = [save_check.full_chunks(copy) for copy in copies]
        looks = [explore_places.finder(chunks) for chunks in complete]
        unfinished = {key: raw for key, raw in save_check.records(copies[0] / "region") if key not in complete[0]}

        def early(key, rest=unfinished):
            return f"unfinished, {save_check.parse(rest[key])['Status']}" if key in rest else "not there yet"

        chains, problem = explore_places.read_trace(root, step[1])
        if problem:
            problems.append(f"Copy {step[0]} to {step[1]}: the history is {problem}")
        structures = explore_interiors.pieces(copies[1])
        seen.update(kind for kind, _ in structures)
        print(f"--- Rooms, copy {step[0]} to {step[1]}")
        fluids = {}
        for pos, before, after, _ in explore_places.changed(*complete, keys):
            verdict, why = explore_places.judge_place(pos, before, after, chains.get(pos, []), looks[0])
            if verdict == "NATURAL":
                continue
            kind, change = explore_interiors.kind_of(before, after), f"{before} to {after}"
            if kind == "bubble":
                result, text = explore_interiors.judge_bubble(pos, after, *looks)
            elif verdict == "UNRESOLVED":
                result, text = "OPEN", why
            elif kind == "connection":
                result, text = judge_connection(pos, before, after, looks, complete, early)
            elif kind == "fluid":
                result, text, other = judge_fluid(pos, looks[0], structures)
                fluids[pos] = result, text, other, change
            else:
                result, text = ("PLANT" if kind == "plant" else "LOOK"), why
            total[result] += 1
            if kind != "fluid" and text or result == "OPEN":
                print(f"  {result} {pos}: {change}; {text}")
        report_fluids(fluids)
    print("Structure pieces in the saves, both steps together:", dict(seen.most_common(15)) or "none")
    print("Places by verdict", dict(total))
    return explore_interiors.finish(total["LOOK"] + total["INSIDE"], total["OPEN"] + total["BETWEEN"], problems,
                                    sum(total[key] for key in ("ADAPTED", "PLANT", "MAGMA", "CAVE", "STRUCTURE")))


if __name__ == "__main__":
    raise SystemExit(judge(Path(sys.argv[1])))
