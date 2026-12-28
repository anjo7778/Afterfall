"""Sort the failures in a kept report of growth_check.py. A diagnosis, never a gate, and it needs no save or game.

Structure and loot: everything the report compared exactly, which are the old chunks, the two known rooms, unopened loot
and block entities at every height. Any failure there stays a failure here.
Underground: sculk sensors, shriekers and catalysts below Y 0. Minecraft grows sculk after the terrain, from the blocks it
finds in the neighbouring chunks, so the order in which chunks were generated can change it.
For each of those the report also shows whether a restart can be the cause: a chunk of the first visit that the
restart left unchanged already had its sculk before it.

Read-only. Exit 0 only underground sculk differs, 1 something else differs, 2 the report lacks evidence.
"""
import argparse
import ast
from collections import Counter
from pathlib import Path
import re

from growth_check import BORDER, OLD

SCULK = {"minecraft:sculk_sensor", "minecraft:sculk_shrieker", "minecraft:sculk_catalyst"}
NOTHING = "nothing"
SURFACE = 0  # Sculk at or above this height is not treated as deep dark growth.
WHERE = re.compile(r"Whole against grown: Block entity at \((-?\d+), (-?\d+), (-?\d+)\): (\S+) in the first world, "
                   r"(\S+) in the second")
FIELD = re.compile(r"REVIEW ([a-z0-9_.-]+:\S+) .* in \d+ places")
EVIDENCE = {
    "old chunks": re.compile(r"Old chunks compared (\d+)\s+changed blocks (\d+)\s+block entities (\d+) to (\d+)"),
    "rooms": re.compile(r"Different block states in the known boxes (\d+)\s+elsewhere (\d+).*"),
    "block entities": re.compile(r"Block entities in the 25 chunks (\d+) and (\d+)"),
    "unopened loot": re.compile(r"Unopened containers in the common chunks of the first world (\{.*\}).*"),
}


def natural(match):
    """Only sculk on both sides, or sculk against nothing, below the surface."""
    kinds = set(match.groups()[3:])
    return int(match[2]) < SURFACE and kinds & SCULK and kinds <= SCULK | {NOTHING}


def judge(text):
    """Return what differs in structure or loot, the missing evidence, the sculk differences and the strict failures."""
    lines = [line.strip() for line in text.splitlines()]
    strict = [line.removeprefix("FAIL ") for line in lines if line.startswith("FAIL ")]
    review = [line.removeprefix("INCOMPLETE ") for line in lines if line.startswith("INCOMPLETE ")]
    failures, sculk, found = [], [], {}
    for problem in strict:
        match = WHERE.fullmatch(problem)
        if match and natural(match):
            sculk.append((tuple(map(int, match.groups()[:3])), match[4], match[5]))
        else:
            failures.append(problem)
    for line in lines:  # The report only prints these. Exact evidence needs them to be absent.
        if (field := FIELD.fullmatch(line)) and field[1] not in SCULK:
            review.append(f"Other data of a block entity differs: {line}")
    for name, pattern in EVIDENCE.items():
        rows = [match.groups() for line in lines if (match := pattern.fullmatch(line))]
        if len(rows) == 1:
            found[name] = rows[0]
        else:
            review.append(f"Expected one line about {name}, found {len(rows)}")
    if "old chunks" in found:
        chunks, changed, before, after = map(int, found["old chunks"])
        if changed or before != after:
            failures.append(f"Old chunks changed: {changed} blocks, {before} to {after} block entities")
        if chunks != len(OLD):
            review.append(f"{chunks} of {len(OLD)} old chunks were compared")
    if "rooms" in found:
        inside, elsewhere = map(int, found["rooms"])
        if inside:
            failures.append(f"{inside} blocks differ in the known rooms")
        if elsewhere:
            # The strict check tolerates natural blocks here, but a stone wall that turned to air looks the same to it.
            review.append(f"{elsewhere} blocks differ outside the rooms from Y 48 to 159, which sculk does not explain")
    if "block entities" in found:
        # A cut report would miss some lines. The two totals must agree with the listed differences.
        left, right = map(int, found["block entities"])
        listed = [match for problem in strict if (match := WHERE.fullmatch(problem))]
        if left - right != sum((match[4] != NOTHING) - (match[5] != NOTHING) for match in listed):
            review.append(f"{left} and {right} block entities do not fit the {len(listed)} listed differences")
    if "unopened loot" in found:
        try:
            tables = ast.literal_eval(found["unopened loot"][0])
        except (SyntaxError, ValueError):
            tables = {}
        if not any(name.startswith("zct") for name in tables):
            review.append("No unopened ZCT loot was compared")
        if sculk and any("ancient_city" in name for name in tables):
            review.append("An Ancient City is near, so its own sculk cannot be told from natural growth")
    return failures, review, sculk, strict


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("report", type=Path, help="Kept build/alpha3-growth-report.txt")
    args = parser.parse_args(argv)
    try:
        failures, review, sculk, strict = judge(args.report.read_text(encoding="utf8", errors="replace"))
    except OSError as problem:
        failures, review, sculk, strict = [], [f"The report could not be read: {problem!r}"], [], None
    for pos, first, second in sorted(sculk):
        chunk = pos[0] // 16, pos[2] // 16
        origin = "first visit, before the restart" if chunk[0] <= BORDER else "generated after the restart"
        print(f"UNDERGROUND {pos} chunk {chunk}: {first} in the whole world, {second} in the grown world, {origin}")
    for problem in failures:
        print("STRUCTURE OR LOOT", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("Sculk differences by chunk", dict(sorted(Counter((x // 16, z // 16) for (x, _, z), *_ in sculk).items())))
    if sculk and not failures and not review:
        early = sum(pos[0] // 16 <= BORDER for pos, *_ in sculk)
        print(f"RESTART: {early} cannot come from it, because their chunks did not change. {len(sculk) - early} stay open")
    print("NOT COMPARED between the two worlds: blocks without block entity below Y 48 or above Y 159")
    print("STRUCTURE AND LOOT EVIDENCE:", "DIFFERENT" if failures else "INCOMPLETE" if review else "EXACT")
    print("STRICT VERDICT, unchanged:", "not available" if strict is None else
          f"FAILED, {len(strict)} failures" if strict else "no failures listed")
    return 1 if failures else 2 if review else 0


if __name__ == "__main__":
    raise SystemExit(main())
