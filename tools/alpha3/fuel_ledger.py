"""Account for every unit of portable engine fuel, item by item and tick by tick, across all visits of one world.

The strict checks stay as they are and still fail on a used coal. reopen_check.py allows no rise of BurnTime, so it cannot
follow an engine that lights its next piece. This ledger can, but only with a record of the moment itself:

  AF_FUEL_LEDGER pass=2 when=sample time=1000 pos=1,2,3 burn=0.0 items=minecraft:coal*5

when is loaded, sample, unloaded or held (the end of the visit). items is none for an empty engine. A sample is needed on
both sides of each change of pace, and in the ticks right before and after an item is used.

Between two records an engine must burn exactly one unit per tick, or not change at all. While its chunk is unloaded or
the world is closed nothing may change, however many ticks pass. Everything else is a failure or missing evidence.
No game fixture writes these lines yet. Read-only. Exit 0 pass, 1 failure, 2 missing evidence. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import reopen_check
import save_check

ROW = re.compile(r"AF_FUEL_LEDGER pass=(\d+) when=(\w+) time=(\d+) pos=(-?\d+),(-?\d+),(-?\d+) burn=(\S+) items=(\S+)")
# Burn times in ticks from the Minecraft 1.21.1 source. Any other fuel is missing evidence, never a guess.
UNITS = {"minecraft:coal": 1600, "minecraft:charcoal": 1600, "minecraft:coal_block": 16000}
FULL = reopen_check.SCOPES["full"]


def items(text):
    found = Counter()
    for part in text.split(",") if text != "none" else ():
        name, count = part.rsplit("*", 1)
        found[name] += int(count)
    return found


def read(log):
    """Map visit and position to the records in order: moment, tick, BurnTime, items."""
    rows = {}
    for number, when, time, x, y, z, burn, stored in ROW.findall(log):
        rows.setdefault((int(number), (int(x), int(y), int(z))), []).append(
            (when, int(time), None if burn == "absent" else float(burn), items(stored)))
    return rows


def saved(world):
    """Map each engine in a stopped save to a record like those of the log."""
    burns = reopen_check.engines(world, FULL["boxes"])
    found = {}
    for _, raw in save_check.records(world / "region"):
        if reopen_check.ENGINE.encode() not in raw:
            continue
        for entity in save_check.parse(raw).get("block_entities", []):
            if (pos := save_check.position(entity)) in burns:
                stored = Counter()
                for (kind, name, _), count in save_check.payloads(entity).items():
                    if kind == "stack":
                        stored[name] += count
                found[pos] = "saved", *burns[pos], stored
    return found


def worth(row):
    return row[2] + sum(UNITS.get(name, 0) * count for name, count in row[3].items())


def still(old, new):
    """A closed or unloaded engine must keep its exact BurnTime and items. Return the failure, or None."""
    if old[2:] == new[2:]:
        return None
    change = worth(new) - worth(old)
    word = "FUEL CAME BACK" if change > 0 else "FUEL LOST" if change < 0 else "FUEL CHANGED"
    return f"{word} from {old[0]} to {new[0]}: {old[2]:g} and {dict(old[3])} became {new[2]:g} and {dict(new[3])}"


def step(old, new):
    """Judge two records of a loaded engine. Return the failure, the missing evidence, burned units and used items."""
    ticks, used, added = new[1] - old[1], old[3] - new[3], new[3] - old[3]
    if ticks < 0:
        return "TIME WENT BACK", None, 0, 0
    if added:
        return f"IMPOSSIBLE GAIN of items {dict(added)}", None, 0, 0
    if unknown := used.keys() - UNITS.keys():
        return None, f"no burn time known for {sorted(unknown)}", 0, 0
    burned = worth(old) - worth(new)
    if burned < 0:
        return f"IMPOSSIBLE GAIN of {-burned:g} units", None, 0, 0
    if burned > ticks:
        return f"FUEL LOST: {burned:g} units gone in {ticks} ticks", None, 0, 0
    if used and ticks != 1:
        return None, f"used {dict(used)} somewhere in {ticks} ticks, but the moment was not recorded", 0, 0
    if burned not in (0, ticks):
        return None, f"burned {burned:g} units in {ticks} ticks, but the change of pace was not recorded", 0, 0
    return None, None, burned, sum(used.values())


def visit(before, rows, after):
    """Judge one engine in one visit, from the save before it, if any, to the save after it."""
    failures, review, burned, pieces, live, away = [], [], 0, 0, 0, 0
    if not rows or after is None:  # Absence proves neither use nor loss.
        return [], ["no records of this visit" if not rows else "not in the save after this visit"], 0, 0
    chain = [*([before] if before else []), *rows, after]
    if any(row[2] is None for row in chain):
        return [], ["a BurnTime is absent"], 0, 0
    whens = [row[0] for row in rows]
    # loaded, any samples, then held, or unloaded and loaded again. The end is held or unloaded.
    if not re.fullmatch(r"(loaded (sample )*unloaded )*(loaded (sample )*held )?", " ".join(whens) + " "):
        return [], [f"broken order of records: {whens}"], 0, 0
    for old, new in zip(chain, chain[1:]):
        place = f"tick {old[1]} to {new[1]}: "
        if new[0] == "saved" or old[0] in ("saved", "unloaded"):
            if new[0] != "saved":  # A chunk may be written before the end, so the time of the last save is not judged.
                away += new[1] - old[1]
                if new[1] < old[1]:
                    failures.append(place + "TIME WENT BACK")
            if problem := still(old, new):
                failures.append(place + problem)
            continue
        failure, missing, units, count = step(old, new)
        if failure:
            failures.append(place + failure)
        if missing:
            review.append(place + missing)
        burned, pieces, live = burned + units, pieces + count, live + new[1] - old[1]
    print(f"  {burned:g} units burned and {pieces} items used in {live} loaded ticks, {away} ticks unloaded or closed")
    return failures, review, burned, pieces


def check(log, saves, least=FULL["engines"]):
    """Judge every engine in every visit. A pass needs proof that each engine really burned fuel."""
    failures, review, rows, used = [], [], read(log), 0
    places = sorted({pos for save in saves for pos in save} | {pos for _, pos in rows})
    for pos in places:
        total = 0
        for number, after in enumerate(saves, 1):
            print(f"Engine {pos}, visit {number}")
            before = saves[number - 2].get(pos) if number > 1 else None
            result = visit(before, rows.get((number, pos), []), after.get(pos))
            if number > 1 and before is None:
                result[1].append("not in the save before this visit")
            for problems, found in zip((failures, review), result):
                problems.extend(f"Engine {pos}, visit {number}, {problem}" for problem in found)
            total += result[2]
            used += result[3]
        if not total:
            review.append(f"Engine {pos}: no fuel use was proven")
    if len(places) < least:
        review.append(f"{len(places)} engines found, expected at least {least}")
    return failures, review, used


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs and copies")
    root = parser.parse_args(argv).root
    path = root / "logs/latest.log"
    copies = [root / "copies" / str(number) for number in range(1, reopen_check.PASSES + 1)]
    if not path.is_file() or not all((copy / "level.dat").is_file() for copy in copies):
        print("INCOMPLETE The log or one of the saves is missing")
        return 2
    try:
        failures, review, used = check(path.read_text(encoding="utf8", errors="replace"), [saved(copy) for copy in copies])
    except (KeyError, OSError, ValueError) as problem:
        print(f"INCOMPLETE The evidence could not be read: {problem!r}")
        return 2
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("The strict checks are separate. This result replaces none of them")
    if failures:
        return 1
    if review:
        return 2
    print(f"PASS every unit of fuel is accounted for, {used} items used")
    if not used:
        print("NOTE No item was used, so this says nothing about a burned coal")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
