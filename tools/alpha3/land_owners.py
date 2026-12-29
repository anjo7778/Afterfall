"""Decides from one save what the log of the storage check had to leave open. Two processes, one step, no new game code. Read-only.

After city_reconcile.py, 24 places of run 52525812297 stay open. Its save is gone, and the log cannot decide them:
- The game makes bubble columns without announcing them, so no history shows the magma block. A save does.
- The owner report never looked at the explored land around the site.
- For a building block without an owner, the log names the direction, but not the place.

judge ROOT --exits A B   A stopped game directory after the first two processes of alpha3-city-home.sh. Requires nbtlib 2.0.4.
    STRICT  explore_places.py for this step, unchanged, without the two blocks that the player placed
    SITE    the owner report as in home_check.py
    LAND    the same report for each chunk of the explored land that was finished in both copies
  Where building material without an owner is in sight, both reports also name its exact place and the nearest piece of a mine.

This says something about its own save only. The 24 places and the failed verdict of the earlier run stay as they are.
Exit 1 a process failed or one report shows possible damage, 2 one has something open, 0 neither. No exit is a release.
"""
import argparse
from pathlib import Path
from unittest import mock

import explore_check
import explore_far_check
from explore_interiors import SIDES
import explore_places
import home_check
from reopen_check import check_log
import save_check
import structure_trace
from structure_trace import NOTHING, WOOD, material
import tile_owner

STEP = 1, 2
KNOWN_FILLED, KNOWN_SAVES = tile_owner.judge_filled, structure_trace.judge_saves


def away(pos, box):
    """How many blocks a place lies outside a box, along the worst axis."""
    return max(max(box[i] - pos[i], pos[i] - box[i + 3], 0) for i in range(3))


def judge_filled(pos, look, pieces):
    """The same verdict, with the exact place of each building block that nobody owns."""
    result, text = KNOWN_FILLED(pos, look, pieces)
    if result not in ("INSIDE", "BETWEEN"):
        return result, text
    mines = [(piece, box) for start, piece, box in pieces if start in WOOD]
    for side in SIDES:
        block, at = structure_trace.ray(pos, side, look)
        if block in (NOTHING, "no end") or not material(block) or structure_trace.owner(at, block, pieces):
            continue
        near = min(mines, key=lambda row: away(at, row[1]), default=None)
        text += f"; {block} at {at} has no owner, " + (
            f"nearest mine piece {near[0]} {near[1]} is {away(at, near[1])} blocks away" if near else "and the save holds no mine")
    return result, text


def land_chunks(root):
    """The explored land that both copies hold finished. Unfinished land has no earlier state to compare."""
    east = {stop for trip in explore_far_check.TRIPS.values() for stop in trip}
    land = set().union(*map(explore_check.area, east)) - explore_check.area(0)
    for number in STEP:
        land &= save_check.full_chunks(root / "copies" / str(number)).keys()
    return land


def owners(root):
    """home_check.tiles for the site, then for the land. Return both exits."""
    codes, land = [], land_chunks(root)
    print(f"Explored land that is finished in both copies: {len(land)} chunks")

    def site_step(folder, step):
        return KNOWN_SAVES(folder, step) if step == STEP else 0

    def land_step(folder, step):
        if step != STEP:
            return 0
        if not land:
            print("MISSING No explored land is finished in both copies")
            return 2
        with mock.patch.object(explore_check, "area", return_value=land):  # The report takes this for its chunks. It says "site".
            return KNOWN_SAVES(folder, step)

    for label, judge_step in (("SITE", site_step), ("LAND", land_step)):
        print(f"##### {label}")
        with (mock.patch.object(structure_trace, "judge_saves", judge_step), mock.patch.object(tile_owner, "judge_filled", judge_filled)):
            codes.append(home_check.tiles(root))
    return codes


def strict(root):
    home = home_check.read_home(root)
    changed = home_check.without_home(home, []) if home else explore_places.changed
    print("##### STRICT")
    with mock.patch.multiple(explore_places, STEPS=(STEP,), changed=changed):
        return explore_places.judge(root)


def judge(root, exits):
    """Return what went wrong with the run itself, then the exits of the three reports, and 2 or 0 for other errors in the logs."""
    failures, noted = [], False
    for number, code in zip(STEP, exits):
        path = root / f"logs/part{number}.log"
        log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
        problems, review = check_log(log, code, "zct", [number], f"DONE pass={number}")
        failures += [f"Process {number}: {problem}" for problem in problems]
        noted |= bool(review)
        for problem in review:
            print(f"INCOMPLETE Process {number}: {problem}")
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    if not all((root / f"copies/{number}/level.dat").is_file() for number in STEP):
        return failures + ["Not both saves exist, so nothing was compared"], []
    try:
        return failures, [strict(root), *owners(root), 2 if noted else 0]
    except (AttributeError, IndexError, KeyError, OSError, TypeError, ValueError) as problem:
        return failures + [f"The saves could not be compared: {problem!r}"], []


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exits", type=int, nargs=2, required=True, metavar=("FIRST", "SECOND"))
    args = parser.parse_args(argv)
    failures, codes = judge(args.root, args.exits)
    for problem in failures:
        print("FAIL", problem)
    print("EXITS:", ", ".join(f"{label} {code}" for label, code in zip(("strict", "site owners", "land owners", "logs"), codes)) or "nothing was judged")
    print("RELEASE: BLOCKED. A diagnosis of this save only. No earlier verdict changes")
    return 1 if failures or 1 in codes else max(codes)


if __name__ == "__main__":
    raise SystemExit(main())
