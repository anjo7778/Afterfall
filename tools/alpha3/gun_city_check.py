"""Judge ZCT military loot with TaCZ across two reopens, made by GunCityCheck.java.

Containers, items, inventory, buildings and glue are judged by loot_persist_check.py with its rules unchanged. This file
adds that opened military containers held a gun and ammunition with readable ids, that one gun was taken, and that the
log reports no missing nested table. loot_check.py --log judges tables and loot modifiers that did not load.
Read-only. Exit 0 pass, 1 failure, 2 incomplete evidence. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import loot_persist_check
import save_check
from loot_check import GUN_ID
from reopen_check import PASSES, SCOPES, check_log
from state_check import check_random_ticks

GUN, AMMO = "tacz:modern_kinetic_gun", "tacz:ammo"
KEYS = {GUN: "GunId", AMMO: "AmmoId"}
MODS = ("tacz:", "lrtactical:")
VALIDATION = "Found loot table element validation problem"
MISSING = ("Unknown loot table called", "Missing loot table used")
UNREAD = "Couldn't read global loot modifier list"


def military(entity):
    table = save_check.loot(entity)
    return bool(table) and table[0].endswith("/military")


def stacks(items):
    """The stacks of both gun mods, with their stored data."""
    return Counter({key: count for key, count in items.items() if key[0] == "stack" and key[1].startswith(MODS)})


def ids(items):
    """Count stacks by item and by the gun, ammunition or attachment id in their stored data."""
    found = Counter()
    for (_, name, data), count in items.items():
        known = {f"{key} {space}:{path}" for key, space, path in GUN_ID.findall(str(data))}
        found[name, ", ".join(sorted(known))] += count
    return found


def check_tables(log):
    """The game warns when a loaded table leads to one that does not exist. That part of the loot is silently empty."""
    failures, review = [], []
    lines = {line.split(VALIDATION, 1)[1].strip() for line in log.splitlines() if VALIDATION in line}
    missing = sorted(line for line in lines if any(text in line for text in MISSING))
    if missing:
        failures.append(f"{len(missing)} loot tables lead to a missing table, first: {missing[0][:300]}")
    if UNREAD in log:
        failures.append("A list of loot modifiers could not be read")
    if other := sorted(lines - set(missing)):
        review.append(f"{len(other)} other loot validation problems, first: {other[0][:300]}")
    return failures, review


def check_guns(root):
    failures, review = [], []
    fresh, opened = (loot_persist_check.live(root, "1-" + moment)[0] for moment in ("fresh", "opened"))
    chosen = {pos: entity for pos, entity in opened.items() if pos in fresh and military(fresh[pos])}
    print("Military containers", dict(Counter(save_check.loot(entity)[0] for entity in fresh.values() if military(entity))),
          " opened", dict(Counter(save_check.loot(fresh[pos])[0] for pos in chosen)))
    if not chosen:
        return failures, ["No military container was opened, so gun loot was not tested"]
    rolled = loot_persist_check.units(chosen)
    names = Counter()
    for (_, name, _), count in rolled.items():
        names[name] += count
    print("All items rolled in military containers", dict(sorted(names.items())))
    found = ids(stacks(rolled))
    for (name, known), count in sorted(found.items()):
        print(f"  {count}x {name} {known or 'without a gun pack id'}")
    for name, key in KEYS.items():
        listed = [known for item, known in found if item == name]
        if not listed:
            review.append(f"No opened military container held {name}")
        elif any(key not in known for known in listed):
            review.append(f"Some {name} has no readable {key} in its stored data, see the list above")
    held = ids(stacks(loot_persist_check.units({}, loot_persist_check.live(root, "1-left")[1] or [])))
    print("Taken by the player", dict(held))
    if not any(name == GUN for name, _ in held):
        review.append("The player took no gun, so a carried gun was not tested")
    return failures, review


def show_changes(root):
    """Print which gun stacks changed at which moment. loot_persist_check.py decides whether that is a failure."""
    opened = loot_persist_check.live(root, "1-opened")[0]
    before = stacks(loot_persist_check.units(opened, loot_persist_check.live(root, "1-fresh")[1] or []))
    for number in range(1, PASSES + 1):
        for moment in (("left", "saved") if number == 1 else ("loaded", "left", "saved")):
            if moment == "saved":
                containers, bag = loot_persist_check.disk(root / "copies" / str(number), opened.keys())
            else:
                containers, bag = loot_persist_check.live(root, f"{number}-{moment}")
            now = stacks(loot_persist_check.units({pos: containers[pos] for pos in opened.keys() & containers.keys()}, bag or []))
            print(f"Gun mod items, visit {number}, {moment}: {sum(now.values())}")
            for word, part in (("gone", before - now), ("new", now - before)):
                for (_, name, data), count in list(part.items())[:3]:
                    print(f"  {word}: {count}x {name} {str(data)[:600]}")
            before = now


def judge(root, code):
    path = root / "logs/latest.log"
    log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
    results = [check_log(log, code), check_tables(log)]
    if all((root / "copies" / str(number) / "level.dat").is_file() for number in range(1, PASSES + 1)):
        scope = SCOPES["full"]
        try:
            # The number of military containers in these 81 chunks is not known yet. All others are, from earlier runs.
            count = sum(map(military, loot_persist_check.live(root, "1-fresh")[0].values()))
            kinds = {**scope["loot"], **({"military": count} if count else {})}
            results += [check_random_ticks(root), check_guns(root)]
            show_changes(root)
            results.append(loot_persist_check.check(root, kinds, scope["boxes"]))
        except (KeyError, OSError, ValueError) as problem:
            results.append(([f"The data could not be compared: {problem!r}"], []))
    else:
        results.append((["Not all three saves exist, so none were compared"], []))
    return tuple([problem for result in results for problem in result[kind]] for kind in (0, 1))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    failures, review = judge(args.root, args.exit)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print("PASS guns, ammunition and other opened loot stayed exact across two saves and reopens. No gun was fired. "
          "REVIEW lines, if any, are not judged")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
