"""List every kind of block difference between the whole and the grown world of a growth run. An addition, never a gate.

The strict report prints only the 12 most frequent pairs of blocks outside the rooms, so rare ones can stay unseen.
This tool reads the same two stopped saves and lists all pairs, rare and unknown ones first, with their positions. It
covers the same 25 chunks at every height. Its totals from Y 48 to 159 must equal those of the strict report.
The output is bounded. If a pair does not fit, the result says how much is missing and is incomplete.

Read-only. Exit 0 all pairs listed and all natural, 1 all listed but some need a person, 2 incomplete.
Requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path
import re

import compare
from fresh_pair_check import NATURAL
import growth_check
import save_check

SCULK = {"minecraft:sculk" + end for end in ("", "_vein", "_sensor", "_shrieker", "_catalyst")}  # Natural below Y 0.
MAX_PAIRS = 300
MAX_PLACES = 100  # For each pair that needs a person.
RARE = 8  # A natural pair up to this size is listed with all its positions, a larger one with the first three.
TOTALS = re.compile(r"Different block states in the known boxes (\d+)\s+elsewhere (\d+)")


def differences(whole, grown):
    """Return every differing position with both block states, and what could not be compared."""
    _, center_x, center_z = compare.SITES[growth_check.ZCT["site"]]
    found, review, regions = [], [], ({}, {})
    for x in range(center_x - 2, center_x + 3):
        for z in range(center_z - 2, center_z + 3):
            chunks = [compare.read_chunk(world, x, z, cache) for world, cache in zip((whole, grown), regions)]
            raw = [growth_check.block_states(chunk) for chunk in chunks]
            if raw[0].keys() != raw[1].keys():
                review.append(f"Chunk {(x, z)} has other sections in each world: {sorted(raw[0].keys() ^ raw[1].keys())}")
            left, right = map(save_check.decode, chunks)
            for y in sorted(raw[0].keys() & raw[1].keys()):
                if raw[0][y] == raw[1][y]:
                    continue
                for i in range(4096):
                    a, b = left[y](i), right[y](i)
                    if a != b:
                        found.append(((16 * x + i % 16, 16 * y + i // 256, 16 * z + i // 16 % 16), a, b))
    return found, review


def in_room(pos):
    return any(all(low <= v <= high for low, v, high in zip(box[:3], pos, box[3:])) for box in growth_check.ZCT["boxes"])


def describe(found, limit=MAX_PAIRS):
    """Print all pairs and return the totals of the strict range, whether any needs a person, and what is missing."""
    rows, strict = {}, [0, 0]
    for pos, a, b in found:
        kinds = a.split("[")[0], b.split("[")[0]
        room, surface = in_room(pos), 48 <= pos[1] <= 159
        natural = not room and set(kinds) <= (NATURAL | SCULK if pos[1] < 0 else NATURAL)
        if surface:
            strict[not room] += 1
        label = "in a room" if room else "natural" if natural else "NEEDS A PERSON"
        rows.setdefault((natural, "Y 48 to 159" if surface else "other heights", label, *kinds), []).append((pos, a, b))
    order = sorted(rows.items(), key=lambda row: (row[0][0], len(row[1]), row[0]))
    for (natural, where, label, first, second), places in order[:limit]:
        shown = places[:MAX_PLACES if not natural else RARE if len(places) <= RARE else 3]
        text = ", ".join(str(pos) if natural else f"{pos} {a} to {b}" for pos, a, b in shown)
        print(f"PAIR {len(places)}x {first} to {second}, {where}, {label}, {len(shown)} of {len(places)} places: {text}")
    left_out = order[limit:]
    print(f"Pairs {len(order)}, blocks {len(found)}, listed pairs {len(order) - len(left_out)}, "
          f"listed blocks {sum(len(places) for _, places in order[:limit])}")
    review = [f"{len(left_out)} pairs with {sum(len(places) for _, places in left_out)} blocks did not fit into the list"
              ] if left_out else []
    return tuple(strict), any(not natural for natural, *_ in rows), review


def check_totals(report, strict):
    """The strict report must have counted the same blocks, or the two did not read the same saves."""
    rows = [tuple(map(int, row)) for row in TOTALS.findall(report)]
    if rows != [strict]:
        return [f"The strict report counted {rows} blocks in the rooms and elsewhere, this list {strict}"]
    return []


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("root", type=Path, help="Stopped game directory of the growth run")
    parser.add_argument("report", type=Path, help="Strict report of the same run")
    args = parser.parse_args(argv)
    person = False
    try:
        report = args.report.read_text(encoding="utf8", errors="replace")
        found, review = differences(args.root / "saves/zct-whole", args.root / "saves/zct-grown")
        strict, person, missing = describe(found)
        review += missing + check_totals(report, strict)
    except (KeyError, OSError, ValueError) as problem:
        review = [f"The evidence could not be read: {problem!r}"]
    for problem in review:
        print("INCOMPLETE", problem)
    print("BLOCK PAIRS:", "INCOMPLETE" if review else "ALL LISTED, some need a person" if person else "ALL LISTED, all natural")
    print("The strict verdict is not changed by this list")
    return 2 if review else int(person)


if __name__ == "__main__":
    raise SystemExit(main())
