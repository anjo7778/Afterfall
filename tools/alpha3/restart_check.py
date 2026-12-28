"""Judge one world across a full game restart: process 1 creates and saves it, process 2 opens it from disk.

Uses the rules of reopen_check.py, fuel_continuity.py and engine_fix_check.py unchanged, and adds two checks:
two separate game processes, and the stored cargo and parts of every block entity in the 25 chunks of the base.
Covers orderly exits only, not a crash or a killed process.
Read-only. Exit 0 pass, 1 failure, 2 incomplete evidence. Requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path
import re

import compare
import engine_fix_check
import fuel_continuity
import reopen_check
import save_check
from verify_vehicles import PARTS, vehicle_parts

FULL = reopen_check.SCOPES["full"]
PROCESS = re.compile(r"AF_ZCT_SAVE process part=(\d+) pid=(\d+) started=(\d+)")


def check_processes(logs):
    """The second game must be another process that started after the first one."""
    found = [PROCESS.findall(log) for log in logs]
    print("Processes, part, id and start time", found)
    if [[row[0] for row in rows] for rows in found] != [["1"], ["2"]]:
        return ["The logs do not show one process for each half"]
    (first,), (second,) = found
    if int(second[2]) <= int(first[2]):
        return ["The second half did not run in a later process"]
    return []


def check_cargo(before, after):
    """Every item, fluid and block material stored in the base must survive, also outside the two compared boxes."""
    sides = []
    for world in (before, after):
        entities = []
        compare.sample(world, FULL["site"], entities=entities)
        sides.append(entities)
    failures = []
    parts = dict(vehicle_parts(sides[1]))
    print("Vehicle parts with their items after the restart", parts)
    if parts != PARTS:
        failures.append(f"Vehicle parts after the restart: expected {PARTS}, found {parts}")
    old, new = ({save_check.position(entity): entity for entity in side} for side in sides)
    cargo = {pos: save_check.payloads(entity) for pos, entity in old.items()}
    print("Block entities with cargo or materials", sum(map(bool, cargo.values())),
          " stored units", sum(sum(items.values()) for items in cargo.values()))
    for pos, items in sorted(cargo.items()):
        if pos not in new or str(new[pos]["id"]) != str(old[pos]["id"]):
            failures.append(f"{old[pos]['id']} at {pos} missing or changed type")
        elif lost := items - save_check.payloads(new[pos]):
            failures.append(f"{old[pos]['id']} at {pos} lost {[(name, count) for (_, name, _), count in lost.items()]}")
    return failures


def judge(root, codes):
    paths = [root / "logs" / f"part{number}.log" for number in (1, 2)]
    copies = [root / "copies" / str(number) for number in (1, 2)]
    failures, review = [], []

    def add(label, result):
        for target, problems in zip((failures, review), result):
            target.extend(f"{label}: {problem}" for problem in problems)

    logs = [path.read_text(encoding="utf8", errors="replace") if path.is_file() else "" for path in paths]
    for number, (log, code) in enumerate(zip(logs, codes), 1):
        add(f"Process {number}", reopen_check.check_log(log, code, "full", [number], f"DONE part={number}"))
    add("Restart", (check_processes(logs), []))
    if not all((copy / "level.dat").is_file() for copy in copies):
        add("Restart", (["Not both saves exist, so nothing was compared"], []))
        return failures, review
    log = "\n".join(logs)
    try:
        add("Save", reopen_check.check_saves(copies, "full", log))
        add("Cargo", (check_cargo(*copies), []))
        saves = [reopen_check.engines(copy, FULL["boxes"]) for copy in copies]
        add("Fuel continuity", fuel_continuity.check(log, saves, FULL["engines"]))
    except (KeyError, OSError, ValueError) as problem:
        add("Restart", ([f"The saves could not be compared: {problem!r}"], []))
    add("Engine fuel fix", engine_fix_check.check(log, 2))
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs/part1.log, logs/part2.log and copies")
    parser.add_argument("--exits", type=int, nargs=2, required=True, metavar=("FIRST", "SECOND"),
                        help="Exit codes of the two clients")
    args = parser.parse_args(argv)
    failures, review = judge(args.root, args.exits)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print("PASS one hosted single-player world across a full game restart with orderly exits. "
          "REVIEW lines, if any, are not judged")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
