"""Compare two stopped copies of one save: settings, player, containers, loot seeds and buildings.

Read-only. Overworld block data and glue only. Other entities, other dimensions and mod data files are not checked.
Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
import io
from pathlib import Path
import re
import zlib

from compare import block_name


FULL = "minecraft:full"
YAW = {"south": 0, "west": 90, "north": 180, "east": 270}
TICKING = {"Motion", "OnGround", "Air", "Fire", "FallDistance", "PortalCooldown"}  # May change without any damage.


def parse(raw):
    import nbtlib  # Only save parsing needs it.

    return nbtlib.File.parse(io.BytesIO(raw))


def records(folder):
    """Yield the chunk position and decompressed NBT bytes of every record in a folder of region files."""
    for path in sorted(folder.glob("r.*.*.mca")):
        _, rx, rz, _ = path.name.split(".")
        data = path.read_bytes()
        for i in range(1024):
            start = int.from_bytes(data[4*i:4*i+3], "big") * 4096
            if not start:
                continue
            if start < 8192 or start + 5 > len(data) or data[start + 4] != 2:
                raise ValueError(f"Unsupported chunk record {path} slot {i}")
            size = int.from_bytes(data[start:start + 4], "big")
            if size < 2 or start + 4 + size > len(data):
                raise ValueError(f"Truncated chunk record {path} slot {i}")
            yield (32 * int(rx) + i % 32, 32 * int(rz) + i // 32), zlib.decompress(data[start + 5:start + 4 + size])


def full_chunks(world):
    """Return decompressed NBT bytes for every fully generated overworld chunk."""
    result = {}
    for key, raw in records(world / "region"):
        if raw.startswith(b"\x0a\x00\x00\x08\x00\x06Status"):
            status = raw[14:14 + int.from_bytes(raw[12:14], "big")].decode("utf8")
        else:
            status = str(parse(raw)["Status"])
        if status == FULL:
            result[key] = raw
    if not result:
        raise ValueError(f"No full overworld chunks in {world}")
    return result


def position(entity):
    return tuple(int(entity[k]) for k in "xyz")


def loot(entity):
    if "LootTable" not in entity:
        return None
    return str(entity["LootTable"]), int(entity.get("LootTableSeed", 0))


def containers(raw):
    if b"LootTable" not in raw and b"Items" not in raw:
        return {}
    return {position(e): e for e in parse(raw).get("block_entities", [])
            if "LootTable" in e or "Items" in e}


def stacks(items):
    """Count items in a plain slot list. Other inventory layouts are compared but not counted."""
    if not isinstance(items, list):
        return {}
    counts = Counter()
    for stack in items:
        counts[str(stack["id"])] += int(stack.get("count", 1))
    return dict(counts)


def pack_files(world, name):
    """Read an enabled file pack as a folder or a zip file, or return None if it is not in the save."""
    path = world / "datapacks" / name.removeprefix("file/")
    if path.is_file():
        return {path.suffix: path.read_bytes()}
    if path.is_dir():
        return {f.relative_to(path).as_posix(): f.read_bytes() for f in sorted(path.rglob("*")) if f.is_file()}
    return None


def check_packs(before, after, old_packs, new_packs):
    """Compare the files of enabled packs. A pack with a new name is still a failure in check_level."""
    problems = []
    old, new = ([p for p in packs if p.startswith("file/")] for packs in (old_packs, new_packs))
    pairs = [(p, p) for p in old if p in new]
    pairs += [(p, q) for p in old if p not in new for q in new if q not in old]
    for p, q in pairs:
        a, b = pack_files(before, p), pack_files(after, q)
        if a is None or b is None:
            print(f"Pack files of {p} and {q} not compared, missing from a save")
        elif a == b:
            print(f"Pack files of {p} and {q} are identical, {len(a)} files")
        else:
            changed = sorted(name for name in a.keys() | b.keys() if a.get(name) != b.get(name))
            print(f"Pack files of {p} and {q} differ: {changed[:5]}")
            if p == q:
                problems.append(f"Data pack {p} has {len(changed)} changed files, first {changed[0]}")
    return problems


def schema(root):
    """Describe level.dat by key names and entry counts only. Values are never shown."""
    parts = []
    for path in ((), ("Data",), ("Data", "DataPacks"), ("fml",)):
        tag = root
        for key in path:
            tag = tag.get(key) if isinstance(tag, dict) else None
        keys = "absent"
        if isinstance(tag, dict):
            keys = " ".join(f"{key}[{len(value)}]" if isinstance(value, (dict, list)) else str(key)
                            for key, value in sorted(tag.items())) or "empty"
        parts.append(f"{'.'.join(('level.dat', *path))}: {keys}")
    return "; ".join(parts)


def check_level(before, after, server_saves=False):
    import nbtlib

    problems, sides = [], []
    for world in (before, after):
        root = nbtlib.load(world / "level.dat")
        data = root["Data"]
        mods = {str(m["ModId"]): str(m["ModVersion"]) for m in root.get("fml", {}).get("LoadingModList", [])}
        packs = [str(p) for p in data.get("DataPacks", {}).get("Enabled", [])]
        missing = [name for name, found in (("mod list", mods), ("enabled data pack list", packs)) if not found]
        if missing:
            raise ValueError(f"Missing {' and '.join(missing)} in {world}. {schema(root)}")
        sides.append((data, mods, packs))
    (old, old_mods, old_packs), (new, new_mods, new_packs) = sides
    if old["WorldGenSettings"] != new["WorldGenSettings"]:
        problems.append("World generation settings changed")
    if old_mods != new_mods:
        changed = sorted(m for m in old_mods.keys() | new_mods.keys() if old_mods.get(m) != new_mods.get(m))
        problems.append(f"Mod list changed: {changed}")
    if old_packs != new_packs:
        problems.append(f"Enabled data packs changed: {old_packs} to {new_packs}")
    problems += check_packs(before, after, old_packs, new_packs)
    guns = {"tacz", "zct_lights"} & new_mods.keys()
    if guns and any("no-tacz" in p for p in new_packs):
        problems.append(f"The no-tacz overlay is enabled together with {sorted(guns)}")
    print("Seed", int(new["WorldGenSettings"]["seed"]), "mods", len(new_mods), "data packs", new_packs)
    if server_saves:
        print("Player data not checked, dedicated server saves")
    elif "Player" not in new:
        problems.append("No single-player data in the second level.dat")
    else:
        for label, data in (("first", old), ("second", new)):
            if "Player" in data:
                print(f"Player inventory in {label} save", stacks(data["Player"].get("Inventory", [])))
    return problems


def check_containers(before, after, touched=()):
    """Every container in an old full chunk must be unchanged, except the ones listed as opened."""
    problems, tables = [], Counter()
    touched, seen = set(touched), set()
    opened = unseeded = 0
    for key, raw in before.items():
        if key not in after:
            continue  # Reported once by check_chunks.
        old, new = containers(raw), containers(after[key])
        for pos in sorted(old.keys() | new.keys()):
            a, b = old.get(pos), new.get(pos)
            if a is None:
                problems.append(f"New container {b['id']} at {pos}")
                continue
            seen.add(pos)
            if b is None or a["id"] != b["id"]:
                problems.append(f"Container {a['id']} at {pos} missing or changed type")
                continue
            table = loot(a)
            if table:
                tables[table[0]] += 1
                unseeded += not table[1]
            else:
                opened += 1
            if pos in touched:
                if loot(b):
                    problems.append(f"Container at {pos} listed as opened but still holds {loot(b)}")
                else:
                    print("Opened", pos, table, "now holds", stacks(b.get("Items", [])))
            elif loot(b) != table:
                problems.append(f"Loot at {pos} changed from {table} to {loot(b)}")
            elif a.get("Items") != b.get("Items"):
                problems.append(f"Contents at {pos} changed")
    for pos in sorted(touched - seen):
        problems.append(f"No container at {pos} in the first save")
    print("Unopened containers in the first save", sum(tables.values()), dict(tables))
    print("Containers without a loot table", opened, " loot tables without a fixed seed", unseeded)
    if not tables and not opened:
        problems.append("No containers found, nothing was compared")
    return problems


def check_chunks(before, after):
    missing = sorted(before.keys() - after.keys())
    print("Full chunks", len(before), "to", len(after))
    return [f"{len(missing)} full chunks lost, first {missing[0]}"] if missing else []


def glue(world):
    """Count the saved glue entities by id, position and data. Glue holds the blocks of a vehicle together."""
    found = Counter()
    for _, raw in records(world / "entities"):
        if b"glue" not in raw:
            continue
        for entity in parse(raw).get("Entities", []):
            if str(entity["id"]).endswith("glue"):
                place = tuple(float(v) for v in entity["Pos"])
                found[str(entity["id"]), place, plain({k: v for k, v in entity.items() if k not in TICKING})] += 1
    return found


def check_glue(before, after):
    """Fail on lost or changed glue. New glue is only counted, because more chunks may have been saved."""
    old, new = glue(before), glue(after)
    print("Glue entities", sum(old.values()), "to", sum(new.values()))
    lost = old - new
    if not lost:
        return []
    kind, place, data = min(lost, key=lambda row: row[:2])
    same = next((row for row in new - old if row[:2] == (kind, place)), None)
    if same:  # Field names only, so a failed run shows what to look at.
        a, b = dict(data), dict(same[2])
        print("Changed fields of that glue entity", sorted(key for key in a.keys() | b.keys() if a.get(key) != b.get(key)))
    return [f"{sum(lost.values())} glue entities lost or changed, first {kind} at {place}"]


def decode(chunk):
    """Map section Y to a function returning the block state at a local index."""
    result = {}
    for section in chunk["sections"]:
        if "block_states" not in section:
            continue
        states = section["block_states"]
        palette = [block_name(p, True) for p in states["palette"]]
        if len(palette) == 1:
            result[int(section["Y"])] = lambda i, only=palette[0]: only
            continue
        bits = max(4, (len(palette) - 1).bit_length())
        longs = [int(v) for v in states["data"]]
        result[int(section["Y"])] = lambda i, p=palette, d=longs, b=bits, w=64 // bits: (
            p[(d[i // w] >> (i % w * b)) & ((1 << b) - 1)])
    return result


def plain(tag):
    """Hashable copy of a tag, ignoring compound key order."""
    if isinstance(tag, dict):
        return tuple(sorted((str(k), plain(v)) for k, v in tag.items()))
    if isinstance(tag, str):
        return str(tag)
    if hasattr(tag, "__iter__"):
        return tuple(plain(v) for v in tag)
    return tag.item() if hasattr(tag, "item") else tag


def payloads(tag, root=True):
    """Count the items, fluids and block materials stored anywhere inside a block entity."""
    found = Counter()
    if isinstance(tag, dict):
        name = tag.get("Name")
        if isinstance(name, str) and ":" in name and name != "minecraft:air":
            found["block", str(name), plain(tag.get("Properties", {}))] += 1
        # The root id names the block entity itself.
        if not root and isinstance(tag.get("id"), str) and tag["id"] != "minecraft:air":
            found["stack", str(tag["id"]), plain(tag.get("components", {}))] += int(tag.get("count", 1))
        for key, value in tag.items():
            if key != "components":  # Already part of its stack.
                found += payloads(value, False)
    elif isinstance(tag, list):
        for value in tag:
            found += payloads(value, False)
    return found


def differences(a, b, path=""):
    """Yield every differing field as path, kind, old value and new value."""
    if isinstance(a, dict) and isinstance(b, dict):
        for key in sorted(a.keys() | b.keys()):
            where = f"{path}.{key}" if path else str(key)
            if key not in b:
                yield where, "removed", a[key], None
            elif key not in a:
                yield where, "added", None, b[key]
            else:
                yield from differences(a[key], b[key], where)
    elif isinstance(a, list) and isinstance(b, list) and len(a) == len(b):
        for u, v in zip(a, b):
            yield from differences(u, v, path + "[]")
    elif plain(a) != plain(b):
        yield path, "changed", a, b


def check_data(old, new, opened=(), blocks=None):
    """Fail on lost items or materials. Report every other difference without calling it harmless.

    Each distinct change is listed with its block state, so a stored direction can be checked
    against the way the block faces.
    """
    problems, fields = [], {}
    for pos in sorted(old.keys() & new.keys()):
        a, b = old[pos], new[pos]
        for path, kind, u, v in differences(a, b):
            fields.setdefault((str(a["id"]), path, kind), []).append((pos, u, v))
        lost = payloads(a) - payloads(b)
        if lost and pos not in opened:
            names = [(name, count) for (_, name, _), count in lost.items()]
            problems.append(f"{a['id']} at {pos} lost or altered stored {names}")
    for (kind, path, change), rows in sorted(fields.items()):
        print(f"REVIEW {kind} {path} {change} in {len(rows)} places")
        groups = {}
        for pos, u, v in rows:
            groups.setdefault(((blocks or {}).get(pos), str(u)[:80], str(v)[:80]), []).append(pos)
        for (block, u, v), places in groups.items():
            print(f"  {len(places)}x {u} to {v}, block {block}, first at {places[0]}")
    return problems


def directions(label, entities, blocks):
    """Count stored directions that agree with the block state, including unchanged ones.

    Information only. A cannon mount that was aimed on purpose can differ from its block.
    """
    counts = {}
    for pos, entity in sorted(entities.items()):
        facing = re.search(r"[\[,]facing=(\w+)", blocks.get(pos, ""))
        if not facing:
            continue
        if "Facing" in entity:
            counts.setdefault((str(entity["id"]), "Facing"), []).append(
                (str(entity["Facing"]) == facing[1], pos, str(entity["Facing"]), facing[1]))
        if "CannonYaw" in entity and facing[1] in YAW:
            yaw = float(entity["CannonYaw"]) % 360
            counts.setdefault((str(entity["id"]), "CannonYaw"), []).append(
                (abs(yaw - YAW[facing[1]]) < 0.01, pos, yaw, facing[1]))
    for (kind, field), rows in sorted(counts.items()):
        wrong = [row[1:] for row in rows if not row[0]]
        print(f"Directions in {label} save, {kind} {field}: {len(rows) - len(wrong)} agree with the block, "
              f"{len(wrong)} differ" + "".join(f"\n  {pos} stores {value}, block faces {way}" for pos, value, way in wrong))


def check_building(before, after, box, opened=()):
    """Require identical block states, block entity types and stored items in an inclusive box."""
    x0, y0, z0, x1, y1, z1 = box
    if x0 > x1 or y0 > y1 or z0 > z1:
        raise ValueError(f"Building corners must be ordered low to high: {box}")
    problems, changes, first = [], Counter(), None
    solid = total = 0
    entities, blocks, old_blocks = [{}, {}], {}, {}
    for cx in range(x0 // 16, x1 // 16 + 1):
        for cz in range(z0 // 16, z1 // 16 + 1):
            if (cx, cz) not in before or (cx, cz) not in after:
                raise ValueError(f"Building {box} needs full chunk {(cx, cz)} in both saves")
            pair = [parse(side[cx, cz]) for side in (before, after)]
            for found, chunk in zip(entities, pair):
                for e in chunk.get("block_entities", []):
                    if all(low <= v <= high for low, v, high in zip(box[:3], position(e), box[3:])):
                        found[position(e)] = e
            left, right = map(decode, pair)
            for y in range(y0, y1 + 1):
                if y // 16 not in left or y // 16 not in right:
                    raise ValueError(f"Building {box} has no saved section at Y {y}")
                a, b = left[y // 16], right[y // 16]
                for z in range(max(z0, cz * 16), min(z1, cz * 16 + 15) + 1):
                    for x in range(max(x0, cx * 16), min(x1, cx * 16 + 15) + 1):
                        i = y % 16 * 256 + z % 16 * 16 + x % 16
                        u, v = a(i), b(i)
                        total += 1
                        if (x, y, z) in entities[1]:
                            blocks[x, y, z] = v
                        if (x, y, z) in entities[0]:
                            old_blocks[x, y, z] = u
                        solid += u != "minecraft:air"
                        if u != v:
                            changes[u, v] += 1
                            first = first or (x, y, z)
    if not solid:
        raise ValueError(f"Building {box} is empty in the first save")
    if changes:
        problems.append(f"Building {box} has {sum(changes.values())} changed blocks, first at {first}: "
                        f"{changes.most_common(5)}")
    old, new = entities
    kinds = [{p: str(e["id"]) for p, e in side.items()} for side in entities]
    if kinds[0] != kinds[1]:
        wrong = sorted(p for p in old.keys() | new.keys() if kinds[0].get(p) != kinds[1].get(p))
        problems.append(f"Building {box} has {len(wrong)} missing, new or changed block entities, first at {wrong[0]}")
    data = [p for p in old.keys() & new.keys() if plain(old[p]) != plain(new[p])]
    print(f"Building {box}: {total} positions, {solid} not air, {sum(changes.values())} changed, "
          f"{len(old)} block entities, {len(data)} with different data", sorted(data)[:5])
    directions("first", old, old_blocks)
    directions("second", new, blocks)
    return problems + check_data(old, new, opened, blocks)


def check(before, after, buildings=(), touched=(), server_saves=False):
    if before.resolve() == after.resolve():
        raise ValueError("Both paths are the same save")
    problems = check_level(before, after, server_saves)
    old, new = full_chunks(before), full_chunks(after)
    problems += check_chunks(old, new)
    problems += check_containers(old, new, touched)
    problems += check_glue(before, after)
    for box in buildings:
        problems += check_building(old, new, box, touched)
    return problems


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before", type=Path)
    parser.add_argument("after", type=Path)
    parser.add_argument("--building", type=int, nargs=6, action="append", default=[],
                        metavar=("X0", "Y0", "Z0", "X1", "Y1", "Z1"), help="Inclusive box that must not change")
    parser.add_argument("--touched", type=int, nargs=3, action="append", default=[],
                        metavar=("X", "Y", "Z"), help="Container opened between the two copies")
    parser.add_argument("--server-saves", action="store_true", help="Do not require single-player data")
    args = parser.parse_args(argv)
    problems = check(args.before, args.after, [tuple(b) for b in args.building],
                     [tuple(t) for t in args.touched], args.server_saves)
    for problem in problems:
        print("FAIL", problem)
    if not args.building:
        print("No building box given, blocks were not compared")
    if not problems:
        print("PASS for the checks listed above. REVIEW lines, if any, are not judged")
    return int(bool(problems))


if __name__ == "__main__":
    raise SystemExit(main())
