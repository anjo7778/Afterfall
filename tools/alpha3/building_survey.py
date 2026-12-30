"""What stands in one quarter of Calvale? Read-only, for a stopped save. Requires nbtlib 2.0.4.

It lists groups of neighbouring chunks that hold unopened containers of one loot category, with everything else found there, and beds.
ZCT saves no building name, so a group is a place to look at, not a proven hospital or police station.
The DIGEST lines depend only on positions, blocks and tables, never on loot seeds, so two worlds with one seed can be compared.
"""
import argparse
from collections import Counter, defaultdict
import hashlib
from pathlib import Path

import save_check

CENTER, SIDE = (201, -122), 24
SERVICES = "medical", "police", "fire", "military", "household", "kitchen", "bathroom", "shop", "industrial", "office", "vehicle"


def quarter(number):
    west, north = CENTER[0] - SIDE + number % 2 * SIDE, CENTER[1] - SIDE + number // 2 * SIDE
    return {(x, z) for x in range(west, west + SIDE) for z in range(north, north + SIDE)}


def category(table):
    """zct:tier/rare/medical and zct:household_loot become medical and household."""
    space, path = table.split(":", 1)
    if not space.startswith("zct"):
        return None
    return path.rsplit("/", 1)[-1].removesuffix("_loot")


def groups(chunks):
    """Chunks that touch, also at a corner, are one group."""
    left, result = set(chunks), []
    while left:
        found, todo = set(), [min(left)]
        left.remove(todo[0])
        while todo:
            x, z = todo.pop()
            found.add((x, z))
            near = {(x + i, z + j) for i in (-1, 0, 1) for j in (-1, 0, 1)} & left
            left -= near
            todo += near
        result.append(sorted(found))
    return result


def read(chunks, wanted):
    """Return the containers, beds and other mod block names of each wanted chunk, and the fields of saved ZCT pieces."""
    loot, beds, blocks, pieces, texts = defaultdict(list), defaultdict(list), {}, Counter(), defaultdict(Counter)
    for key in sorted(wanted & set(chunks)):
        chunk = save_check.parse(chunks[key])
        for entity in chunk.get("block_entities", []):
            table = save_check.loot(entity)
            if table and category(table[0]):
                loot[key].append((save_check.position(entity), str(entity["id"]), table[0]))
            if str(entity["id"]) == "minecraft:bed":
                beds[key].append(save_check.position(entity))
        blocks[key] = {str(state["Name"]) for section in chunk.get("sections", [])
                       for state in section.get("block_states", {}).get("palette", []) if not str(state["Name"]).startswith("minecraft:")}
        for start in chunk.get("structures", {}).get("starts", {}).values():
            for piece in start.get("Children", []):
                if str(piece.get("id", "")).startswith("zct_cities:"):
                    for name, value in piece.items():
                        pieces[f"{piece['id']} {name} {type(value).__name__}"] += 1
                        if isinstance(value, str) and name != "id":
                            texts[name][str(value)[:60]] += 1
    return loot, beds, blocks, pieces, texts


def digest(rows):
    return hashlib.sha256("\n".join(map(str, sorted(rows))).encode()).hexdigest()[:16]


def report(loot, beds, blocks, pieces, texts):
    lines = []
    total = Counter(category(row[2]) for rows in loot.values() for row in rows)
    lines.append(f"CONTAINERS {sum(total.values())} {dict(sorted(total.items()))}")
    lines.append(f"BED HALVES {sum(map(len, beds.values()))} in {len(beds)} chunks")
    for kind in sorted(total):
        rows = [row for found in loot.values() for row in found if category(row[2]) == kind]
        lines.append(f"DIGEST {kind} {len(rows)} {digest(rows)}")
    lines.append(f"DIGEST beds {digest(row for rows in beds.values() for row in rows)}")
    lines.append(f"DIGEST mod blocks {digest((key, sorted(names)) for key, names in blocks.items())}")
    for kind in (*SERVICES, *sorted(set(total) - set(SERVICES))):
        holds = {key for key, rows in loot.items() if any(category(row[2]) == kind for row in rows)}
        found = groups(holds)
        size = lambda group: sum(category(row[2]) == kind for key in group for row in loot[key])
        lines.append(f"{kind.upper()} {len(found)} groups in {len(holds)} chunks")
        for group in sorted(found, key=lambda group: (-size(group), group))[:8]:
            rows = [row for key in group for row in loot[key]]
            spots = [row[0] for row in rows if category(row[2]) == kind]
            box = [f"{min(axis)}..{max(axis)}" for axis in zip(*spots)]
            names = Counter(name for key in group for name in blocks.get(key, ()))
            lines.append(f"  {size(group)} at x {box[0]} y {box[1]} z {box[2]}; {len(group)} chunks; all {dict(Counter(category(row[2]) for row in rows).most_common())}; "
                         f"bed halves {sum(len(beds.get(key, ())) for key in group)}; blocks {[name for name, _ in names.most_common(8)]}")
    for name, count in sorted(pieces.items()):
        lines.append(f"PIECE FIELD {name} {count}")
    for name, values in sorted(texts.items()):
        lines.append(f"PIECE TEXT {name}: {len(values)} different, {dict(values.most_common(12))}")
    return lines


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("world", type=Path)
    parser.add_argument("quarter", type=int, choices=range(4))
    args = parser.parse_args(argv)
    wanted, chunks = quarter(args.quarter), save_check.full_chunks(args.world)
    print(f"QUARTER {args.quarter}: {len(wanted & set(chunks))} of {len(wanted)} chunks complete")
    print("\n".join(report(*read(chunks, wanted))))
    return int(not wanted <= set(chunks))


if __name__ == "__main__":
    raise SystemExit(main())
