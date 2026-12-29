"""The corrected exploration check, plus evidence about what changed and why. The evidence never changes the result.

Run 52476645669 failed on changed contents of a container at (3260, 96, -1924) and left thousands of changed blocks unexplained.
explore_far_check.py judges first, unchanged, and its exit code is the exit code here. Then this file lists:
- each finished chunk's container whose stored items changed: block, items gained and lost, other fields, neighbours, items nearby
- each changed block of the site and the explored land, by kind and by the evidence for its cause:
  recorded   BlockChangeWatch.java saw the change, and its last state there is the one in the later copy
  waiting    the earlier copy already held a scheduled block or fluid tick for this place
  unfinished the earlier copy had marked this place for finishing once the chunk becomes active
  none       nothing is known

A cause is not harmless for being known. Nothing is waived here.

prepare                  Write the fixture of explore_far_check.py.
judge ROOT --exits A B C Read-only. Requires nbtlib 2.0.4.
"""
from collections import Counter, defaultdict
from pathlib import Path
import sys

import entity_life
import explore_check
import explore_far_check
import growth_check
import same_save_check
import save_check
from reopen_check import PASSES

FLUIDS = "minecraft:air", "minecraft:cave_air", "minecraft:water", "minecraft:lava", "minecraft:bubble_column"
HOPPER = "minecraft:hopper"
NEAR = 2  # Blocks from the container's centre.
SHOWN = 40


def block_at(chunks, pos):
    x, y, z = pos
    raw = chunks.get((x // 16, z // 16))
    section = save_check.decode(save_check.parse(raw)).get(y // 16) if raw else None
    return section(y % 16 * 256 + z % 16 * 16 + x % 16) if section else "unknown"


def close(pos, place):
    return all(abs(float(value) - at - .5) <= NEAR for at, value in zip(pos, place))


def moved_by_hopper(pos, left, rows):
    """The stacks of the earlier copy near this place that ended because a hopper took them."""
    total = Counter()
    for row in rows:
        if (row["kind"] == "end" and row["type"] == entity_life.ITEM and row["from"].startswith("HopperBlockEntity.")
                and row["left"] == "0" and close(pos, (row["x"], row["y"], row["z"])) and row["uuid"] in left):
            total += save_check.payloads(left[row["uuid"]][1]["Item"], False)
    return total


def report_containers(old, new, left, right, rows):
    """Return the changed places, and whether hoppers and their recorded items account for each one exactly."""
    found = {}
    for key in sorted(old.keys() & new.keys()):
        if old[key] == new[key]:
            continue
        before, after = save_check.containers(old[key]), save_check.containers(new[key])
        for pos in sorted(before.keys() & after.keys()):
            a, b = before[pos], after[pos]
            if save_check.plain(a.get("Items", [])) == save_check.plain(b.get("Items", [])):
                continue
            x, y, z = pos
            block, gained, lost = block_at(old, pos), save_check.payloads(b) - save_check.payloads(a), save_check.payloads(a) - save_check.payloads(b)
            print(f"CONTENTS {a['id']} at {pos}: block {block}, later {block_at(new, pos)}")
            for word, part in (("gained", gained), ("lost", lost)):
                for (_, name, data), count in part.items():
                    print(f"  {word} {count}x {name} {str(data)[:300]}")
            for path, kind, u, v in list(save_check.differences(a, b))[:SHOWN]:
                print(f"  field {path} {kind} from {str(u)[:150]} to {str(v)[:150]}")
            for name, place in (("above", (x, y + 1, z)), ("below", (x, y - 1, z)), ("west", (x - 1, y, z)), ("east", (x + 1, y, z)),
                                ("north", (x, y, z - 1)), ("south", (x, y, z + 1))):
                print(f"  {name}: {block_at(old, place)}")
            for uuid, (_, entity) in left.items():
                if str(entity["id"]) == entity_life.ITEM and close(pos, entity["Pos"]):
                    print(f"  item nearby {uuid}: {int(entity['Item']['count'])}x {entity['Item']['id']}, "
                          f"{'still there' if uuid in right else 'gone'} in the later copy")
            taken = moved_by_hopper(pos, left, rows)
            found[pos] = bool(taken) and not lost and gained == taken and block.partition("[")[0] == HOPPER
            print("  PROVEN: this hopper took exactly the recorded items" if found[pos] else "  CAUSE NOT PROVEN")
    print("Containers with changed contents", len(found), " proven", sum(found.values()))
    return found


def waiting(chunk):
    """Places with a scheduled tick, and places marked for finishing, as the earlier copy stores them."""
    x, z, low = (int(chunk.get(name, 0)) for name in ("xPos", "zPos", "yPos"))
    ticks = {save_check.position(row) for name in ("block_ticks", "fluid_ticks") for row in chunk.get(name, [])}
    marked = {(16 * x + (value & 15), 16 * (low + index) + (value >> 4 & 15), 16 * z + (value >> 8 & 15))
              for index, rows in enumerate(chunk.get("PostProcessing", [])) for value in map(int, rows)}
    return ticks, marked


def read_blocks(root, part):
    """Map each recorded place to its last state and cause. Also return what is wrong with the record."""
    path = root / f"live/blocks-part{part}.tsv"
    if not path.is_file():
        return {}, "missing"
    first, *rows = [line.split("\t") for line in path.read_text(encoding="utf8").splitlines()]
    record = {tuple(map(int, row[:3])): (entity_life.state(row[5]), row[6]) for row in rows}
    fine = first == ["closed", str(part), str(len(rows)), "false"]
    return record, None if fine else f"incomplete: {first}, {len(rows)} places"


def kind_of(a, b):
    names = [state.partition("[")[0] for state in (a, b)]
    if names[0] == names[1]:
        return "same block, other properties"
    return "fluid or air" if all(name in FLUIDS for name in names) else "OTHER BLOCK"


def report_blocks(old, new, keys, record):
    """Count changed blocks by kind and evidence. Return the counts."""
    totals, pairs, causes, first, rows = Counter(), defaultdict(Counter), defaultdict(Counter), {}, []
    idle = 0  # In chunks where no player had been close enough before the earlier copy.
    for key in sorted(keys & old.keys() & new.keys()):
        if old[key] == new[key]:
            continue
        before, after = (save_check.parse(side[key]) for side in (old, new))
        if growth_check.block_states(before) == growth_check.block_states(after):
            continue
        ticks, marked = waiting(before)
        left, right = map(save_check.decode, (before, after))
        for y in sorted(left.keys() | right.keys()):
            a, b = (side.get(y, lambda i: "no section") for side in (left, right))
            for i in range(4096):
                if a(i) == b(i):
                    continue
                pos = 16 * key[0] + i % 16, 16 * y + i // 256, 16 * key[1] + i // 16 % 16
                state, cause = record.get(pos, (None, None))
                proof = ("recorded" if state == entity_life.state(b(i)) else "waiting" if pos in ticks
                         else "unfinished" if pos in marked else "none")
                group = kind_of(a(i), b(i)), proof
                totals[group] += 1
                pairs[group][a(i), b(i)] += 1
                first.setdefault(group, pos)
                idle += not int(before.get("InhabitedTime", 0))
                if proof == "recorded":
                    causes[group][cause] += 1
                if group[0] == "OTHER BLOCK" or proof == "none":
                    rows.append((pos, a(i), b(i), proof))
    print("Changed blocks", sum(totals.values()), " in chunks that had never been active before", idle)
    for group, count in totals.most_common():
        print(f"  {count}x {group[0]}, evidence {group[1]}, first at {first[group]}")
        for (a, b), number in pairs[group].most_common(5):
            print(f"    {number}x {a} to {b}")
        for cause, number in causes[group].most_common(5):
            print(f"    {number}x from {cause}")
    # Other blocks first, because only they can damage a building.
    for pos, a, b, proof in sorted(rows, key=lambda row: (kind_of(*row[1:3]) != "OTHER BLOCK", row[3] != "none", row[0]))[:SHOWN]:
        print(f"  {pos}: {a} to {b}, evidence {proof}")
    if len(rows) > SHOWN:
        print(f"  and {len(rows) - SHOWN} more other or unexplained places")
    return totals


def report(root):
    copies = [root / "copies" / str(number) for number in range(1, PASSES + 1)]
    site = explore_check.area(0)
    explored = set().union(*map(explore_check.area, {east for trip in explore_far_check.TRIPS.values() for east in trip})) - site
    for number, (before, after) in enumerate(zip(copies, copies[1:]), 1):
        print(f"--- Evidence, copy {number} to {number + 1}")
        if not all((copy / "level.dat").is_file() for copy in (before, after)):
            print("One of these copies is missing, so nothing was compared")
            continue
        old, new = map(save_check.full_chunks, (before, after))
        left, right = ({entity_life.name(uuid): found for uuid, found in same_save_check.read_entities(world)[0].items()}
                       for world in (before, after))
        log = root / f"logs/part{number + 1}.log"
        rows, problems = entity_life.read_life(log.read_text(encoding="utf8", errors="replace") if log.is_file() else "", number + 1)
        record, problem = read_blocks(root, number + 1)
        print("Entity record", problems or "complete", " block record", problem or f"complete, {len(record)} places")
        report_containers(old, new, left, right, rows)
        for label, keys in (("the site", site), ("the explored land around it", explored)):
            print(f"In {label}:")
            report_blocks(old, new, keys, record)


def main(argv=None):
    argv = sys.argv[1:] if argv is None else argv
    code = explore_far_check.main(argv)
    if argv[0] == "judge":
        print("=== EVIDENCE ONLY. The result above stays as it is")
        try:
            report(Path(argv[1]))
        except (AttributeError, IndexError, KeyError, OSError, TypeError, ValueError) as problem:
            print(f"The evidence could not be read: {problem!r}")
        print(f"=== END OF EVIDENCE. Result of the check: exit {code}")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
