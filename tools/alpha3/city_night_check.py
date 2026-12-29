"""The first night in explored Calvale: zombies at three places, and whether the city stays the same. NeoForge 21.1.262, gun mods.

CityNight.java is the fourth process of the save that alpha3-explore-places.sh explored. The strict exploration check judges the
copies 1 to 3 before, and this never changes its verdict. Here copy 3 is compared with copy 4, after a night with monsters:
FAIL        lost or changed loot, containers, player items, entities with loot or known rooms, a crash or a failed run
INCOMPLETE  changed blocks that are not proven natural, unexplained entities, too few records, or no natural zombie at all
The numbers of zombies and the tick times are observations. There is no target yet, so none of them can pass or fail.

Usage: city_night_check.py ROOT --exit N. Read-only. Requires nbtlib 2.0.4.
Exit 0 complete record and nothing changed without a proven cause, 1 failure, 2 incomplete. No exit is a release.
"""
import argparse
from pathlib import Path
import re
from unittest import mock

import city_population_check as population
import entity_life
import explore_check
import explore_places
import loot_persist_check
from reopen_check import check_log
import same_save_guns
import save_check

PART = 4
STOPS = "shop", "upper", "land"
STOP = re.compile(r"AF_ZCT_NIGHT stop=(\w+) x=(-?\d+) y=(-?\d+) z=(-?\d+) on=(.+)")


def read(log):
    """Group the records of the population watcher by stop, without the first ones after each arrival."""
    found, places, stop, count = {}, {}, None, 0
    for line in log.splitlines():
        if match := STOP.search(line):
            stop, count = match[1], 0
            found[stop], places[stop] = [], (*map(int, match.groups()[1:4]), match[5])
        elif stop and "AF_ZCT_NIGHT end" in line:
            stop = None
        elif stop and (match := population.POP.search(line)):
            count += 1
            if count > population.SKIP:
                row = dict(zip(population.FIELDS, map(int, (match[2], *match.groups()[3:9]))))
                found[stop].append(row | {"ticks": [int(value) for value in match[10].split(",")]})
    return found, places


def check_population(log):
    """Judge only whether the record is complete."""
    review, (found, places) = [], read(log)
    if tuple(found) != STOPS:
        review.append(f"Expected the stops {STOPS}, found {tuple(found)}")
    for stop, rows in found.items():
        print(f"Stop {stop} at {places[stop][:3]} on {places[stop][3]}")
        if rows:
            population.report((PART, stop), rows)
        if len(rows) < population.LEAST:
            review.append(f"Stop {stop}: {len(rows)} usable records, needs {population.LEAST}")
        if any(not population.NIGHT[0] <= row["clock"] <= population.NIGHT[1] for row in rows):
            review.append(f"Stop {stop}: not all records are from the night")
        if any(not row["chunks"] or len(row["ticks"]) != 100 for row in rows):
            review.append(f"Stop {stop}: a record has no spawn chunks or not 100 tick times")
    if not any(row["natural"] for rows in found.values() for row in rows):
        review.append("No zombie spawned naturally, so this says nothing about a city with zombies")
    return review


def compare(root, log):
    """The city before and after the night, with the rules of the earlier checks."""
    before, after = (root / "copies" / str(number) for number in (PART - 1, PART))
    failures = same_save_guns.check_profile(after)
    failures += save_check.check(before, after, explore_check.BOXES)
    places = loot_persist_check.live(root, "1-fresh")[0].keys()
    failures += loot_persist_check.same("Night", *(loot_persist_check.disk(world, places) for world in (before, after)))
    if not places:
        failures.append("The first process recorded no containers")
    rows, review = entity_life.read_life(log, PART)
    *result, gone = explore_check.check_entities(PART - 1, before, after, rows)
    failures += result[0]
    review += result[1]
    for text in gone:
        print("EXPLAINED one by one above:", text)
    with mock.patch.object(explore_places, "STEPS", ((PART - 1, PART),)):
        code = explore_places.judge(root)
    if code:
        review.append("Blocks changed in the night that are near building material or not proven natural, see the places above")
    return failures, review


def judge(root, code):
    path = root / f"logs/part{PART}.log"
    log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
    failures, review = check_log(log, code, "zct", [PART], f"DONE pass={PART}")
    review += check_population(log)
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    if not all((root / f"copies/{number}/level.dat").is_file() for number in (PART - 1, PART)):
        return failures + ["The saves before and after the night do not both exist"], review
    try:
        found = compare(root, log)
    except (AttributeError, IndexError, KeyError, OSError, TypeError, ValueError) as problem:
        found = [f"The saves could not be compared: {problem!r}"], []
    return failures + found[0], review + found[1]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    failures, review = judge(args.root, args.exit)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 0
    print("CITY NIGHT:", ("complete, and the city stayed the same", "FAILED", "INCOMPLETE")[code])
    print("RELEASE: BLOCKED. The zombie numbers have no target. Tick times of a hosted runner do not stand for a player's computer")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
