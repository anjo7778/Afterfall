"""Record natural zombies and server tick times at Calvale, with one opened container, in one single-player world.

The visits come from the frozen LootCheck.java with the few changes in REPLACED. The player is placed at one shop barrel
once and stands still. CityPopulationWatch.java only reads.
Visit 1 records at the world spawn, then in the city. Visit 2 reopens the world and records in the city again.

prepare              Write the changed copy of LootCheck.java.
judge ROOT --exit N  Check that the record is complete, judge the container with the rules of loot_persist_check.py, and print numbers.

The numbers are observations. There is no target for zombies or tick times yet, so none of them can pass or fail.
Exit 0 complete record and exact loot, 1 failure, 2 incomplete. Read-only. Requires nbtlib 2.0.4.
"""
import argparse
import math
from pathlib import Path
import re
from unittest import mock

import loot_persist_check
from reopen_check import SCOPES, check_log

REPO = Path(__file__).resolve().parents[2]
FROZEN = "src/loot/java/dev/afterfall/LootCheck.java"
DERIVED = "build/alpha3-city-population/java/dev/afterfall/LootCheck.java"
PASSES = 2
REPLACED = (
    ("PASSES = 3;", f"PASSES = {PASSES};"),
    ("SETTLE_TICKS = 40;", "SETTLE_TICKS = 1800;"),  # Stands still this long before and after the container.
    (" LIMIT = 480_000_000_000L;", " LIMIT = 900_000_000_000L;"),
    (".set(false, null);", ".set(true, null);"),  # Natural spawning.
    ("Difficulty.PEACEFUL", "Difficulty.NORMAL"),
    ("if (pass == 1) recordDataPacks(server);",
     "if (pass == 1) {\n                    recordDataPacks(server);\n"
     "                    level.setDayTime(13_000); // Nightfall, as with the time command.\n                }"),
    # One barrel with one bread in earlier runs, so the player is moved only once.
    ("for (int i = 0; i + 1 < places.size(); i += 2) TARGETS.add(places.get(i));",
     "for (var pos : places) if (pos.equals(new BlockPos(3186, 68, -1934))) TARGETS.add(pos);"),
)
NIGHT = 13_000, 23_000
SKIP = 3  # Records of 100 ticks after loading or arriving, while land around the player may still be generated.
LEAST = 12  # Records needed for each part.
PARTS = ((1, "spawn"), (1, "city"), (2, "city"))
POP = re.compile(r"AF_ZCT_POP visit=(\d+) clock=(\d+) place=(\w+) chunks=(\d+) monsters=(\d+) zombies=(\d+) natural=(\d+) "
                 r"near=(\d+) gap=(\d+) ticks=([\d,]+)")
READY = re.compile(r"AF_ZCT_SAVE ready pass=(\d+)")
FIELDS = "clock", "chunks", "monsters", "zombies", "natural", "near", "gap"
# What loot_persist_check.py misses when only one container is opened. Run 52227976574 covered both.
KNOWN = {
    "Needs both opened and closed containers with table office",
    "No opened container kept its items, so stored loot was not tested",
}


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The frozen fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def read(log):
    """Group the records by visit and place. Leave out loading, and the first records after a change of place."""
    parts, ready, before, count = {part: [] for part in PARTS}, 0, None, 0
    for line in log.splitlines():
        if found := READY.search(line):
            ready, before = int(found[1]), None
        elif found := POP.search(line):
            part = int(found[1]), found[3]
            if part[0] != ready:
                continue  # The site is still loading.
            count = count + 1 if part == before else 1
            before = part
            if count > SKIP:
                row = dict(zip(FIELDS, map(int, (found[2], *found.groups()[3:9]))))
                parts.setdefault(part, []).append(row | {"ticks": [int(value) for value in found[10].split(",")]})
    return parts


def rank(values, share):
    return sorted(values)[math.ceil(share * len(values)) - 1]


def report(part, rows):
    ticks = [value / 1000 for row in rows for value in row["ticks"]]
    print(f"--- Visit {part[0]}, {part[1]}: {len(rows)} records of 100 ticks, clock {rows[0]['clock']} to {rows[-1]['clock']}")
    for name, text in (("monsters", "monsters within 128 blocks"), ("zombies", "of these zombies"),
                       ("natural", "of these spawned naturally"), ("near", "zombies within 48 blocks, 16 up or down")):
        values = [row[name] for row in rows]
        print(f"  {text}: mean {sum(values) / len(values):.1f}, highest {max(values)}, over time {values}")
    print(f"  monster limit of the game: {[70 * row['chunks'] // 289 for row in rows][-1]} with {rows[-1]['chunks']} spawn chunks")
    print(f"  tick time in ms: mean {sum(ticks) / len(ticks):.1f}, p50 {rank(ticks, .5):.1f}, p95 {rank(ticks, .95):.1f}, "
          f"p99 {rank(ticks, .99):.1f}, longest {max(ticks):.1f}, over 50 ms {sum(value > 50 for value in ticks)} of {len(ticks)}")
    print(f"  longest time from one tick to the next: {max(row['gap'] for row in rows) / 1000:.1f} ms")


def check_population(log):
    """Judge only whether the record is complete. The numbers have no target."""
    review, parts = [], read(log)
    for part in PARTS:
        rows, label = parts[part], f"Visit {part[0]}, {part[1]}"
        if rows:
            report(part, rows)
        if len(rows) < LEAST:
            review.append(f"{label}: {len(rows)} usable records, needs {LEAST}")
        if any(not NIGHT[0] <= row["clock"] <= NIGHT[1] for row in rows):
            review.append(f"{label}: not all records are from the night")
        if any(not row["chunks"] or len(row["ticks"]) != 100 for row in rows):
            review.append(f"{label}: a record has no spawn chunks or not 100 tick times")
    if not any(row["natural"] for rows in parts.values() for row in rows):
        review.append("No zombie spawned naturally anywhere, so this says nothing about the city")
    return review


def judge(root, code):
    path = root / "logs/latest.log"
    log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
    failures, review = check_log(log, code, "zct", range(1, PASSES + 1), f"DONE passes={PASSES}")
    review += check_population(log)
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    if not all((root / "copies" / str(number) / "level.dat").is_file() for number in range(1, PASSES + 1)):
        return failures + ["Not both saves exist, so the container was not judged"], review
    print("--- The opened barrel, the 19 closed containers and the player's items")
    try:
        with mock.patch.object(loot_persist_check, "PASSES", PASSES):
            result = loot_persist_check.check(root, SCOPES["zct"]["loot"], SCOPES["zct"]["boxes"])
    except (KeyError, OSError, ValueError) as problem:
        result = [f"The saves could not be compared: {problem!r}"], []
    for problem in result[1]:
        if problem in KNOWN:
            print("NOT COVERED", problem)
        else:
            review.append(problem)
    return failures + result[0], review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exit", type=int, required=True, help="Exit code of the client")
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}")
        return 0
    failures, review = judge(args.root, args.exit)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("CITY RECORD:", "FAILED" if failures else "INCOMPLETE" if review else "complete, and the loot stayed exact")
    print("The numbers have no target. Tick times of a hosted runner do not stand for a player's computer")
    return 1 if failures else 2 if review else 0


if __name__ == "__main__":
    raise SystemExit(main())
