"""List unopened containers with given loot tables in a stopped copy of a save. Read-only.

Only fully generated overworld chunks and block containers are searched. Requires nbtlib 2.0.4.
"""
import argparse
from pathlib import Path

from save_check import containers, full_chunks, loot


def find(world, tables, near=None):
    """Return position, block, table and seed, nearest first when a point is given."""
    rows = []
    for raw in full_chunks(world).values():
        if not any(table.encode() in raw for table in tables):
            continue
        for pos, entity in containers(raw).items():
            found = loot(entity)
            if found and found[0] in tables:
                rows.append((pos, str(entity["id"]), *found))
    if near:
        return sorted(rows, key=lambda row: ((row[0][0] - near[0]) ** 2 + (row[0][2] - near[1]) ** 2, row[0]))
    return sorted(rows)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("world", type=Path)
    parser.add_argument("tables", nargs="+", help="Exact loot table ids, such as the TRACE lines of loot_check.py")
    parser.add_argument("--near", type=int, nargs=2, metavar=("X", "Z"), help="Sort by distance from this point")
    parser.add_argument("--limit", type=int, default=20)
    args = parser.parse_args(argv)
    rows = find(args.world, set(args.tables), args.near)
    for (x, y, z), block, table, seed in rows[:args.limit]:
        print(f"{x} {y} {z}  {block}  {table}  seed {seed or 'not fixed'}")
    print(f"{len(rows)} unopened containers found, {min(len(rows), args.limit)} listed")
    return int(not rows)


if __name__ == "__main__":
    raise SystemExit(main())
