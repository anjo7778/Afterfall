"""Does a player's own place in Calvale survive leaving, unloading and two restarts? One save, NeoForge 21.1.262, gun mods.

1 is the first process of the exploration check: a new world, opened loot, some of it taken.
2 HomeCheck.java places a marker and a chest on a street, stores that loot, goes away until the whole site is unloaded, and returns.
3 opens the chest after a restart and takes everything back.

judge ROOT --exits A B C  Two verdicts:
    HOME  marker, chest, every stored item, the player's items, all city containers, both known rooms, loader and mods
    CITY  all other blocks, sculk and entities of the site and the explored land, with the strict rules of the earlier checks
    The only expected differences are the player's own acts, each named exactly: the marker and the chest are new in copy 2, and
    the chest is empty in copy 3. Exit 1 a failure in either, 2 something is incomplete or open, 0 both passed.
tiles ROOT                tile_owner.py saves for both steps, plus the record of GrassWatch.java. A diagnosis with its own exit.

Read-only. Requires nbtlib 2.0.4. No exit is a release.
"""
import argparse
from pathlib import Path
import re
from unittest import mock

import entity_life
import explore_change_check
import explore_check
import explore_places
from explore_places import name
from explore_triage import AIR
from loot_persist_check import disk, live, same, units
from reopen_check import CHUNKS, check_log
import same_save_guns
import save_check
import structure_trace
import tile_owner

MARKER, CHEST = "minecraft:gold_block", "minecraft:chest"  # As in HomeCheck.java.
MOMENTS = "2-loaded", "2-stored", "2-back", "2-returned", "3-loaded", "3-taken"
AWAY = re.compile(r"AF_ZCT_HOME away chunks=(\d+) site=(\d+) unloaded=(\d+)")
SHOWN = re.compile(r"AF_ZCT_HOME (?:inadequate|built|stored|took|opened|no container|away) ?.*")
GRASS = re.compile(r"AF_ZCT_GRASS eaten x=(-?\d+) y=(-?\d+) z=(-?\d+)")
EATEN = "minecraft:dirt", "EatBlockGoal.tick"
KNOWN_CHANGED, KNOWN_TRACE = explore_places.changed, explore_places.read_trace


def read_home(root):
    """The places of the marker and the chest, or None if nothing was built."""
    path = root / "live/home.txt"
    if not path.is_file():
        return None
    values = tuple(map(int, path.read_text(encoding="utf8").split()))
    return values[:3], values[3:]


def check_items(root, chest):
    """Follow every item from the first save to the last. Return failures and what is missing."""
    failures, review = [], []
    places = live(root, "1-fresh")[0].keys() | {chest}
    at = {moment: live(root, moment) for moment in MOMENTS}
    saves = {number: disk(root / "copies" / str(number), places) for number in (1, 2, 3)}

    def city(record):
        return {pos: entity for pos, entity in record[0].items() if pos != chest}, []

    def own(record):
        return units({chest: record[0][chest]} if chest in record[0] else {}, record[1] or [])

    if len(places) < 2:
        review.append("The first process recorded no city containers")
    failures += same("First save", live(root, "1-left"), saves[1])
    failures += same("First restart", saves[1], at["2-loaded"])
    failures += same("While storing, the city", city(at["2-loaded"]), city(at["2-stored"]))
    failures += same("Leaving until the site was unloaded, and returning", at["2-stored"], at["2-back"])
    failures += same("Opening the chest again", at["2-back"], at["2-returned"])
    failures += same("Second save", at["2-returned"], saves[2])
    failures += same("Second restart", saves[2], at["3-loaded"])
    failures += same("While taking, the city", city(at["3-loaded"]), city(at["3-taken"]))
    failures += same("Third save", at["3-taken"], saves[3])
    for label, a, b in (("Storing", "2-loaded", "2-stored"), ("Taking back", "3-loaded", "3-taken")):
        before, after = own(at[a]), own(at[b])
        if before != after:
            gone, extra = ([(item, count) for (_, item, _), count in part.items()] for part in (before - after, after - before))
            failures.append(f"{label}: items not conserved, lost {gone}, gained {extra}")
    stored, rest = at["2-stored"][0].get(chest), at["3-taken"][0].get(chest)
    held = save_check.payloads(stored) if stored is not None else {}
    print("Stored in the chest:", save_check.stacks(stored.get("Items", [])) if stored is not None else "no chest")
    if not held:
        review.append("The chest never held an item, so storage was not tested")
    if rest is None or save_check.payloads(rest):
        failures.append("Taking back: the chest is missing or not empty")
    return failures, review


def check_home_blocks(chunks, marker, chest):
    """chunks holds the finished chunks of the three copies. The ground must be the generated one in all of them."""
    failures = []
    for label, pos, kind in (("marker", marker, MARKER), ("chest", chest, CHEST)):
        states = [explore_change_check.block_at(side, pos) for side in chunks]
        x, y, z = pos
        ground = [explore_change_check.block_at(side, (x, y - 1, z)) for side in chunks]
        print(f"The {label} at {pos}: {states}, on {ground}")
        if name(states[0]) not in AIR or name(states[1]) != kind or states[1] != states[2]:
            failures.append(f"The {label} at {pos} did not stay: {states}")
        if len(set(ground)) != 1 or "unknown" in ground:
            failures.append(f"The ground below the {label} at {pos} changed: {ground}")
    return failures


def without_home(home, seen):
    """All changed blocks but the two that the player placed. Collects each place, and whether it is sculk."""
    placed = dict(zip(home, (MARKER, CHEST)))

    def changed(old, new, keys):
        for row in KNOWN_CHANGED(old, new, keys):
            pos, before, after, _ = row
            if name(before) in AIR and name(after) == placed.get(pos):
                continue
            seen.append((pos, "sculk" in before + after))
            yield row
    return changed


def check_saves(root, home, logs):
    """Compare each copy with the next one. Return the failures at home, those of the city, and what is open there."""
    copies = [root / "copies" / str(number) for number in (1, 2, 3)]
    failures, broken, review, seen = check_home_blocks([save_check.full_chunks(copy) for copy in copies], *home), [], [], []
    for number, (before, after) in enumerate(zip(copies, copies[1:]), 1):
        failures += same_save_guns.check_profile(after)
        problems = save_check.check(before, after, explore_check.BOXES)
        expected = f"New container {CHEST} at {home[1]}" if number == 1 else f"Contents at {home[1]} changed"
        if expected in problems:
            problems.remove(expected)
            print("EXPECTED, the player did this:", expected)
        else:
            failures.append(f"Copy {number} to {number + 1} does not show what the player did: {expected}")
        failures += [f"Copy {number} to {number + 1}: {problem}" for problem in problems]
        rows, missing = entity_life.read_life(logs[number], number + 1)
        *result, gone = explore_check.check_entities(number, before, after, rows)
        broken += result[0]
        review += missing + result[1]
        for text in gone:
            print("EXPLAINED one by one above:", text)
    with mock.patch.object(explore_places, "changed", without_home(home, seen)):
        code = explore_places.judge(root)
    sculk = sorted(pos for pos, is_sculk in seen if is_sculk)
    print("Changed sculk blocks", len(sculk), sculk[:10])
    if seen:  # As in explore_check.py, a natural cause does not close it.
        review.append(f"{len(seen)} other blocks changed, {len(sculk)} of them sculk, first at {min(seen)[0]}")
    if code == 1:  # As in explore_places.py.
        broken.append("Changed blocks may be damage, see BUILDING and UNRESOLVED above")
    elif code:
        review.append("Changed blocks without a proven cause or a complete history, see above")
    return failures, broken, review


def judge(root, codes):
    """Return the failures and open points of the home, then those of the city."""
    failures, review, home = [], [], read_home(root)
    logs = []
    for number, code in enumerate(codes, 1):
        path = root / f"logs/part{number}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
        for text in SHOWN.findall(logs[-1]):
            print(f"Process {number}: {text.strip()}")
        if number == 3 and home is None and not codes[1]:
            continue  # Without a home the third process is not started.
        result = check_log(logs[-1], code, "zct", [number], f"DONE pass={number}")
        failures += [f"Process {number}: {problem}" for problem in result[0]]
        review += [f"Process {number}: {problem}" for problem in result[1]]
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    if home is None:
        return failures, review + ["Nothing was built, so nothing about a player's own place was tested"], [], ["The city was not compared"]
    trips = [tuple(map(int, row)) for row in AWAY.findall(logs[1])]
    if trips != [(CHUNKS, 0, CHUNKS)]:
        review.append(f"No proof that the whole site was unloaded while the player was away: {trips}")
    if not all((root / f"copies/{number}/level.dat").is_file() for number in (1, 2, 3)):
        return failures + ["Not all three saves exist"], review, [], ["The city was not compared"]
    try:
        items = check_items(root, home[1])
        found = check_saves(root, home, logs)
    except (AttributeError, IndexError, KeyError, OSError, TypeError, ValueError) as problem:
        return failures + [f"The saves could not be compared: {problem!r}"], review, [], ["The city was not compared"]
    return failures + items[0] + found[0], review + items[1], *found[1:]


def tiles(root):
    """tile_owner.py saves, with eaten grass as one more recorded act."""
    home, codes = read_home(root), []

    def read_trace(folder, part):
        chains, problem = KNOWN_TRACE(folder, part)
        path = folder / f"logs/part{part}.log"
        for row in GRASS.findall(path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""):
            chains.setdefault(tuple(map(int, row)), []).append(EATEN)
        return chains, problem

    def step_rule(before, after, cause):
        if cause == EATEN[1]:
            return "a sheep ate the grass" if (name(before), name(after)) == ("minecraft:grass_block", EATEN[0]) else None
        return tile_owner.step_rule(before, after, cause)

    with (mock.patch.multiple(structure_trace, read_pieces=tile_owner.read_pieces, judge_filled=tile_owner.judge_filled, step_rule=step_rule),
          mock.patch.multiple(explore_places, read_trace=read_trace, changed=without_home(home, []) if home else KNOWN_CHANGED)):
        for step in ((1, 2), (2, 3)):
            print(f"=== OWNERS, copy {step[0]} to {step[1]}")
            codes.append(structure_trace.judge_saves(root, step))
    return 1 if 1 in codes else max(codes)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    commands.add_parser("tiles").add_argument("root", type=Path)
    args = parser.parse_args(argv)
    if args.command == "tiles":
        return tiles(args.root)
    failures, review, broken, open_places = judge(args.root, args.exits)
    codes = []
    for label, bad, missing in (("HOME", failures, review), ("CITY", broken, open_places)):
        for word, problems in (("FAIL", bad), ("INCOMPLETE", missing)):
            for problem in problems:
                print(label, word, problem)
        codes.append(1 if bad else 2 if missing else 0)
    for label, code in zip(("HOME", "CITY"), codes):
        print(f"{label} VERDICT:", ("PASSED, two restarts and one real unloading", "FAILED", "INCOMPLETE")[code])
    print("RELEASE: BLOCKED. One place, one seed, orderly exits, creative mode, no monsters")
    return 1 if 1 in codes else max(codes)


if __name__ == "__main__":
    raise SystemExit(main())
