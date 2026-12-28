"""Explain what changed in a gun check run. This is a diagnosis, never a gate, and it excuses nothing.

gun_city_check.py keeps deciding pass or failure. It says which container changed, but not which field. This report lists:
- every changed field of each recorded container and of the player's inventory, by slot and item, and when it changed
- for each portable engine, whether burning explains the fuel items and BurnTime that are gone between two saves

Run it in the same job, right after alpha3-gun-check.sh, on the folder that the game left behind.
Read-only, starts no game. Exit 0 report made, 2 data missing. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path

import loot_persist_check
import save_check
from reopen_check import ENGINE, PASSES

BAG = "player inventory"
# Burn times in ticks from the Minecraft 1.21.1 source. The engine's own code was not readable, so its use of them is assumed.
UNITS = {"minecraft:coal": 1600, "minecraft:charcoal": 1600, "minecraft:coal_block": 16000}
LIMIT = 500


def by_slot(entity):
    """Name each stack by its slot and item, so that a change points to one stack. Other layouts stay as they are."""
    items = entity.get("Items")
    if not isinstance(items, list) or not all(isinstance(stack, dict) and "Slot" in stack for stack in items):
        return entity
    slots = {f"slot {int(stack['Slot'])} {stack['id']}": stack for stack in items}
    if len(slots) != len(items):
        return entity
    return {**{key: value for key, value in entity.items() if key != "Items"}, **slots}


def changes(old, new, path=""):
    """Yield path, old value and new value of each changed field. None stands for an absent field."""
    if save_check.plain(old) == save_check.plain(new):
        return
    if isinstance(old, dict) and isinstance(new, dict):
        for key in sorted(old.keys() | new.keys()):
            where = f"{path} > {key}" if path else str(key)
            if key in old and key in new:
                yield from changes(old[key], new[key], where)
            else:
                yield where, old.get(key), new.get(key)
    elif isinstance(old, list) and isinstance(new, list):
        if Counter(map(save_check.plain, old)) == Counter(map(save_check.plain, new)):
            yield f"{path} (same entries, other order)", old, new
        elif len(old) == len(new):
            for index, pair in enumerate(zip(old, new)):
                yield from changes(*pair, f"{path}[{index}]")
        else:
            yield path, old, new
    else:
        yield path, old, new


def show(value):
    if value is None:
        return "absent"
    text = str(value)
    return f"{type(value).__name__} {text[:LIMIT]}" + (f"... ({len(text)} characters)" if len(text) > LIMIT else "")


def moments(root):
    """Every record after the first visit took its items, in order, as label and data by position."""
    places = None
    for number in range(1, PASSES + 1):
        for moment in ("left", "saved") if number == 1 else ("loaded", "opened", "left", "saved"):
            containers, bag = (loot_persist_check.disk(root / "copies" / str(number), places) if moment == "saved"
                               else loot_persist_check.live(root, f"{number}-{moment}"))
            if not containers:
                raise ValueError(f"No containers recorded for visit {number}, {moment}")
            places = places or containers.keys()
            yield f"visit {number} {moment}", {**containers, **({BAG: {"Items": bag}} if bag is not None else {})}


def report_containers(root):
    """Compare every container with its own previous record. Opened ones are recorded more often than closed ones."""
    last, found = {}, 0
    for label, records in moments(root):
        for place, entity in records.items():
            if place in last:
                before, old = last[place]
                rows = list(changes(by_slot(old), by_slot(entity)))
                if not rows and save_check.plain(old) != save_check.plain(entity):
                    rows = [("Items (same slots, other order)", None, None)]
                if rows:
                    found += 1
                    print(f"CHANGED {place}, from {before} to {label}")
                for path, a, b in rows:
                    print(f"  {path}\n    old: {show(a)}\n    new: {show(b)}")
            last[place] = label, entity
    print(f"Containers and inventory: {len(last)} followed, {found} changes")


def engines(world):
    """Map each portable engine in the save to its chunk's save time, its BurnTime and its stored items."""
    found = {}
    for _, raw in save_check.records(world / "region"):
        if ENGINE.encode() not in raw:
            continue
        chunk = save_check.parse(raw)
        for entity in chunk.get("block_entities", []):
            if str(entity["id"]) == ENGINE:
                items = Counter()
                for (kind, name, _), count in save_check.payloads(entity).items():
                    if kind == "stack":
                        items[name] += count
                found[save_check.position(entity)] = int(chunk["LastUpdate"]), float(entity.get("BurnTime", 0)), items
    return found


def account(before, after):
    """Say whether burning one unit per tick explains the difference between two saves of one engine."""
    (t0, b0, old), (t1, b1, new) = before, after
    ticks, used = t1 - t0, old - new
    if new - old:
        return f"OPEN items were added: {dict(new - old)}"
    if used.keys() - UNITS.keys():
        return f"OPEN no burn time known for {sorted(used.keys() - UNITS.keys())}"
    burned = b0 + sum(UNITS[name] * count for name, count in used.items()) - b1
    text = f"used {dict(used) or 'no item'}, burned {burned:g} units in {ticks} ticks"
    if used:
        text += f". If it burned in every tick, each used item gave {(b1 - b0 + ticks) / sum(used.values()):g} units"
    if burned > ticks + 1:  # A chunk can be saved in the middle of a tick.
        return f"NOT EXPLAINED {text}. {burned - ticks:g} units are gone without the time to burn them"
    if burned < 0:
        return f"NOT EXPLAINED {text}. The engine gained fuel"
    return f"EXPLAINED {text}. {max(0, ticks - burned):g} ticks without burning"


def report_engines(root):
    saves = [engines(root / "copies" / str(number)) for number in range(1, PASSES + 1)]
    for number, (before, after) in enumerate(zip(saves, saves[1:]), 1):
        for pos in sorted(before.keys() | after.keys()):
            if pos not in before or pos not in after:
                print(f"FUEL reopen {number}, engine {pos}: only in {'the second' if pos in after else 'the first'} save")
                continue
            for word, (time, burn, items) in (("before", before[pos]), ("after", after[pos])):
                print(f"FUEL reopen {number}, engine {pos}, {word}: tick {time}, BurnTime {burn:g}, items {dict(items)}")
            print(f"FUEL reopen {number}, engine {pos}: {account(before[pos], after[pos])}")
    print(f"Portable engines in the saves: {[len(save) for save in saves]}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory of the gun check, with live and copies")
    root = parser.parse_args(argv).root
    code = 0
    for part in (report_containers, report_engines):  # One missing part does not hide the other.
        try:
            part(root)
        except (KeyError, OSError, ValueError) as problem:
            print(f"INCOMPLETE {part.__name__}: {problem!r}")
            code = 2
    print("DIAGNOSIS ONLY. The result of gun_city_check.py stands")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
