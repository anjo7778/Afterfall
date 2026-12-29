"""Ask for each difference of a growth run with ZCT whether it needs the restart. A diagnosis, never a gate.

The unchanged growth check compares a world that was reopened and grown with one that was generated at once. This adds a second
world that was generated at once, with the same seed, profile and steps. For each differing place:
BEFORE THE RESTART         the place is in an unchanged old chunk, or the save before the restart already had the same sculk there.
                           The first visit also decorates the unfinished chunks next to the old ones. A place without sculk
                           proves nothing there, because a neighbour that was decorated later could have written it
SAME WITHOUT A RESTART     the second whole world has the same block there as the grown world
VARIES WITHOUT A RESTART   the two whole worlds already differ there, but the grown world shows a third result
OPEN                       both whole worlds agree, and only the grown world differs
ONLY THE SECOND WHOLE WORLD DIFFERS   the other two agree, so this is no difference of the growth check. Shown for scale

Usage: growth_repeat.py ROOT STRICT_REPORT --exit CODE_OF_PROCESS_4 --list NEW_TEXT_FILE
The list file always holds every place. The printed list is limited in size, and the printed counts always cover every place.
Saves are only read. Exit 0 no place is open, 1 damage or a failed run, 2 incomplete evidence or no sculk to explain, 3 open places
of any block. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
import hashlib
from pathlib import Path

import fresh_pair_check
import growth_check
from growth_control import SCULK, block_entities
import growth_pairs
import reopen_check
from restart_check import PROCESS
import save_check

BEFORE, SAME, VARIES, OPEN = "BEFORE THE RESTART", "SAME WITHOUT A RESTART", "VARIES WITHOUT A RESTART", "OPEN"
TWIN = "ONLY THE SECOND WHOLE WORLD DIFFERS"
COLUMNS = ("x", "y", "z", "reason", "first_whole", "second_whole", "grown", "before_restart", "chunk_before_restart")
MAX_LIST = 300_000  # Characters of the printed list. The page of a run takes 1 MiB for a whole step.
MAX_SCULK = 200  # Printed sculk lines.
MAX_KINDS = 40  # Printed kinds of open blocks.
PER_LINE = 100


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


def write_list(path, rows):
    """Every place, one line each. Read back, because the printed list may be shorter."""
    lines = ["\t".join(COLUMNS), *("\t".join((*map(str, pos), *row)) for pos, row in sorted(rows.items()))]
    data = ("\n".join(lines) + "\n").encode("utf8")
    path.write_bytes(data)
    if path.read_bytes() != data:
        raise ValueError(f"The complete list {path.name} was not written whole")
    print(f"COMPLETE LIST {path.name}: {len(rows)} places, SHA-256 {hashlib.sha256(data).hexdigest()}")


def list_parts(rows):
    """Yield printable pieces and their number of places. Open places come first, and rare kinds before common ones."""
    groups = {}
    for pos, row in sorted(rows.items()):
        groups.setdefault(row, []).append(pos)
    for row, places in sorted(groups.items(), key=lambda group: (group[0][0] != OPEN, len(group[1]), group[0])):
        reason, first, second, grown, early, status = (text.replace("minecraft:", "") for text in row)
        head = (f"LIST {reason} {len(places)}x first {first}, second {second}, grown {grown}, "
                f"before the restart {early} at {status}\n")
        for start in range(0, len(places), PER_LINE):
            part = places[start:start + PER_LINE]
            yield ("" if start else head) + "  " + " ".join("{},{},{}".format(*pos) for pos in part), len(part)


def print_rows(rows):
    """Complete counts of all places, then as many places as fit."""
    print("All places by reason", dict(Counter(row[0] for row in rows.values())), "total", len(rows))
    chunks, kinds = {}, Counter()
    for (x, y, z), (reason, first, _, grown, _, _) in rows.items():
        height = "below Y 0" if y < 0 else "Y 0 to 47" if y < 48 else "Y 48 to 159" if y < 160 else "from Y 160"
        chunks.setdefault((reason, (x // 16, z // 16)), Counter())[height] += 1
        if reason == OPEN:
            kinds[first.split("[")[0], grown.split("[")[0]] += 1
    for (reason, chunk), counts in sorted(chunks.items()):
        print(f"CHUNK {chunk} {reason} {sum(counts.values())}: {dict(sorted(counts.items()))}")
    shown = kinds.most_common(MAX_KINDS)
    for (first, grown), count in shown:
        print(f"OPEN KIND {count}x {first} to {grown}")
    print(f"Open kinds {len(kinds)} with {sum(kinds.values())} places, shown {len(shown)} with {sum(count for _, count in shown)}")
    print("Names without a namespace below are from minecraft. Positions are x,y,z")
    left, listed = MAX_LIST, 0
    for text, amount in list_parts(rows):
        if len(text) + 1 > left:
            break
        print(text)
        left -= len(text) + 1
        listed += amount
    print(f"Printed {listed} of {len(rows)} places. {len(rows) - listed} are only in the complete list")


def explain(before, first, second, grown, damaged, target):
    """Return the reason for each sculk place and each other place, and what is missing. damaged: the old chunks did change."""
    pairs, review = [], []
    for left, right in ((first, grown), (second, grown), (first, second)):
        found, missing = growth_pairs.differences(left, right)
        pairs.append({pos: (a, b) for pos, a, b in found})
        review += missing
    blocks, against_second, twins = pairs
    early = early_blocks(before, blocks.keys() | twins.keys())

    def reason(pos):
        if pos not in blocks:
            return TWIN
        if pos[0] // 16 <= growth_check.BORDER and not damaged:
            return BEFORE
        return SAME if pos not in against_second else VARIES if pos in twins else OPEN

    def states(pos):
        """The block in the first whole world, the second one and the grown one."""
        whole, after = blocks.get(pos) or (twins[pos][0],) * 2
        return whole, twins[pos][1] if pos in twins else whole, after

    kinds = [{pos: str(entity["id"]) for pos, entity in block_entities(world).items()} for world in (first, grown)]
    places, equal = {}, []
    for pos in sorted(kinds[0].keys() | kinds[1].keys()):
        a, b = (side.get(pos) for side in kinds)
        if a == b or pos[1] >= 0 or not {a, b} - {None} <= SCULK:
            continue  # Any other block entity is a matter of the strict check alone.
        if pos in blocks:
            kept = pos in kinds[1] and early[pos][1] == blocks[pos][1]  # The grown world has sculk here, and had it before.
            places[pos] = BEFORE if kept else reason(pos)
        else:
            equal.append(pos)
    if equal:
        review.append(f"{len(equal)} sculk block entities differ although their blocks are equal, first {equal[:20]}")
    others = {pos: reason(pos) for pos in blocks if pos not in places}
    rows = {pos: (places.get(pos) or reason(pos), *states(pos), block, status) for pos, (status, block) in early.items()}
    write_list(target, rows)

    for pos in sorted(places, key=lambda pos: (places[pos] != OPEN, pos))[:MAX_SCULK]:
        why, whole, other, after, block, status = rows[pos]
        print(f"SCULK {why} {pos} chunk {(pos[0] // 16, pos[2] // 16)}: {whole} in the first whole world, "
              f"{other} in the second, {after} in the grown one, before the restart {block} in a chunk at {status}")
    if len(places) > MAX_SCULK:
        print(f"{len(places) - MAX_SCULK} more sculk places are in the complete list")
    print("Sculk block entities by reason", dict(Counter(places.values())))
    print("All other blocks by reason", dict(Counter(others.values())))
    print_rows(rows)
    if not places:
        review.append("No sculk block entity differed this time, so there is nothing to explain")
    return places, others, review


def read(path):
    return path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""


def judge(root, report, code, target):
    failures, review = check_run(read(root / "logs/part3.log"), read(root / "logs/part4.log"), code, read(report))
    before, grown, first, second = worlds = [
        root / name for name in ("copies/1", "saves/zct-grown", "copies/whole-1", "saves/zct-whole")]
    if not all((world / "level.dat").is_file() for world in worlds):
        return [*failures, "Not all four saves exist, so nothing was compared"], review, {}, {}
    places, others = {}, {}
    try:
        failures += save_check.check_level(first, second)
        review += fresh_pair_check.check_separate(first, second)
        if missing := sorted(growth_check.SITE - save_check.full_chunks(second).keys()):
            failures.append(f"The second whole world lacks {len(missing)} complete site chunks, first {missing[0]}")
        old = growth_check.check_old(save_check.full_chunks(before), save_check.full_chunks(grown))
        failures += old
        places, others, missing = explain(before, first, second, grown, bool(old), target)
        review += missing
    except (KeyError, OSError, ValueError) as problem:
        failures.append(f"The saves could not be compared: {problem!r}")
    return failures, review, places, others


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory of the growth run")
    parser.add_argument("report", type=Path, help="Strict report of the same run")
    parser.add_argument("--exit", type=int, required=True, help="Exit code of process 4")
    parser.add_argument("--list", type=Path, required=True, help="Text file for every differing place, outside the game directory")
    args = parser.parse_args(argv)
    failures, review, places, others = judge(args.root, args.report, args.exit, args.list)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    sculk, other = (sum(why == OPEN for why in found.values()) for found in (places, others))
    print("REPEAT DIAGNOSIS:", "FAILED" if failures else "INCOMPLETE" if review else
          f"{sculk} of {len(places)} sculk places stay open, and {other} of {len(others)} other places" if sculk or other else
          f"none of the {len(places)} sculk places needs the restart, and none of the {len(others)} other places")
    print("The strict verdict is not changed by this, and there is no waiver for sculk")
    return 1 if failures else 2 if review else 3 if sculk or other else 0


if __name__ == "__main__":
    raise SystemExit(main())
