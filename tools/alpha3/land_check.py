"""Do a player's things survive in city land that was generated later? One save, NeoForge 21.1.262, ZCT Cities and the gun mods.

Earlier checks opened, stored and dropped things only in the first 81 chunks. One save, three game processes:
1 is the first process of the exploration check: a new world, opened loot, some of it taken.
2 LandCheck.java goes to new land. It opens ZCT containers, stores a carried stack in each, takes one out, drops a stack and puts a
  helmet on an armor stand. It leaves until that land is unloaded, returns and opens the containers again.
3 finds everything after a restart, picks the stack up, takes the helmet and empties the containers.

prepare                   Write the trial fix for fresh loot. It covers three LesRaisins items whose data changes on the first reload.
judge ROOT --exits A B C  Read-only. Requires nbtlib 2.0.4. Everything is compared inside this one save.

Exit 0 passed, 1 something was lost, doubled or changed, or a run failed, 2 evidence is missing. Exit 0 is no release.
Changed blocks of the new land are not compared here. The exploration and city checks do that and keep their own verdicts.
"""
import argparse
from pathlib import Path
import re

import entity_life
from explore_check import BOXES, CENTER, RADIUS
import loot_limit_trial
from loot_persist_check import disk, live, same, units
from reopen_check import CHUNKS, check_log
import same_save_check
import same_save_guns
import save_check

REPO = Path(__file__).resolve().parents[2]
DERIVED = "build/alpha3-city-land/java/dev/afterfall/BloodPackReload.java"
REPLACED = (  # The trial for two kinds, extended by the molotov of explore_limit_trial.py.
    ("for the two kinds below", "for the three kinds below"),
    ('List.of("ThrowableId", "lrtactical:rgn")', 'List.of("ThrowableId", "lrtactical:rgn", "lrtactical:molotov")'),
    ("return data.getString(kind.get(0)).equals(kind.get(1))",
     "return kind.subList(1, kind.size()).contains(data.getString(kind.get(0)))"),
)
AWAY = re.compile(r"AF_ZCT_LAND away chunks=(\d+) land=(\d+) unloaded=(\d+)")
SHOWN = re.compile(r"(?:AF_ZCT_LAND|AF_BLOOD_PACK) .*")
THINGS = "item", "stand"
KEPT = "2-left", "2-back", "2-returned", "3-loaded"  # The player's things rest in the land at all these moments.
HELMET = "minecraft:iron_helmet"


def derive(source):
    source = loot_limit_trial.derive(source)
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The trial fix no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def read_held(root):
    """What LandCheck.java left behind: the land, two UUIDs and the containers. None if it found no place."""
    path = root / "live/held.txt"
    if not path.is_file():
        return None
    held = {"boxes": []}
    for words in map(str.split, path.read_text(encoding="utf8").splitlines()):
        if words[0] == "box":
            held["boxes"].append(tuple(map(int, words[1:])))
        else:
            held[words[0]] = words[1]
    return held


def live_things(root, moment):
    """The dropped stack and the stand as the game would have saved them at one moment."""
    import nbtlib

    paths = {name: root / f"live/{moment}-held/{name}.nbt" for name in THINGS}
    return {name: nbtlib.load(path) for name, path in paths.items() if path.is_file()}


def saved_things(world, held):
    """The same two in a stopped save, by UUID. Also return every entity that is saved twice."""
    found, repeated = same_save_check.read_entities(world)
    named = {entity_life.name(uuid): entity for uuid, (_, entity) in found.items()}
    return {name: named[held[name]] for name in THINGS if held[name] in named}, repeated


def load(name, entity):
    """All items that the dropped stack or the stand holds."""
    parts = [entity["Item"]] if name == "item" else [entity["ArmorItems"], entity["HandItems"]]
    return save_check.payloads(parts, False)


def brief(items):
    return [(name, count) for (_, name, _), count in items.items()]


def check_things(steps):
    """steps holds (moment, the two things) in order, up to the last moment before the player takes them."""
    failures, review = [], []
    first = steps[0][1]
    for name in THINGS:
        if name not in first:
            review.append(f"The {name} was not recorded when the player left")
            continue
        want = load(name, first[name])
        print(f"Left as {name}: {brief(want)}")
        if not want:
            review.append(f"The {name} held nothing")
        for moment, things in steps:
            if name not in things:
                failures.append(f"{moment}: the {name} is gone")
                continue
            got = things[name]
            print(f"  {moment}: at {save_check.plain(got['Pos'])}" + (f", age {int(got['Age'])}" if name == "item" else ""))
            if load(name, got) != want:
                failures.append(f"{moment}: the {name} changed from {brief(want)} to {brief(load(name, got))}")
    return failures, review


def conserved(label, before, after):
    return [] if before == after else [f"{label}: items not conserved, lost {brief(before - after)}, gained {brief(after - before)}"]


def check_items(root, held):
    """Follow every item from the first save to the last."""
    places = held["boxes"]

    def at(moment):
        containers, inventory = live(root, moment)
        return {pos: entity for pos, entity in containers.items() if pos in places}, inventory

    fresh, opened, left, back, returned, loaded, taken = map(at, (
        "2-fresh", "2-opened", "2-left", "2-back", "2-returned", "3-loaded", "3-taken"))
    saves = {number: disk(root / f"copies/{number}", places) for number in (1, 2, 3)}
    kept = {number: saved_things(root / f"copies/{number}", held) for number in (1, 2, 3)}
    failures = [f"Copy {number}: entity saved twice: {row}" for number, (_, repeated) in kept.items() for row in repeated]
    review = []
    if not places:
        review.append("No container was opened in the new land")
    if closed := [pos for pos in places if pos not in fresh[0] or not save_check.loot(fresh[0][pos])]:
        review.append(f"These containers were not recorded as unopened ZCT loot: {closed}")
    failures += [f"{moment}: container at {pos} has a loot table" for moment, side in (("Opening", opened), ("Return", back), ("Restart", loaded))
                 for pos, entity in side[0].items() if save_check.loot(entity)]

    # Trading in process 2. The dropped stack came from the player, the helmet was supplied.
    things = {moment: live_things(root, moment) for moment in KEPT}
    dropped = load("item", things["2-left"]["item"]) if "item" in things["2-left"] else save_check.payloads([], False)
    failures += same("First restart", ({}, saves[1][1]), ({}, fresh[1]))
    failures += conserved("Trading in the new land", units(opened[0], fresh[1] or []), units(left[0], left[1] or []) + dropped)
    stored = took = False
    for pos in places:
        a, b = (save_check.payloads(side[0][pos]) if pos in side[0] else save_check.payloads([]) for side in (opened, left))
        print(f"Container at {pos}: loot {brief(a)}, left with {brief(b)}")
        stored, took = stored or bool(b - a), took or bool(a - b)
    if not (stored and took):
        review.append(f"Not both ways were tested in the new land. Stored a stack: {stored}, took loot: {took}")

    for label, want, got in (("Leaving until the land was unloaded, and returning", left, back), ("Opening again", back, returned),
                             ("Second save", returned, saves[2]), ("Second restart", saves[2], loaded), ("Third save", taken, saves[3])):
        failures += same(label, want, got)
    result = check_things([(moment, things[moment]) for moment in KEPT[:3]] + [("copy 2", kept[2][0]), ("3-loaded", things["3-loaded"])])

    # Taking everything back in process 3.
    last = things["3-loaded"]
    everything = units(loaded[0], loaded[1] or [])
    for name in last:
        everything += load(name, last[name])
    failures += conserved("Taking everything back", everything, units(taken[0], taken[1] or []))
    if full := [pos for pos, entity in taken[0].items() if save_check.payloads(entity)]:
        failures.append(f"Taking everything back: not empty: {full}")
    helmets = sum(count for (_, name, _), count in units({}, taken[1] or []).items() if name == HELMET)
    if helmets != 1:
        failures.append(f"The player ends with {helmets} helmets instead of 1")
    end = kept[3][0]
    if "item" in end or "stand" not in end or load("stand", end["stand"]):
        failures.append(f"Copy 3 should hold only the empty stand, found {sorted(end)}")
    return failures + result[0], review + result[1]


def check_saves(root, held):
    copies = [root / f"copies/{number}" for number in (1, 2, 3)]
    failures, review = [problem for copy in copies for problem in same_save_guns.check_profile(copy)], []
    chunks = {(x // 16, z // 16) for x, _, z in held["boxes"]}
    first, second = (save_check.full_chunks(copy).keys() for copy in copies[:2])
    if old := sorted(chunks & first):
        review.append(f"This land was already finished in the first copy: {old}")
    if missing := sorted(chunks - second):
        failures.append(f"This land is not finished in the second copy: {missing}")
    x, z = CENTER
    land = {(x + int(held["land"]) + dx, z + dz) for dx in range(-RADIUS, RADIUS + 1) for dz in range(-RADIUS, RADIUS + 1)}
    print(f"Land {held['land']} chunks east: {len(land - first)} of {len(land)} chunks are new")
    # Every other container and both known rooms, in all finished chunks.
    failures += [f"Copy 1 to 2: {problem}" for problem in save_check.check(*copies[:2], BOXES)]
    failures += [f"Copy 2 to 3: {problem}" for problem in save_check.check(*copies[1:], BOXES, held["boxes"])]
    return failures, review


def judge(root, codes):
    failures, review, logs, held = [], [], [], read_held(root)
    for number, code in enumerate(codes, 1):
        path = root / f"logs/part{number}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
        for text in SHOWN.findall(logs[-1]):
            print(f"Process {number}: {text.strip()}")
        for line in logs[-1].splitlines():
            if held and "AF_ZCT_LIFE" in line and any(held[name] in line for name in THINGS):
                print(f"Process {number}: {line.strip()[:600]}")
        if number == 3 and held is None and not codes[1]:
            continue  # Without anything left in the land the third process is not started.
        result = check_log(logs[-1], code, "zct", [number], f"DONE pass={number}")
        failures += [f"Process {number}: {problem}" for problem in result[0]]
        review += [f"Process {number}: {problem}" for problem in result[1]]
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    if held is None:
        return failures, review + ["Nothing was left in new land, so nothing was tested"]
    trips = [tuple(map(int, row)) for row in AWAY.findall(logs[1])]
    if trips != [(CHUNKS, 0, CHUNKS)]:
        review.append(f"No proof that the whole land was unloaded while the player was away: {trips}")
    if not all((root / f"copies/{number}/level.dat").is_file() for number in (1, 2, 3)):
        return failures + ["Not all three saves exist"], review
    try:
        for found in (check_items(root, held), check_saves(root, held)):
            failures += found[0]
            review += found[1]
    except (AttributeError, IndexError, KeyError, OSError, TypeError, ValueError) as problem:
        failures.append(f"The saves could not be compared: {problem!r}")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / loot_limit_trial.FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}")
        return 0
    failures, review = judge(args.root, args.exits)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 0
    print("NEW LAND:", ("PASSED, loot, own items, a dropped stack and an armor stand over one real unloading and a restart",
                        "FAILED", "INCOMPLETE")[code])
    print("RELEASE: BLOCKED. One seed, one place, orderly exits, creative mode, no monsters, with the stack limit trial active")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
