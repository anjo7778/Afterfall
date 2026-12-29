"""Can a player who dies in Calvale come back for their loot? One save, NeoForge 21.1.262, ZCT Cities and the gun mods.

1 is the first process of the exploration check: a new world, opened loot, some of it taken.
2 DeathCheck.java puts the player on a street in survival mode. One zombie kills them, they respawn far away, and the world is saved.
3 after a restart the player returns and picks everything up.

Usage: death_check.py ROOT --exits A B C. Read-only. Requires nbtlib 2.0.4. Everything is compared inside this one save.
Dropped stacks may merge, so their items are compared as a sum. Exit 0 passed, 1 something was lost, doubled or changed, a wound or an
infection outlived the death, or a run failed, 2 evidence is missing, for example the player survived. No exit is a release.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import entity_life
from explore_check import BOXES
from loot_persist_check import disk, live, same, units
from reopen_check import check_log
import same_save_check
import same_save_guns
import save_check

EVENT = re.compile(r"AF_ZCT_DEATH (place|fight|died|dropped|stop|respawned|picked) (.+)")


def read(log):
    found = {}
    for kind, text in EVENT.findall(log):
        found.setdefault(kind, []).append(dict(part.split("=", 1) for part in text.split() if "=" in part))
    return found


def read_drops(root):
    path = root / "live/dropped.txt"
    return path.read_text(encoding="utf8").split() if path.is_file() else None


def live_drops(root, moment):
    """The dropped stacks that existed at one moment, by UUID."""
    import nbtlib

    return {path.stem: nbtlib.load(path) for path in sorted((root / f"live/{moment}-items").glob("*.nbt"))}


def saved_drops(world, drops):
    """The same stacks in a stopped save. Also return every entity that is saved twice."""
    found, repeated = same_save_check.read_entities(world)
    named = {entity_life.name(uuid): entity for uuid, (_, entity) in found.items()}
    return {uuid: named[uuid] for uuid in drops if uuid in named}, repeated


def total(entities):
    return save_check.payloads([entity["Item"] for entity in entities.values()], False)


def brief(items):
    return [(name, count) for (_, name, _), count in items.items()]


def equal(label, want, got):
    return [] if want == got else [f"{label}: lost {brief(want - got)}, gained {brief(got - want)}"]


def check_events(events):
    """Return the failures and what is missing in the second process, as far as its log tells."""
    for row in events.get("fight", []):
        print(f"  after {int(row['ticks']) / 20:.0f} s: zombie {row['distance']} blocks away, health {row['health']}")
    if stops := events.get("stop"):
        return [], [f"No death: {stops}"]
    if any(len(events.get(kind, [])) != 1 for kind in ("place", "died", "dropped", "respawned")):
        return [], ["The second process has no complete record of zombie, death, drop and respawn"]
    died, back = events["died"][0], events["respawned"][0]
    print("Death:", died, " drop:", events["dropped"][0], " respawn:", back)
    failures, review = [], []
    if died["own"] != "true":
        review.append(f"The placed zombie did not kill the player, cause {died['cause']}")
    if not int(died["bleeding"]):
        review.append("The player died without an open wound, so its end was not tested")
    if back["alive"] != "true" or back["mode"] != "survival":
        failures.append(f"The player did not come back alive in survival mode: {back}")
    for name in ("bleeding", "infection"):
        if int(back[name]):
            failures.append(f"The new life starts with {back[name]} seconds of {name}")
    return failures, review


def check_items(root, drops):
    """Follow the loot from the first save over death, saving and restart back into the inventory."""
    saves = {number: disk(root / f"copies/{number}", ()) for number in (1, 2, 3)}
    kept = {number: saved_drops(root / f"copies/{number}", drops) for number in (1, 2, 3)}
    fresh, respawned, loaded, taken = (live(root, moment) for moment in ("2-fresh", "2-respawned", "3-loaded", "3-taken"))
    failures = [f"Copy {number}: entity saved twice: {row}" for number, (_, repeated) in kept.items() for row in repeated]
    review = []
    want = units({}, fresh[1] or [])
    print("Carried before the death:", brief(want))
    if not want:
        review.append("The player carried nothing, so nothing could be lost")
    failures += same("First restart", saves[1], fresh)
    for label, entities in (("Death", live_drops(root, "2-dropped")), ("Save after the respawn", kept[2][0]),
                            ("Return after the restart", live_drops(root, "3-found"))):
        print(f"{label}: {len(entities)} stacks on the ground, ages {sorted(int(entity['Age']) for entity in entities.values())}")
        failures += equal(label, want, total(entities))
    for label, side in (("Respawn", respawned), ("Save after the respawn", saves[2]), ("Second restart", loaded)):
        if side[1] is None:
            failures.append(f"{label}: no player inventory")
        elif carried := units({}, side[1]):
            failures.append(f"{label}: the player still carries {brief(carried)}")
    failures += equal("Picking everything up", want, units({}, taken[1] or []))
    failures += same("Third save", taken, saves[3])
    if kept[3][0]:
        failures.append(f"Copy 3 still holds {len(kept[3][0])} of the dropped stacks")
    return failures, review


def check_saves(root):
    """Loader and mods of each copy, then all containers and both known rooms from copy to copy."""
    copies = [root / f"copies/{number}" for number in (1, 2, 3)]
    failures = [problem for copy in copies for problem in same_save_guns.check_profile(copy)]
    for number, pair in enumerate(zip(copies, copies[1:]), 1):
        failures += [f"Copy {number} to {number + 1}: {problem}" for problem in save_check.check(*pair, BOXES)]
    return failures


def judge(root, codes):
    failures, review, logs, drops = [], [], [], read_drops(root)
    for number, code in enumerate(codes, 1):
        path = root / f"logs/part{number}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
        for line in logs[-1].splitlines():
            if drops and "AF_ZCT_LIFE" in line and any(uuid in line for uuid in drops):
                print(f"Process {number}: {line.strip()[:600]}")
        if number == 3 and drops is None and not codes[1]:
            continue  # Without a death the third process is not started.
        result = check_log(logs[-1], code, "zct", [number], f"DONE pass={number}")
        failures += [f"Process {number}: {problem}" for problem in result[0]]
        review += [f"Process {number}: {problem}" for problem in result[1]]
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    result = check_events(read(logs[1]))
    failures += result[0]
    review += result[1]
    if drops is None:
        return failures, review + ["Nothing was dropped, so nothing was compared"]
    if not all((root / f"copies/{number}/level.dat").is_file() for number in (1, 2, 3)):
        return failures + ["Not all three saves exist"], review
    try:
        result = check_items(root, drops)
        failures += result[0] + check_saves(root)
        review += result[1]
    except (AttributeError, IndexError, KeyError, OSError, TypeError, ValueError) as problem:
        failures.append(f"The saves could not be compared: {problem!r}")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    parser.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    failures, review = judge(args.root, args.exits)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 0
    print("CITY DEATH:", ("PASSED, all loot came back after death, respawn, a restart and the way back", "FAILED", "INCOMPLETE")[code])
    print("RELEASE: BLOCKED. One death on one street. The way back was a teleport")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
