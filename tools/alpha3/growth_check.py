"""Judge whether chunks generated after a restart fit the older ones, from the saves of GrowthCheck.java.

copies/1 holds the west of Calvale only. saves/zct-grown is the same world after a restart that generated the rest.
saves/zct-whole is another world with the same seed that generated everything at once.
Three questions: was the east really missing before, are the old chunks unchanged, and does the grown site match the
whole one. The last uses the rules of fresh_pair_check.py unchanged, where natural terrain may differ.
Read-only. Exit 0 pass, 1 failure, 2 incomplete evidence. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path

import compare
import fresh_pair_check
import reopen_check
from restart_check import PROCESS
import save_check

ZCT = reopen_check.SCOPES["zct"]
_, CENTER_X, CENTER_Z = compare.SITES[ZCT["site"]]
RADIUS = 4
BORDER = 200  # Last chunk column of the first visit, as in GrowthCheck.java.
SITE = {(x, z) for x in range(CENTER_X - RADIUS, CENTER_X + RADIUS + 1)
        for z in range(CENTER_Z - RADIUS, CENTER_Z + RADIUS + 1)}
OLD = {key for key in SITE if key[0] <= BORDER}
NEW = SITE - OLD
SHOP = ZCT["boxes"][0]  # West of the border. The office is east of it.
# Generation steps before any block exists.
BARE = {"missing", *("minecraft:" + name for name in ("empty", "structure_starts", "structure_references", "biomes"))}


def check_logs(logs, codes):
    failures, review, found = [], [], []
    for part, (log, code) in enumerate(zip(logs, codes), 1):
        result = reopen_check.check_log(log, code, "zct", (), f"DONE part={part}")
        for target, problems in zip((failures, review), result):
            target.extend(f"Process {part}: {problem}" for problem in problems)
        marker = f"AF_ZCT_GROWTH ready part={part} chunks={len(OLD if part == 1 else SITE)}"
        if log.count(marker) != 1:
            failures.append(f"Process {part}: expected once in the log: {marker}")
        found += PROCESS.findall(log)
    print("Processes, part, id and start time", found)
    starts = [int(start) for _, _, start in found]
    if [part for part, _, _ in found] != ["1", "2", "3"] or not starts[0] < starts[1] < starts[2]:
        failures.append("The logs do not show three separate processes in order")
    return failures, review


def check_absent(world):
    """The second visit proves nothing about chunks that the first one had already completed."""
    states = {key: str(save_check.parse(raw)["Status"])
              for key, raw in save_check.records(world / "region") if key in NEW}
    print("New chunks before the restart", dict(Counter(states.get(key, "missing") for key in NEW)))
    done = sorted(key for key, status in states.items() if status == save_check.FULL)
    if done:
        return [f"{len(done)} chunks of the new part were already complete before the restart, first {done[0]}"]
    if not any(states.get(key, "missing") in BARE for key in NEW):
        return ["Every new chunk already had terrain before the restart"]
    return []


def block_states(chunk):
    return {int(section["Y"]): save_check.plain(section["block_states"])
            for section in chunk["sections"] if "block_states" in section}


def check_old(before, after):
    """Every block of the old chunks at all heights, and every block entity. Nothing ticked there, so none may change."""
    failures, sides, changes, first = [], ({}, {}), Counter(), None
    for key in sorted(OLD & before.keys() & after.keys()):
        chunks = [save_check.parse(side[key]) for side in (before, after)]
        for found, chunk in zip(sides, chunks):
            found.update((save_check.position(entity), entity) for entity in chunk.get("block_entities", []))
        if block_states(chunks[0]) == block_states(chunks[1]):
            continue
        left, right = map(save_check.decode, chunks)
        if left.keys() != right.keys():
            failures.append(f"Old chunk {key} has other sections: {sorted(left.keys() ^ right.keys())}")
        for y in sorted(left.keys() & right.keys()):
            for i in range(4096):
                pair = left[y](i), right[y](i)
                if pair[0] != pair[1]:
                    changes[pair] += 1
                    first = first or (16 * key[0] + i % 16, 16 * y + i // 256, 16 * key[1] + i // 16 % 16)
    old, new = sides
    print("Old chunks compared", len(OLD & before.keys() & after.keys()), " changed blocks", sum(changes.values()),
          " block entities", len(old), "to", len(new))
    if changes:
        failures.append(f"{sum(changes.values())} blocks changed in old chunks, first at {first}: "
                        f"{changes.most_common(5)}")
    kinds = [{pos: str(entity["id"]) for pos, entity in side.items()} for side in sides]
    if kinds[0] != kinds[1]:
        wrong = sorted(pos for pos in old.keys() | new.keys() if kinds[0].get(pos) != kinds[1].get(pos))
        failures.append(f"{len(wrong)} block entities missing, new or changed in old chunks, first at {wrong[0]}")
    return failures + save_check.check_data(old, new)


def locate(whole, grown):
    """Only printed. Shows whether differences gather at the border or lie anywhere."""
    left, right = (compare.sample(world, ZCT["site"], include_states=True)[0] for world in (whole, grown))
    counts = Counter()
    for (x, y, z), states in left.items():
        counts[x, z] += sum(a != b for a, b in zip(states, right[x, y, z]))
    print(f"Different blocks by chunk, new chunks start at x {BORDER + 1}",
          {key: count for key, count in sorted(counts.items()) if count})


def judge(root, codes):
    logs = []
    for part in (1, 2, 3):
        path = root / "logs" / f"part{part}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
    failures, review = check_logs(logs, codes)
    first, grown, whole = root / "copies/1", root / "saves/zct-grown", root / "saves/zct-whole"
    if not all((world / "level.dat").is_file() for world in (first, grown, whole)):
        return failures + ["Not all three saves exist, so nothing was compared"], review
    try:
        review += check_absent(first)
        chunks = [save_check.full_chunks(world) for world in (first, grown, whole)]
        for label, wanted, found in zip(("first", "grown", "whole"), (OLD, SITE, SITE), chunks):
            if missing := sorted(wanted - found.keys()):
                failures.append(f"The {label} save lacks {len(missing)} complete site chunks, first {missing[0]}")
        print("--- Old chunks, before and after the new ones were generated")
        failures += save_check.check(first, grown, [SHOP])
        failures += check_old(*chunks[:2])
        print("--- Whole world against grown world")
        result = fresh_pair_check.check(whole, grown, "zct")
        failures += [f"Whole against grown: {problem}" for problem in result[0]]
        review += [f"Whole against grown: {problem}" for problem in result[1]]
        locate(whole, grown)
    except (KeyError, OSError, ValueError) as problem:
        failures.append(f"The saves could not be compared: {problem!r}")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory with logs, copies and saves")
    parser.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"),
                        help="Exit codes of the three clients")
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
    print("PASS chunks generated after a restart fit the older ones at Calvale, with ZCT Cities alone. "
          "REVIEW lines and natural terrain differences, if any, are not judged")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
