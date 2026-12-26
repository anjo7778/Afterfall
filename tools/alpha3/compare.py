"""Compare two stopped seed-3770 trial saves. Requires nbtlib 2.0.4."""
from collections import Counter
from pathlib import Path
import io
import sys
import zlib

import nbtlib


def sample(world):
    if int(nbtlib.load(world / "level.dat")["Data"]["WorldGenSettings"]["seed"]) != 3770:
        raise ValueError(f"Unexpected seed in {world}")
    region = (world / "region/r.6.-4.mca").read_bytes()
    blocks, loot = {}, []
    for x in range(199, 204):
        for z in range(-124, -119):
            index = 4 * (x % 32 + 32 * (z % 32))
            start = int.from_bytes(region[index:index + 3], "big") * 4096
            if not start or region[start + 4] != 2:
                raise ValueError(f"Missing or non-zlib chunk {x},{z}")
            size = int.from_bytes(region[start:start + 4], "big")
            raw = zlib.decompress(region[start + 5:start + 4 + size])
            chunk = nbtlib.File.parse(io.BytesIO(raw))
            if (chunk["xPos"], chunk["zPos"], chunk["Status"]) != (x, z, "minecraft:full"):
                raise ValueError(f"Incomplete chunk {x},{z}")
            for entity in chunk["block_entities"]:
                if "LootTable" in entity:
                    loot.append((*[int(entity[k]) for k in "xyz"], str(entity["LootTable"]),
                                 int(entity.get("LootTableSeed", 0))))
            for sec in chunk["sections"]:
                y = int(sec["Y"])
                if not 3 <= y <= 9:
                    continue
                states = sec["block_states"]
                palette = [str(p["Name"]) for p in states["palette"]]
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


def main(first, second):
    left, a = sample(first)
    right, b = sample(second)
    changes = Counter()
    chunks = set()
    for key, before in left.items():
        after = right[key]
        if before != after:
            chunks.add((key[0], key[2]))
            changes.update((u, v) for u, v in zip(before, after) if u != v)
    print("Matching chunks by block ID at Y 48..159:", 25 - len(chunks), "/ 25")
    print("Changed blocks:", sum(changes.values()), changes.most_common(12))
    print("Unopened loot:", Counter(row[3] for row in a))
    print("Matching positions, table IDs and seeds:", len(set(a) & set(b)), "of", len(a), len(b))
    # Compare rooms separately so ore and vegetation changes remain visible.
    rooms = {"shop": (3184, 68, -1937, 3193, 71, -1929),
             "office": (3241, 87, -1917, 3247, 90, -1911)}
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
        print(label, len(room), "block IDs equal:", room == interior(right),
              Counter(v for v in room if v != "minecraft:air").most_common(8))
    return int(bool(changes) or a != b)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit("Usage: compare.py FIRST_WORLD SECOND_WORLD")
    raise SystemExit(main(*map(Path, sys.argv[1:])))
