"""Judge the three stopped copies made by ReopenCheck.java: fresh save, first reopen, second reopen.

Scope zct is the baseline with ZCT Cities alone at Calvale. It says nothing about vehicles, Create or glue.
Scope full is the vehicle base with all seven mods, where vehicle glue is required.
Read-only. Exit 0 pass, 1 failure, 2 incomplete evidence that needs a person. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import compare
import save_check
from verify_vehicles import PARTS, vehicle_parts
from visit_watch import ERROR, REGISTRATION

PASSES = 3
CHUNKS = 81
PROFILE_SCREEN = "com.jamjoy.zctcities.mod.client.GraphicsProfiles$PickScreen"
SCOPES = {
    # Two rooms and 20 containers, the same in earlier trials with ZCT alone and with Create added.
    "zct": {"site": "calvale", "loot": {"office": 18, "shop": 2}, "glue": False, "parts": None, "mods": (),
            "engines": 0,
            "boxes": [(3184, 68, -1937, 3193, 71, -1929), (3241, 87, -1917, 3247, 90, -1911)]},
    "full": {"site": "military", "loot": {"vehicle": 14, "medical": 7, "industrial": 8}, "glue": True,
             "parts": PARTS,
             # The seven files bring eight of these, because Create Aeronautics bundles Simulated.
             "mods": ("zct_cities", "create", "railways", "createbigcannons", "ritchiesprojectilelib", "simulated",
                      "aeronautics", "sable"),
             "engines": 2,  # Hosted run 52208521786 showed two whose BurnTime changed on each reopen.
             "boxes": [(1793, 66, 6877, 1805, 74, 6909), (1826, 67, 6880, 1857, 75, 6925)]},
}
# Each of these means that generated content was dropped, whatever the log level.
LOOT_ERROR = "Couldn't parse element"
LOST = ("Tried to load invalid item", "Unknown registry key", "No component with type", "Skipping Entity with id",
        LOOT_ERROR)
# Content of these mods cannot load in the baseline, because the mods are deliberately absent.
ABSENT = ("create:", "railways:", "createbigcannons:", "simulated:")
HARMLESS = ("Error while loading the narrator",)  # Runners have no speech library.
ENGINE = "simulated:portable_engine"
FUEL = re.compile(r"AF_ZCT_SAVE fuel pass=(\d+) when=(\w+) time=(\d+) pos=(-?\d+),(-?\d+),(-?\d+) burn=(\S+)")


def check_log(log, code, scope="full", passes=range(1, PASSES + 1), done=f"DONE passes={PASSES}"):
    """Return the failures and the lines that need review. The restart check has one pass in each log."""
    failures, review = [], []
    lines = [line.strip() for line in log.splitlines()]
    if any(f"AF_ZCT_SAVE start scope={scope} screen={PROFILE_SCREEN}" in line for line in lines):
        print("NOTE The world was started from ZCT's first-run screen. No graphics profile was chosen")
    if log.count("AF_ZCT_SAVE start scope=") != 1 or f"AF_ZCT_SAVE start scope={scope} " not in log:
        failures.append(f"The log does not show one start with scope {scope}")
    errors = [line for line in lines if ERROR.search(line)]
    if any(marker in line for line in errors for marker in REGISTRATION):
        failures.append(f"Mod registration failed, so there was no world to check. First error: {errors[0][:300]}")
    if code:
        failures.append(f"The client exited with {code}")
    lost = [line for line in lines if any(marker in line for marker in LOST)]
    if scope == "zct":
        # Broken loot is never excused, whichever mod it names.
        absent = [line for line in lost if LOOT_ERROR not in line and any(name in line for name in ABSENT)]
        if absent:
            print(f"SCOPE {len(absent)} lines about content of mods that are absent on purpose, "
                  f"first: {absent[0][:300]}")
        lost = [line for line in lost if line not in absent]
    if lost:
        failures.append(f"{len(lost)} lines report lost content, first: {lost[0][:300]}")
    for number in passes:
        for marker in (f"AF_ZCT_SAVE ready pass={number} chunks={CHUNKS}", f"AF_ZCT_SAVE copied pass={number}"):
            if log.count(marker) != 1:
                failures.append(f"Expected once in the log: {marker}")
    if log.count(f"AF_ZCT_SAVE {done}") != 1:
        failures.append("The visits did not finish")
    other = [line for line in errors if not any(marker in line for marker in (*HARMLESS, *LOST, *REGISTRATION))]
    if other:
        review.append(f"{len(other)} other error lines, first: {other[0][:300]}")
    return failures, review


def engines(world, boxes):
    """Map the position of each portable engine in the boxes to its chunk's save time and its BurnTime."""
    found = {}
    for _, raw in save_check.records(world / "region"):
        if ENGINE.encode() not in raw:
            continue
        chunk = save_check.parse(raw)
        for entity in chunk.get("block_entities", []):
            pos = save_check.position(entity)
            if str(entity["id"]) == ENGINE and any(
                    all(low <= v <= high for low, v, high in zip(box[:3], pos, box[3:])) for box in boxes):
                burn = entity.get("BurnTime")
                found[pos] = int(chunk["LastUpdate"]), None if burn is None else float(burn)
    return found


def check_fuel(log, saves, least):
    """Tell fuel used while the world ran from fuel that a reopen reset or lost.

    A reopened engine must load exactly the value in the save. After that its value may only fall, by at most one
    per game tick. One extra tick is allowed per step, because chunks load and save in the middle of a tick.
    A save that is older than the last live value is not judged here. fuel_continuity.py is the gate for that.
    """
    failures, review, samples = [], [], {}
    for number, when, time, x, y, z, burn in FUEL.findall(log):
        samples.setdefault((int(number), (int(x), int(y), int(z))), []).append(
            (int(time), None if burn == "absent" else float(burn), when))
    for number, (before, after) in enumerate(zip(saves, saves[1:]), 1):
        judged = 0
        for pos in sorted(before.keys() & after.keys()):  # A missing engine already fails the building check.
            seen = samples.get((number + 1, pos), [])
            saved, (time, burn) = before[pos][1], after[pos]
            print(f"Fuel, reopen {number}, engine {pos}: saved {saved} at {before[pos][0]}, "
                  + ", ".join(f"{when} {value} at {at}" for at, value, when in seen) + f", saved {burn} at {time}")
            if ([when for _, _, when in seen] != ["loaded", "ready", "held"]
                    or None in (saved, burn, *(value for _, value, _ in seen))):
                review.append(f"Reopen {number}: incomplete fuel record for the engine at {pos}")
                continue
            judged += 1
            if seen[0][1] != saved:
                failures.append(f"Reopen {number}: engine at {pos} was saved with BurnTime {saved} "
                                f"but loaded with {seen[0][1]}")
            # A chunk may have been written before the last sample, so the saved value is placed by its own time.
            rows = sorted([*seen, (time, burn, "saved")], key=lambda row: (row[0], -row[1]))
            for (t0, v0, _), (t1, v1, when) in zip(rows, rows[1:]):
                if v1 > v0:
                    failures.append(f"Reopen {number}: BurnTime of the engine at {pos} rose from {v0} to {v1} ({when})")
                elif v0 - v1 > t1 - t0 + 1:
                    failures.append(f"Reopen {number}: engine at {pos} lost {v0 - v1} BurnTime in {t1 - t0} ticks ({when})")
        if judged < least:
            review.append(f"Reopen {number}: fuel judged for {judged} engines, expected at least {least}")
    return failures, review


def check_saves(copies, scope="full", log=""):
    """Compare each copy with the next, after proving that the first one holds the known site."""
    failures, review = [], []
    expected = SCOPES[scope]
    entities = []
    _, loot = compare.sample(copies[0], expected["site"], entities=entities)
    kinds = dict(Counter(row[3].rsplit("/", 1)[-1] for row in loot))
    print(f"Fresh save, unopened containers at {expected['site']}", kinds)
    if kinds != expected["loot"]:
        failures.append(f"The fresh site differs from the earlier trials: expected {expected['loot']}, found {kinds}")
    if expected["parts"]:
        parts = dict(vehicle_parts(entities))
        print("Fresh save, vehicle parts with their items", parts)
        if parts != expected["parts"]:
            failures.append(f"Vehicle parts differ from the earlier trials: expected {expected['parts']}, found {parts}")
    if expected["mods"]:
        import nbtlib

        listed = nbtlib.load(copies[0] / "level.dat").get("fml", {}).get("LoadingModList", [])
        versions = {str(mod["ModId"]): str(mod["ModVersion"]) for mod in listed}
        print("Fresh save, trial mods", {name: versions.get(name) for name in expected["mods"]})
        absent = [name for name in expected["mods"] if name not in versions]
        if absent:
            failures.append(f"Mods missing from the fresh save: {absent}")
    if expected["glue"] and not save_check.glue(copies[0]):
        review.append("No vehicle glue found in the fresh save, so glue was not checked")
    for number, (before, after) in enumerate(zip(copies, copies[1:]), 1):
        print(f"--- Reopen {number}: copy {number} against copy {number + 1}")
        failures += [f"Reopen {number}: {problem}"
                     for problem in save_check.check(before, after, expected["boxes"])]
    if expected["engines"]:
        fuel = check_fuel(log, [engines(copy, expected["boxes"]) for copy in copies], expected["engines"])
        failures += fuel[0]
        review += fuel[1]
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs and copies")
    parser.add_argument("--scope", choices=SCOPES, required=True, help="Mods that were installed")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    if args.scope == "zct":
        print("BASELINE SCOPE: ZCT Cities alone. Vehicles, Create blocks and vehicle glue are NOT covered")
    path, log = args.root / "logs/latest.log", ""
    if path.is_file():
        log = path.read_text(encoding="utf8", errors="replace")
        failures, review = check_log(log, args.exit, args.scope)
    else:
        failures, review = ["No client log, so the game did not start"], []
    copies = [args.root / "copies" / str(number) for number in range(1, PASSES + 1)]
    if all((copy / "level.dat").is_file() for copy in copies):
        try:
            results = check_saves(copies, args.scope, log)
        except (KeyError, OSError, ValueError) as problem:
            results = [f"The saves could not be compared: {problem!r}"], []
        failures += results[0]
        review += results[1]
    else:
        failures.append("Not all three saves exist, so none were compared")
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print(f"PASS scope {args.scope}: one hosted single-player world and two reopens. "
          "REVIEW lines, if any, are not judged")
    if SCOPES[args.scope]["engines"]:
        print("This does not show that engine fuel was saved up to date. See the separate fuel continuity report")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
