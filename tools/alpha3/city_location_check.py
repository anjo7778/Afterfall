"""Does the start place that Phase 1 proposes in Calvale fit, and is the lane beside it a real city street where zombies can spawn?

CityLocation.java made one new world with seed 3770 on NeoForge 21.1.262 with the gun mods, and only looked. Zombies are not counted here.
That needs a night with a player, and Phase 1 owns the choice of the place.

Usage: city_location_check.py ROOT --exit CODE. Read-only. Requires nbtlib 2.0.4.
Exit 0 the place and the lane fit, 1 the run failed or the generator did not make the known town, 2 a record is missing,
3 the run is good, but the proposal does not fit. No exit is a release.
"""
import argparse
from pathlib import Path
import re

from explore_places import terrain
from reopen_check import check_log
import same_save_guns

EVENT = re.compile(r"AF_ZCT_LOCATION (control|world|column|floor|arrival|ring) (.+)")
WORLD = "zct-location"
START = 3186, 68, -1860
LANE, LANE_Z = range(3153, 3161), -1856
INNER, OUTER = 28, 45
BARREL, STREET_TOP = "zct:tier/common/shop", 76  # As in compare.py and in run 52515643372.


def read(log):
    found = {}
    for kind, text in EVENT.findall(log):
        found.setdefault(kind, []).append(dict(part.split("=", 1) for part in text.split() if "=" in part))
    return found


def check_start(columns, floors):
    """Return why the start place does not fit."""
    column, rows = columns["start", START[0]], [row for row in floors if row["name"] == "start"]
    print(f"Start {START}: highest surface {column['top']} on {column['block']}, in a city tile {column['city']}")
    for row in rows:
        print(f"  floor at y {row['y']} on {row['block']}, open sky {row['sky']}, block light {row['light']}")
    wrong = []
    if column["city"] != "true":
        wrong.append("The start place lies in no ZCT city tile")
    if not any(int(row["y"]) == START[1] for row in rows):
        wrong.append(f"Nobody can stand at {START}. Floors in this column: {[int(row['y']) for row in rows]}")
    return wrong


def refusal(row):
    """Why a zombie could not spawn on this floor of the lane or not walk to the start, or None."""
    if row["sky"] != "true":
        return "under a roof"
    if terrain(row["block"]):
        return f"not paved, {row['block']}"
    if int(row["light"]):
        return f"lit, {row['light']}"
    if row["zombies"] != "true":
        return "no zombies in this land's list"
    if not INNER <= float(row["distance"]) <= OUTER:
        return f"{row['distance']} blocks away"
    return None if row["reach"] == "true" else "no way to the start"


def check_lane(columns, floors):
    good, wrong = [], []
    print(f"Lane x {LANE[0]} to {LANE[-1]}, z {LANE_Z}:")
    for x in LANE:
        column, rows = columns["lane", x], [row for row in floors if row["name"] == "lane" and int(row["x"]) == x]
        verdicts = {int(row["y"]): refusal(row) if column["city"] == "true" else "in no ZCT city tile" for row in rows}
        good += [x] if None in verdicts.values() else []
        print(f"  x {x}: highest surface {column['top']} on {column['block']}; "
              + ("; ".join(f"y {y} on {row['block']}, {row['distance']} away: {verdicts[y] or 'FITS'}" for y, row in zip(verdicts, rows)) or "no floor"))
    print(f"  {len(good)} of {len(LANE)} columns fit: {good}")
    if not good:
        wrong.append("No column of the lane is a dark, paved place under open sky at the right distance with a way to the start")
    return wrong


def judge(root, code):
    path = root / "logs/part1.log"
    log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
    failures, review = map(list, check_log(log, code, "zct", [1], "DONE pass=1"))
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    world = root / "saves" / WORLD
    if (world / "level.dat").is_file():
        failures += same_save_guns.check_profile(world)
    else:
        failures.append("There is no save")
    events = read(log)
    columns = {(row["name"], int(row["x"])): row for row in events.get("column", [])}
    if (any(len(events.get(kind, [])) != 1 for kind in ("control", "world", "arrival", "ring"))
            or columns.keys() != {("start", START[0])} | {("lane", x) for x in LANE}):
        return failures, review + ["The record of the place is not complete"], []
    control, spawn, arrival, ring = (events[kind][0] for kind in ("control", "world", "arrival", "ring"))
    print(f"Known places: barrel {control['barrel']}, second street at y {control['street_top']} on {control['street_block']}")
    if control["barrel"] != BARREL or int(control["street_top"]) != STREET_TOP:
        failures.append(f"The generator did not make the known town: {control}. The place cannot be judged")
        return failures, review, []
    floors = events.get("floor", [])
    wrong = check_start(columns, floors) + check_lane(columns, floors)
    print(f"Open floors under the sky {INNER} to {OUTER} blocks away in the city, streets and roofs: {ring['open']} of {ring['floors']}, "
          f"{ring['lit']} are lit. Most common: {ring['blocks']}")
    print(f"NOTE If only the world spawn is moved, Minecraft picks a column within {arrival['radius']} blocks and puts the player on its highest "
          f"surface: {arrival['same']} columns at the height of the start, {arrival['above']} higher, such as roofs, {arrival['below']} lower")
    print(f"The world spawn stayed where the game put it, {spawn['spawn_distance']} blocks away")
    return failures, review, wrong


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with its log and save")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    failures, review, wrong = judge(args.root, args.exit)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review), ("DOES NOT FIT", wrong)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 3 if wrong else 0
    print("CITY LOCATION:", ("FITS, a zombie can spawn on the lane and walk to the start", "FAILED", "INCOMPLETE", "DOES NOT FIT")[code])
    print("RELEASE: BLOCKED. No zombie was counted, and no player started there")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
