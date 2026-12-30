"""Does the loot fit the building, and does it survive a full restart? Read-only, for two stopped copies of one save.

FAIL        a rolled container changed, vanished or went back to unopened, or every container of a building type is empty
INCOMPLETE  a building type has fewer than three rolled containers, or shares every kind of item with the other types
Exit 0 passed, 1 failure, 2 incomplete. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import save_check

SITES = "hospital", "police", "gun_store", "home", "shop", "office", "industry"
ROLL = re.compile(r"AF_SERVICE roll site=(\S+) pos=(-?\d+),(-?\d+),(-?\d+) block=(\S+) table=(\S+)")


def rolls(log):
    return {tuple(map(int, m.groups()[1:4])): (m[1], m[6]) for m in ROLL.finditer(log)}


def saved(world, places):
    """Return the saved container at each place, or None."""
    wanted, found = {(x >> 4, z >> 4) for x, _, z in places}, {}
    for key, raw in save_check.full_chunks(world).items():
        if key in wanted:
            found.update(save_check.containers(raw))
    return {place: found.get(place) for place in places}


def items(entity):
    return Counter(str(stack["id"]) for stack in entity.get("Items", []))


def judge(rolled, first, second):
    failures, review, lines, kinds = [], [], [], {}
    for place, (site, table) in rolled.items():
        old, new = first[place], second[place]
        if old is None or new is None:
            failures.append(f"{site} {place}: the container is missing in a save")
        elif save_check.loot(old) or save_check.loot(new):
            failures.append(f"{site} {place}: the container is unopened again")
        elif old != new:
            failures.append(f"{site} {place}: contents changed, {list(save_check.differences(old, new))[:3]}")
    for site in SITES:
        places = [place for place, row in rolled.items() if row[0] == site]
        full = [first[place] for place in places if first[place] is not None and first[place].get("Items")]
        kinds[site] = sum((items(entity) for entity in full), Counter())
        if len(places) < 3:
            review.append(f"{site}: only {len(places)} containers")
        elif not full:
            failures.append(f"{site}: all {len(places)} containers are empty")
    for site in SITES:
        own = set(kinds[site]) - {name for other in SITES if other != site for name in kinds[other]}
        tables = Counter(table for where, table in rolled.values() if where == site)
        lines.append(f"{site}: {sum(tables.values())} containers, {len(kinds[site])} kinds of item, {len(own)} found nowhere else {sorted(own)[:10]}")
        lines.append(f"    tables {dict(tables.most_common())}; most common {dict(kinds[site].most_common(8))}")
        if kinds[site] and not own:
            review.append(f"{site}: no kind of item of its own")
    return failures, review, lines


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("first", type=Path)
    parser.add_argument("second", type=Path)
    parser.add_argument("log", type=Path)
    args = parser.parse_args(argv)
    rolled = rolls(args.log.read_text(encoding="utf8", errors="replace"))
    failures, review, lines = judge(rolled, saved(args.first, rolled), saved(args.second, rolled))
    print("\n".join(lines))
    print("\n".join([f"FAIL {text}" for text in failures[:20]] + [f"INCOMPLETE {text}" for text in review]))
    code = 1 if failures else 2 if review else 0
    print(f"{len(rolled)} containers rolled, {len(failures)} failures. Service loot check exit {code}")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
