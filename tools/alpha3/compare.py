"""Compare two stopped trial saves (Calvale or the seed-7211 base). Requires nbtlib 2.0.4."""
from collections import Counter
from pathlib import Path
import argparse
import io
import zlib


SITES = {"calvale": (3770, 201, -122), "military": (7211, 114, 430)}


def block_name(entry, include_states):
    name = str(entry["Name"])
    if include_states and entry.get("Properties"):
        props = sorted(entry["Properties"].items())
        return name + "[" + ",".join(f"{key}={value}" for key, value in props) + "]"
    return name


def read_chunk(world, x, z, regions, *, statuses=("minecraft:full",)):
    import nbtlib  # Only save parsing needs it. Log checks run without it.

    path = world / f"region/r.{x // 32}.{z // 32}.mca"
    if path not in regions:
        regions[path] = path.read_bytes()
    region = regions[path]
    index = 4 * (x % 32 + 32 * (z % 32))
    start = int.from_bytes(region[index:index + 3], "big") * 4096
    if not start or region[start + 4] != 2:
        raise ValueError(f"Missing or non-zlib chunk {x},{z}")
    size = int.from_bytes(region[start:start + 4], "big")
    raw = zlib.decompress(region[start + 5:start + 4 + size])
    chunk = nbtlib.File.parse(io.BytesIO(raw))
    if (chunk["xPos"], chunk["zPos"]) != (x, z) or chunk["Status"] not in statuses:
        raise ValueError(f"Incomplete chunk {x},{z}")
    return chunk


def sample(world, site="calvale", include_states=False, containers=None, entities=None):
    import nbtlib

    seed, center_x, center_z = SITES[site]
    if int(nbtlib.load(world / "level.dat")["Data"]["WorldGenSettings"]["seed"]) != seed:
        raise ValueError(f"Unexpected seed in {world}, expected {seed}")
    blocks, loot, regions = {}, [], {}
    for x in range(center_x - 2, center_x + 3):
        for z in range(center_z - 2, center_z + 3):
            chunk = read_chunk(world, x, z, regions)
            for entity in chunk["block_entities"]:
                if entities is not None:
                    entities.append(entity)
                if containers is not None and entity["id"] in ("minecraft:barrel", "zct_cities:tier_barrel"):
                    containers[tuple(int(entity[k]) for k in "xyz")] = entity
                if "LootTable" in entity:
                    loot.append((*[int(entity[k]) for k in "xyz"], str(entity["LootTable"]),
                                 int(entity.get("LootTableSeed", 0))))
            for sec in chunk["sections"]:
                y = int(sec["Y"])
                if not 3 <= y <= 9:
                    continue
                states = sec["block_states"]
                palette = [block_name(p, include_states) for p in states["palette"]]
                bits = max(4, (len(palette) - 1).bit_length())
                width = 64 // bits
                mask = (1 << bits) - 1
                data = states.get("data")
                blocks[x, y, z] = ([palette[0]] * 4096 if len(palette) == 1 else
                                   [palette[(int(data[i // width]) >> (i % width * bits)) & mask]
                                    for i in range(4096)])
    if len(blocks) != 175 or not loot:
        raise ValueError("Incomplete sections or no unopened loot")
    return blocks, sorted(loot)


def main(first, second, site="calvale", include_states=False):
    left, a = sample(first, site, include_states)
    right, b = sample(second, site, include_states)
    changes = Counter()
    chunks = set()
    for key, before in left.items():
        after = right[key]
        if before != after:
            chunks.add((key[0], key[2]))
            changes.update((u, v) for u, v in zip(before, after) if u != v)
    metric = "block state" if include_states else "block ID"
    print(f"Matching chunks by {metric} at Y 48..159:", 25 - len(chunks), "/ 25")
    print("Changed blocks:", sum(changes.values()), changes.most_common(12))
    print("Unopened loot:", Counter(row[3] for row in a))
    if a != b:
        print("Only in first (up to 10):", sorted(set(a) - set(b))[:10])
        print("Only in second (up to 10):", sorted(set(b) - set(a))[:10])
    print("Matching positions, table IDs and seeds:", len(set(a) & set(b)), "of", len(a), len(b))
    # Compare rooms separately so ore and vegetation changes remain visible.
    rooms = {"shop": (3184, 68, -1937, 3193, 71, -1929),
             "office": (3241, 87, -1917, 3247, 90, -1911)}
    if site == "military":
        rooms = {"base west": (1793, 66, 6877, 1805, 74, 6909),
                 "base vehicles": (1826, 67, 6880, 1857, 75, 6925)}
    for label, (x0, y0, z0, x1, y1, z1) in rooms.items():
        def interior(snapshot):
            result = []
            for x in range(x0, x1 + 1):
                for y in range(y0, y1 + 1):
                    for z in range(z0, z1 + 1):
                        section = snapshot[x // 16, y // 16, z // 16]
                        result.append(section[y % 16 * 256 + z % 16 * 16 + x % 16])
            return result
        room = interior(left)
        print(label, len(room), f"{metric}s equal:", room == interior(right),
              Counter(v for v in room if v != "minecraft:air").most_common(8))
    return int(bool(changes) or a != b)


def verify_visit(original, restarted, visit):
    """Check the fixed single-player trial after both processes have stopped."""
    import nbtlib

    targets = {
        "shop": ((3186, 68, -1934), "zct:tier/common/shop", {"minecraft:bread": 1}),
        "office": ((3244, 88, -1914), "zct:tier/rare/office",
                   {"minecraft:emerald": 1, "zct_cities:map_page": 1}),
    }
    pos, table, expected = targets[visit]
    old, new = {}, {}
    _, initial = sample(original, containers=old)
    _, remaining = sample(restarted, containers=new)
    if pos not in old or old[pos].get("LootTable") != table:
        raise ValueError("Expected unopened trial barrel in first world")
    if pos not in new or new[pos]["id"] != old[pos]["id"]:
        raise ValueError("Trial barrel missing or changed type")
    if "LootTable" in new[pos] or "Items" not in new[pos] or new[pos]["Items"]:
        raise ValueError("Trial barrel was not saved empty")
    if len(initial) != 20 or [row for row in initial if row[:3] != pos] != remaining:
        raise ValueError("Unexpected changes to the other loot tables or seeds")
    players = list((restarted / "playerdata").glob("*.dat"))
    if len(players) != 1:
        raise ValueError("Expected a single saved trial player")
    items = Counter()
    for stack in nbtlib.load(players[0])["Inventory"]:
        items[str(stack["id"])] += int(stack["count"])
    if items != expected:
        raise ValueError(f"Unexpected saved inventory: {items}")
    print(visit, "barrel empty, 19 other tables and seeds preserved, inventory", dict(items))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("first", type=Path)
    parser.add_argument("second", type=Path)
    parser.add_argument("--site", choices=SITES, default="calvale")
    parser.add_argument("--states", action="store_true", help="Include all block properties")
    parser.add_argument("--visit", choices=("shop", "office"),
                        help="Check the fixed Calvale loot replay instead of comparing terrain")
    args = parser.parse_args()
    if args.visit:
        if args.site != "calvale" or args.states:
            parser.error("--visit requires Calvale and cannot be combined with --states")
        verify_visit(args.first, args.second, args.visit)
        raise SystemExit(0)
    raise SystemExit(main(args.first, args.second, args.site, args.states))
