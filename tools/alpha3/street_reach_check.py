"""Can a zombie on the streets of Calvale walk to the player? NeoForge 21.1.262, gun mods, two processes.

The night on two streets is the unchanged one of city_street_check.py, whose verdict is printed and counted as before.
StreetReach.java adds one question to Minecraft's own path finder: does a way lead to the player from
STREET, INDOORS, BELOW, ABOVE  places 24 to 32 blocks away where a zombie could spawn, evenly sampled
NEAR, FAR                      controls. Some near places must reach the player. No far one can, as a zombie walks 35 blocks at most
zombies                        the places where the real zombies nearby stand

Usage: street_reach_check.py judge ROOT --exits A B. Read-only. Requires nbtlib 2.0.4.
The shares have no target, so they cannot fail. Exit 1 the street check failed, 2 something is incomplete, or no zombie could reach the
player along a street, else 0. No exit is a release.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import city_night_check
import city_street_check

BEGIN = re.compile(r"AF_ZCT_REACH begin x=(-?\d+) y=(-?\d+) z=(-?\d+) missing=(\d+) follow=(\d+) (.+)")
AT = re.compile(r"AF_ZCT_REACH at=(\w+) x=(-?\d+) y=(-?\d+) z=(-?\d+) reach=(true|false) steps=(\d+) end=(\S+)")
END = re.compile(r"AF_ZCT_REACH end asked=(\d+)")
ZOMBIES = re.compile(r"AF_ZCT_REACH zombies=(\S+)")
GROUPS = {"near": "control, 6 to 12 blocks away", "far": "control, 40 to 48 blocks away", "street": "under open sky at street height",
          "indoors": "under a roof at street height", "below": "further below", "above": "further above"}
PLACES = "street", "indoors", "below", "above"
FOLLOW = 35  # Minecraft's own value. The controls depend on it.
LEAST = 20  # Street places needed for a share.


def read(log):
    """Return for each stop its begin lines, asked places, end lines and records of real zombies."""
    found, stop = {}, None
    for line in log.splitlines():
        if match := city_night_check.STOP.search(line):
            stop = found[match[1]] = {"begin": [], "at": [], "end": [], "zombies": []}
        elif "AF_ZCT_NIGHT end" in line:
            stop = None
        elif stop is None:
            continue
        elif match := BEGIN.search(line):
            sizes = {key: tuple(map(int, value.split(","))) for key, value in (part.split("=") for part in match[6].split())}
            stop["begin"].append((tuple(map(int, match.groups()[:3])), int(match[4]), int(match[5]), sizes))
        elif match := AT.search(line):
            end = None if match[7] == "-" else tuple(map(int, match[7].split(",")))
            stop["at"].append((match[1], tuple(map(int, match.groups()[1:4])), match[5] == "true", int(match[6]), end))
        elif match := END.search(line):
            stop["end"].append(int(match[1]))
        elif match := ZOMBIES.search(line):
            stop["zombies"].append([tuple(row.split(":")) for row in match[1].split(";")] if match[1] != "-" else [])
    return found


def check_stop(stop, data):
    """Print the shares of one street and return what makes them unusable."""
    if len(data["begin"]) != 1 or len(data["end"]) != 1:
        return [f"{stop}: the places were not asked exactly once, {len(data['begin'])} starts and {len(data['end'])} ends"]
    player, missing, follow, sizes = data["begin"][0]
    asked = Counter(row[0] for row in data["at"])
    if sizes.keys() != GROUPS.keys() or any(asked[key] != sizes[key][1] for key in sizes) or data["end"][0] != len(data["at"]):
        return [f"{stop}: asked {dict(asked)}, but the start says {sizes}"]
    review, open_ways, reached = [], {}, Counter(row[0] for row in data["at"] if row[2])
    if missing:
        review.append(f"{stop}: {missing} chunks around the player were not loaded")
    if follow != FOLLOW:
        review.append(f"{stop}: a zombie walks {follow} blocks here, not {FOLLOW}. The distances of the controls do not fit")
    print(f"--- Ways to the player on {stop} at {player}, a zombie walks up to {follow} blocks")
    for key, text in GROUPS.items():
        places, sample = sizes[key]
        steps = sorted(row[3] for row in data["at"] if row[0] == key and row[2])
        print(f"  {text}: {places} places, {sample} asked, {reached[key]} reach the player"
              + (f", {reached[key] / sample:.0%}" if sample else "") + (f", {steps[len(steps) // 2]} steps in the middle case" if steps else ""))
        if key in PLACES:
            open_ways[key] = places * reached[key] / sample if sample else 0
    total = sum(open_ways.values())
    print("  Estimate for all these places 24 to 32 blocks away that lead to the player:",
          ", ".join(f"{key} {value:.0f} ({value / total:.0%})" for key, value in open_ways.items()) if total else "none")
    ends = Counter(row[4] for row in data["at"] if row[0] == "street" and not row[2])
    print("  Where failed ways from the street end most often:", ", ".join(f"{pos} {count}x" for pos, count in ends.most_common(5)) or "none failed")

    if not reached["near"]:
        review.append(f"{stop}: not even one of {asked['near']} near places reaches the player, so the method is not proven here")
    if not asked["far"] or reached["far"]:
        review.append(f"{stop}: {reached['far']} of {asked['far']} far places reach the player. Needs at least one place, and none that reaches")
    if asked["street"] < LEAST:
        review.append(f"{stop}: only {asked['street']} places on the street to ask, needs {LEAST}")
    elif not reached["street"]:
        review.append(f"{stop}: no way along the street leads to the player. The ends above show where to look")

    if not data["zombies"]:
        review.append(f"{stop}: no records of real zombies")
    real = {}
    for name, height, sky, reach in (row for rows in data["zombies"] for row in rows):
        place = "on the street" if sky == "true" and abs(int(height)) <= city_street_check.LEVEL else "elsewhere"
        real.setdefault(place, {}).setdefault(name, []).append(reach == "true")
    for place in ("on the street", "elsewhere"):
        ways = real.get(place, {})
        print(f"  Real zombies within {follow} blocks {place}: {len(ways)} different ones, {sum(map(any, ways.values()))} with a way to the player at some time")
    return review


def check_reach(log):
    found, review = read(log), []
    if tuple(found) != city_street_check.STOPS:
        review.append(f"Expected the streets {city_street_check.STOPS}, found {tuple(found)}")
    for stop, data in found.items():
        review += check_stop(stop, data)
    return review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    command = parser.add_subparsers(dest="command", required=True).add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exits", type=int, nargs=2, required=True, metavar=("FIRST", "SECOND"))
    args = parser.parse_args(argv)
    street = city_street_check.main(["judge", str(args.root), "--exits", *map(str, args.exits)])
    path = args.root / f"logs/part{city_street_check.PART}.log"
    review = check_reach(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
    for problem in review:
        print("INCOMPLETE", problem)
    print("STREET REACH:", "INCOMPLETE" if review else "complete, zombies can walk to the player along both streets")
    print(f"EXITS: city streets {street}, street reach {2 if review else 0}. RELEASE: BLOCKED. The shares have no target")
    return street or (2 if review else 0)


if __name__ == "__main__":
    raise SystemExit(main())
