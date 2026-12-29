"""Does a zombie in Calvale walk to the player, hit and wound, and does the wound survive a full restart? NeoForge 21.1.262, gun mods.

CityEncounter.java made one save in two processes. The rules here are those of Wounds.java: a zombie's hit of 2 or more opens a wound of
60 seconds, which runs down only while the player is in the world.

Usage: city_encounter_check.py ROOT --exits A B. Read-only. Requires nbtlib 2.0.4.
Exit 0 pass, 1 failure, 2 incomplete, for example no hit. Whether the hit also infects is chance, so it is only printed. No exit is a release.
"""
import argparse
from pathlib import Path
import re

from reopen_check import check_log
import same_save_guns

EVENT = re.compile(r"AF_ZCT_ENCOUNTER (place|chase|hit|stop|left|loaded|closed|end) (.+)")
BLEEDING, INFECTION = "afterfall:bleeding_seconds_v1", "afterfall:infection_seconds_v1"
DURATION = 60
CLOSE = 24
SLACK = 2  # Seconds between two records of the same moment.


def read(log):
    found = {}
    for kind, text in EVENT.findall(log):
        found.setdefault(kind, []).append(dict(part.split("=", 1) for part in text.split() if "=" in part))
    return found


def disk(world):
    """The player's timers in a stopped save."""
    import nbtlib

    data = nbtlib.load(world / "level.dat")["Data"]["Player"].get("NeoForgeData", {})
    return {"bleeding": int(data.get(BLEEDING, 0)), "infection": int(data.get(INFECTION, 0))}


def fell(label, before, after, most=SLACK):
    """A timer may only fall, and by no more than the time that passed."""
    return [f"{label}: {key} went from {before[key]} to {after[key]} seconds" for key in ("bleeding", "infection")
            if not 0 <= int(before[key]) - int(after[key]) <= most]


def check_chase(events):
    """Return the failures and what is missing in the first process."""
    for row in events.get("chase", []):
        print(f"  after {int(row['ticks']) / 20:.0f} s: {row['distance']} blocks away at ({row['x']}, {row['y']}, {row['z']}), "
              + ("follows the player" if row["target"] == "true" else "has no target"))
    for row in events.get("stop", []):
        return [], [f"No encounter: {row}. The lines above show how far the zombie came"]
    if any(len(events.get(kind, [])) != 1 for kind in ("place", "hit", "left")):
        return [], ["The first process has no complete record of place, hit and end"]
    place, hit, left = (events[kind][0] for kind in ("place", "hit", "left"))
    print(f"Zombie placed {place['distance']} blocks away, way of {place['steps']} steps, {place['places']} possible places")
    print(f"Hit after {int(hit['ticks']) / 20:.0f} s with {hit['damage']}, health {hit['health']}, bleeding {hit['bleeding']} s, "
          f"infection {hit['infection']} s" + ("" if int(hit["infection"]) else ", which is left to chance"))
    failures, review = [], []
    if int(place["distance"]) < CLOSE:
        review.append(f"The zombie started only {place['distance']} blocks away")
    if hit["own"] != "true":
        review.append("Something else hurt the player first")
    elif float(hit["damage"]) < 2:
        review.append(f"A hit of {hit['damage']} opens no wound")
    elif int(hit["bleeding"]) not in (DURATION, DURATION - 1):
        failures.append(f"A hit of {hit['damage']} left {hit['bleeding']} seconds of bleeding, expected {DURATION}")
    if left["alive"] != "true":
        failures.append("The player died after one hit")
    return failures, review


def check_restart(left, first, events, second):
    """The wound across the stopped save and the new process, until it has closed."""
    if any(len(events.get(kind, [])) != 1 for kind in ("loaded", "closed", "end")):
        return [], ["The second process has no complete record"]
    loaded, end, closed = events["loaded"][0], events["end"][0], int(events["closed"][0]["time"])
    print(f"Bleeding: left {left['bleeding']}, saved {first['bleeding']}, loaded {loaded['bleeding']}, at the end {end['bleeding']}, saved {second['bleeding']}")
    print(f"Infection: left {left['infection']}, saved {first['infection']}, loaded {loaded['infection']}, at the end {end['infection']}, "
          f"saved {second['infection']}")
    failures = fell("Saving", left, first) + fell("Full restart", first, loaded)
    if not first["bleeding"]:
        return failures, ["No wound was left to carry over"]
    passed = (int(end["time"]) - int(loaded["time"])) / 20
    failures += fell("Second process", loaded, end, max(passed, 0) + SLACK)
    if end["alive"] != "true":
        failures.append("The player died of one wound")
    if closed < 0 or int(end["bleeding"]) or second["bleeding"]:
        failures.append("The wound did not close")
    elif abs((seconds := (closed - int(loaded["time"])) / 20) - int(loaded["bleeding"])) > SLACK:
        failures.append(f"The wound closed after {seconds:.0f} s, but {loaded['bleeding']} s were left")
    return failures, []


def judge(root, codes):
    logs = []
    for number in (1, 2):
        path = root / f"logs/part{number}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
    failures, review = map(list, check_log(logs[0], codes[0], "zct", [1], "DONE pass=1"))
    events = read(logs[0])
    result = check_chase(events)
    failures += result[0]
    review += result[1]
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    if failures or "hit" not in events:
        return failures, review + ["The second process was not judged"]
    result = check_log(logs[1], codes[1], "zct", [2], "DONE pass=2")
    failures += result[0]
    review += result[1]
    copies = [root / "copies" / str(number) for number in (1, 2)]
    if not all((copy / "level.dat").is_file() for copy in copies):
        return failures + ["Not both saves exist"], review
    for copy in copies:
        failures += same_save_guns.check_profile(copy)
    if "left" in events:
        result = check_restart(events["left"][0], disk(copies[0]), read(logs[1]), disk(copies[1]))
        failures += result[0]
        review += result[1]
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs and copies")
    parser.add_argument("--exits", type=int, nargs=2, required=True, metavar=("FIRST", "SECOND"))
    args = parser.parse_args(argv)
    failures, review = judge(args.root, args.exits)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 0
    print("CITY ENCOUNTER:", ("PASSED, one zombie walked, hit and wounded, and the wound survived a full restart", "FAILED", "INCOMPLETE")[code])
    print("RELEASE: BLOCKED. One placed zombie on one street. No gun was fired, and the number of zombies is not judged")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
