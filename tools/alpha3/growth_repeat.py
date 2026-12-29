"""Ask for each sculk difference of a growth run with ZCT whether it needs the restart. A diagnosis, never a gate.

The unchanged growth check compares a world that was reopened and grown with one that was generated at once. This adds a second
world that was generated at once, with the same seed, profile and steps. For each differing place:
BEFORE THE RESTART         the place is in an unchanged old chunk, or the save before the restart already had the same sculk there.
                           The first visit also decorates the unfinished chunks next to the old ones. A place without sculk
                           proves nothing there, because a neighbour that was decorated later could have written it
SAME WITHOUT A RESTART     the second whole world has the same block there as the grown world
VARIES WITHOUT A RESTART   the two whole worlds already differ there, but the grown world shows a third result
OPEN                       both whole worlds agree, and only the grown world differs

Usage: growth_repeat.py ROOT STRICT_REPORT --exit CODE_OF_PROCESS_4
Read-only. Exit 0 no place is open, 1 damage or a failed run, 2 incomplete evidence or no difference to explain, 3 open places.
Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path

import fresh_pair_check
import growth_check
from growth_control import SCULK, block_entities
import growth_pairs
import reopen_check
from restart_check import PROCESS
import save_check

BEFORE, SAME, VARIES, OPEN = "BEFORE THE RESTART", "SAME WITHOUT A RESTART", "VARIES WITHOUT A RESTART", "OPEN"
MAX_OTHER = 100  # Open places of blocks other than sculk block entities.


def check_run(third, fourth, code, report):
    result = reopen_check.check_log(fourth, code, "zct", (), "DONE part=3")
    failures, review = ([f"Process 4: {problem}" for problem in problems] for problems in result)
    if fourth.count(f"AF_ZCT_GROWTH ready part=3 chunks={len(growth_check.SITE)}") != 1:
        failures.append("Process 4: the site was not generated once")
    starts = [[int(start) for _, _, start in PROCESS.findall(log)] for log in (third, fourth)]
    if [len(found) for found in starts] != [1, 1] or not starts[0] < starts[1]:
        failures.append("The logs do not show process 4 as a later process")
    failures += [f"Strict report: {line}" for line in report.splitlines() if line.startswith("FAIL Process")]
    if "--- Whole world against grown world" not in report:
        review.append("The strict report did not compare the worlds")
    return failures, review


def early_blocks(world, places):
    """The status of the chunk and the block at each place before the restart, also in unfinished chunks."""
    wanted = {(x // 16, z // 16) for x, _, z in places}
    chunks = {}
    for key, raw in save_check.records(world / "region"):
        if key in wanted:
            chunk = save_check.parse(raw)
            chunks[key] = str(chunk["Status"]), save_check.decode(chunk) if "sections" in chunk else {}
    found = {}
    for x, y, z in places:
        status, sections = chunks.get((x // 16, z // 16), ("missing", {}))
        section = sections.get(y // 16)
        found[x, y, z] = status, section(y % 16 * 256 + z % 16 * 16 + x % 16) if section else "nothing"
    return found


def explain(before, first, second, grown, damaged):
    """Return the reason for each sculk place, and what is missing. damaged means that the old chunks did change."""
    pairs, review = [], []
    for left, right in ((first, grown), (second, grown), (first, second)):
        found, missing = growth_pairs.differences(left, right)
        pairs.append({pos: (a, b) for pos, a, b in found})
        review += missing
    blocks, against_second, twins = pairs

    def reason(pos):
        if pos[0] // 16 <= growth_check.BORDER and not damaged:
            return BEFORE
        return SAME if pos not in against_second else VARIES if pos in twins else OPEN

    def line(pos):
        whole, after = blocks[pos]
        return (f"{pos} chunk {(pos[0] // 16, pos[2] // 16)}: {whole} in the first whole world, "
                f"{twins[pos][1] if pos in twins else whole} in the second, {after} in the grown one")

    kinds = [{pos: str(entity["id"]) for pos, entity in block_entities(world).items()} for world in (first, grown)]
    sculk = []
    for pos in sorted(kinds[0].keys() | kinds[1].keys()):
        a, b = (side.get(pos) for side in kinds)
        if a == b or pos[1] >= 0 or not {a, b} - {None} <= SCULK:
            continue  # Any other block entity is a matter of the strict check alone.
        if pos in blocks:
            sculk.append(pos)
        else:
            review.append(f"The sculk block entity at {pos} differs although its block is equal")
    places = {}
    for pos, (status, early) in early_blocks(before, sculk).items():
        kept = pos in kinds[1] and early == blocks[pos][1]  # The grown world has sculk here, and had it before.
        places[pos] = BEFORE if kept else reason(pos)
        print(f"SCULK {places[pos]} {line(pos)}, before the restart {early} in a chunk at {status}")
    others = {pos: reason(pos) for pos in blocks if pos not in places}
    print("Sculk block entities by reason", dict(Counter(places.values())))
    print("All other blocks by reason", dict(Counter(others.values())))
    still = sorted(pos for pos, why in others.items() if why == OPEN)
    for pos in still[:MAX_OTHER]:
        print(f"OTHER {OPEN} {line(pos)}")
    if len(still) > MAX_OTHER:
        review.append(f"{len(still) - MAX_OTHER} open places of other blocks did not fit into the list")
    if not places:
        review.append("No sculk block entity differed this time, so there is nothing to explain")
    return places, review


def read(path):
    return path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""


def judge(root, report, code):
    failures, review = check_run(read(root / "logs/part3.log"), read(root / "logs/part4.log"), code, read(report))
    before, grown, first, second = worlds = [
        root / name for name in ("copies/1", "saves/zct-grown", "copies/whole-1", "saves/zct-whole")]
    if not all((world / "level.dat").is_file() for world in worlds):
        return [*failures, "Not all four saves exist, so nothing was compared"], review, {}
    places = {}
    try:
        failures += save_check.check_level(first, second)
        review += fresh_pair_check.check_separate(first, second)
        if missing := sorted(growth_check.SITE - save_check.full_chunks(second).keys()):
            failures.append(f"The second whole world lacks {len(missing)} complete site chunks, first {missing[0]}")
        old = growth_check.check_old(save_check.full_chunks(before), save_check.full_chunks(grown))
        failures += old
        places, missing = explain(before, first, second, grown, bool(old))
        review += missing
    except (KeyError, OSError, ValueError) as problem:
        failures.append(f"The saves could not be compared: {problem!r}")
    return failures, review, places


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory of the growth run")
    parser.add_argument("report", type=Path, help="Strict report of the same run")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of process 4")
    args = parser.parse_args(argv)
    failures, review, places = judge(args.root, args.report, args.exit)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    count = sum(why == OPEN for why in places.values())
    print("REPEAT DIAGNOSIS:", "FAILED" if failures else "INCOMPLETE" if review else
          f"{count} of {len(places)} sculk places stay open" if count else
          f"none of the {len(places)} sculk places needs the restart")
    print("The strict verdict is not changed by this, and there is no waiver for sculk")
    return 1 if failures else 2 if review else 3 if count else 0


if __name__ == "__main__":
    raise SystemExit(main())
