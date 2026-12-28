"""Compare the first saves of two worlds that were generated separately from the same seed and profile.

The known buildings, block entities, stored vehicle items, glue and unopened loot tables with their seeds must match.
Rolled loot is random and never has to match. Natural terrain may differ and is only listed.
Use it on two fresh, unopened saves. save_check.py is the tool for two copies of one world.
Read-only. Exit 0 pass, 1 failure, 2 incomplete evidence that needs a person. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path

import compare
import save_check
from reopen_check import SCOPES
from verify_vehicles import vehicle_parts

# Earlier same-seed pairs differed in stone, ore, moss and plants. Any other block needs a person.
NATURAL = {"minecraft:" + name for name in (
    "air cave_air water bubble_column stone deepslate granite diorite andesite tuff calcite dirt coarse_dirt rooted_dirt "
    "grass_block gravel sand clay moss_block moss_carpet azalea flowering_azalea short_grass tall_grass fern large_fern "
    "vine glow_lichen snow coal_ore iron_ore copper_ore gold_ore redstone_ore lapis_ore diamond_ore emerald_ore "
    "deepslate_coal_ore deepslate_iron_ore deepslate_copper_ore deepslate_gold_ore deepslate_redstone_ore "
    "deepslate_lapis_ore deepslate_diamond_ore deepslate_emerald_ore").split()}


def check_blocks(left, right, boxes):
    """Block states of the 25 chunks. Exact inside the known boxes, elsewhere only natural blocks may differ."""
    inside, outside, first = Counter(), Counter(), None
    for (cx, cy, cz), before in left.items():
        after = right[cx, cy, cz]
        if before == after:
            continue
        for i, pair in enumerate(zip(before, after)):
            if pair[0] == pair[1]:
                continue
            pos = 16 * cx + i % 16, 16 * cy + i // 256, 16 * cz + i // 16 % 16
            if any(all(low <= v <= high for low, v, high in zip(box[:3], pos, box[3:])) for box in boxes):
                inside[pair] += 1
                first = first or pos
            else:
                outside[pair] += 1
    print("Different block states in the known boxes", sum(inside.values()), " elsewhere", sum(outside.values()),
          outside.most_common(12))
    unknown = Counter({pair: count for pair, count in outside.items()
                       if any(state.split("[")[0] not in NATURAL for state in pair)})
    failures = [f"{sum(inside.values())} blocks differ in the known boxes, first at {first}: "
                f"{inside.most_common(5)}"] if inside else []
    review = [f"{sum(unknown.values())} differences outside the boxes are not known natural blocks: "
              f"{unknown.most_common(5)}"] if unknown else []
    return failures, review


def holds_loot(entity):
    """Containers are compared by check_containers, because opened ones hold random items."""
    return "LootTable" in entity or isinstance(entity.get("Items"), list)


def check_block_entities(left, right):
    """The same block entities in the 25 chunks, with the same stored items and materials, in both directions."""
    failures = []
    for pos in sorted(left.keys() | right.keys()):
        a, b = left.get(pos), right.get(pos)
        kinds = [str(entity["id"]) if entity else "nothing" for entity in (a, b)]
        if kinds[0] != kinds[1]:
            failures.append(f"Block entity at {pos}: {kinds[0]} in the first world, {kinds[1]} in the second")
        elif not holds_loot(a) and not holds_loot(b):
            old, new = save_check.payloads(a), save_check.payloads(b)
            if old != new:
                only = [[(name, count) for (_, name, _), count in part.items()] for part in (old - new, new - old)]
                failures.append(f"{kinds[0]} at {pos} stores different items or materials, "
                                f"only first {only[0]}, only second {only[1]}")
    print("Block entities in the 25 chunks", len(left), "and", len(right))
    # Prints every other field that differs, such as engine fuel or a cannon direction. Losses are already judged.
    plain = [{pos: entity for pos, entity in side.items() if not holds_loot(entity)} for side in (left, right)]
    save_check.check_data(*plain)
    return failures


def check_containers(first, second, site):
    """Unopened containers in every chunk that is complete in both worlds."""
    failures, review, tables, unseeded = [], [], Counter(), 0
    for key in sorted(first.keys() & second.keys()):
        old, new = save_check.containers(first[key]), save_check.containers(second[key])
        for pos in sorted(old.keys() | new.keys()):
            a, b = old.get(pos), new.get(pos)
            u, v = (entity and save_check.loot(entity) for entity in (a, b))
            if u or v:
                if u:
                    tables[u[0]] += 1
                    unseeded += not u[1]
                if u != v or a["id"] != b["id"]:
                    # A dungeon chest depends on terrain features, which may differ like the terrain does.
                    target = failures if any(row and row[0].startswith("zct") for row in (u, v)) else review
                    target.append(f"Unopened loot at {pos}: {u} in the first world, {v} in the second")
            elif a is None or b is None:
                if key not in site:  # Already reported inside the site.
                    review.append(f"Container without a loot table at {pos} exists in one world only")
            elif isinstance(a.get("Items"), list) and save_check.plain(a["Items"]) != save_check.plain(b.get("Items", [])):
                review.append(f"Contents without a loot table differ at {pos}. Rolled loot is not expected to match")
    print("Unopened containers in the common chunks of the first world", dict(tables), " without a fixed seed", unseeded)
    return failures, review


def entities(world, common):
    """All saved glue and entity loot, other entities in the common chunks by id, all UUIDs, and glue by chunk.

    The game saves an entity in the record of the chunk at its position, whether or not that chunk is complete.
    So glue is never filtered by chunk here. Its chunk is part of the row, and check_entities decides what it proves.
    """
    glue, loot, others, ids, held = Counter(), Counter(), Counter(), set(), Counter()
    for key, raw in save_check.records(world / "entities"):
        for entity in save_check.parse(raw).get("Entities", []):
            kind, place = str(entity["id"]), tuple(float(v) for v in entity["Pos"])
            if "UUID" in entity:
                ids.add(save_check.plain(entity["UUID"]))
            if kind.endswith("glue"):
                # The UUID is random, so it differs between two worlds with equal glue.
                glue[kind, place, save_check.plain({k: v for k, v in entity.items()
                                                    if k != "UUID" and k not in save_check.TICKING}), key] += 1
                held[key] += 1
            elif "LootTable" in entity:
                loot[kind, tuple(int(v // 1) for v in place), save_check.loot(entity), key] += 1
            elif key in common:
                others[kind] += 1
    return glue, loot, others, ids, held


def waiting_glue(world, complete):
    """Count glue stored inside unfinished chunks, which the game has not created yet. Only for the report."""
    return sum(str(entity["id"]).endswith("glue")
               for key, raw in save_check.records(world / "region") if key not in complete and b"glue" in raw
               for entity in save_check.parse(raw).get("entities", []))


def check_entities(first, second, common, need_glue):
    failures, review = [], []
    (glue, loot, others, ids, held), (glue2, loot2, others2, ids2, held2) = (
        entities(world, common) for world in (first, second))
    print("Glue entities", sum(glue.values()), "and", sum(glue2.values()),
          " entities with a loot table", sum(loot.values()), "and", sum(loot2.values()))
    for key in sorted(held.keys() | held2.keys()):
        print(f"Glue entities in chunk {key}: {held[key]} and {held2[key]}, chunk "
              + ("complete in both worlds" if key in common else "not complete in both worlds"))
    for label, a, b in (("glue entities", glue, glue2), ("entities with a loot table", loot, loot2)):
        for side, rows, other in (("first", a - b, b), ("second", b - a, a)):
            known = {row[:2] for row in other}
            # Outside the common chunks one world may simply have generated less. That is unproven, not equal.
            # The same entity with other data was generated by both, so it is a real difference anywhere.
            open_rows = {row: count for row, count in rows.items() if row[3] not in common and row[:2] not in known}
            sure = {row: count for row, count in rows.items() if row not in open_rows}
            for target, part, where in ((failures, sure, ""), (review, open_rows, " in chunks not complete in both")):
                if part:
                    kind, place, *_ = min(part, key=lambda row: row[:2])
                    target.append(f"{sum(part.values())} {label} only in the {side} world{where}, first {kind} at {place}")
    if others != others2:
        print("REVIEW other entities differ in number, only first", dict(others - others2),
              " only second", dict(others2 - others))
    if need_glue and not glue and not glue2:
        review.append("No vehicle glue found, so glue was not compared")
    if ids & ids2:
        review.append(f"{len(ids & ids2)} entities have the same random UUID in both worlds. They may be copies of one world")
    return failures, review


def check_separate(first, second):
    """A copied save would match itself. Two separate worlds were last played at different times."""
    import nbtlib

    times = [nbtlib.load(world / "level.dat")["Data"].get("LastPlayed") for world in (first, second)]
    if None in times or times[0] == times[1]:
        return ["The save times do not show two separate worlds"]
    return []


def check(first, second, scope):
    """Return the failures and what is missing for a pass."""
    if first.resolve() == second.resolve():
        raise ValueError("Both paths are the same save")
    expected = SCOPES[scope]
    failures, review = save_check.check_level(first, second), check_separate(first, second)
    sides, blocks = [], []
    for world in (first, second):
        found = []
        states, loot = compare.sample(world, expected["site"], include_states=True, entities=found)
        blocks.append(states)
        sides.append({save_check.position(entity): entity for entity in found})
        if world == first:  # The comparison carries this over to the second world.
            kinds = dict(Counter(row[3].rsplit("/", 1)[-1] for row in loot))
            if kinds != expected["loot"]:
                failures.append(f"The first world is not the known unopened site: "
                                f"expected {expected['loot']}, found {kinds}")
            if expected["parts"] and dict(vehicle_parts(found)) != expected["parts"]:
                failures.append(f"Vehicle parts in the first world: expected {expected['parts']}, "
                                f"found {dict(vehicle_parts(found))}")
    failures += check_block_entities(*sides)
    chunks = [save_check.full_chunks(world) for world in (first, second)]
    common = chunks[0].keys() & chunks[1].keys()
    print("Complete chunks", len(chunks[0]), "and", len(chunks[1]), " compared for containers", len(common))
    if expected["glue"]:
        print("Glue entities still waiting in unfinished chunks",
              " and ".join(str(waiting_glue(world, full)) for world, full in zip((first, second), chunks)))
    for result in (check_blocks(*blocks, expected["boxes"]),
                   check_containers(*chunks, {(x, z) for x, _, z in blocks[0]}),
                   check_entities(first, second, common, expected["glue"])):
        failures += result[0]
        review += result[1]
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("first", type=Path, help="First stopped save of one fresh world")
    parser.add_argument("second", type=Path, help="First stopped save of another fresh world")
    parser.add_argument("--scope", choices=SCOPES, required=True, help="Mods that were installed for both")
    args = parser.parse_args(argv)
    try:
        failures, review = check(args.first, args.second, args.scope)
    except (KeyError, OSError, ValueError) as problem:
        failures, review = [f"The worlds could not be compared: {problem!r}"], []
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    if failures:
        return 1
    if review:
        return 2
    print(f"PASS scope {args.scope}: two fresh worlds agree. Rolled loot was not compared. "
          "REVIEW lines and natural terrain differences, if any, are not judged")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
