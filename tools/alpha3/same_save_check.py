"""Release check inside ONE save, owner decision of December 28, 2026. It never compares two worlds.

Three game processes use the same world, with ZCT Cities alone and normal generation:
1 generates the west of Calvale. 2 reopens it, generates the rest next to it, unloads all of it and loads it again. 3 reopens it.
copies/1 and copies/2 are taken after the first two processes, saves/zct-same is the world after the third.

prepare                  Write the fixture, derived from the frozen GrowthCheck.java.
judge ROOT --exits A B C Compare each copy with the next. Every chunk of the site that was complete must stay exactly the same.

Exit 0 this check passed, 1 damage or a failed run, 2 evidence is missing or a change needs an explanation.
Exit 0 is no release. The report always lists what still blocks one. Read-only. Requires nbtlib 2.0.4.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import compare
import growth_check
import growth_control
import reopen_check
from restart_check import PROCESS
import save_check

REPO = Path(__file__).resolve().parents[2]
DERIVED = "build/alpha3-same-save/java/dev/afterfall/GrowthCheck.java"
WORLD = "zct-same"
REPLACED = (
    ('WORLD = PART == 3 ? "zct-whole" : "zct-grown";', f'WORLD = "{WORLD}";'),
    ('resolve("level.dat")) == (PART == 2)', 'resolve("level.dat")) == (PART != 1)'),
    ("            if (PART == 2) {\n", "            if (PART != 1) {\n"),
    ("if (PART != 2) recordDataPacks(server);", "if (PART == 1) recordDataPacks(server);"),
    ("HOLDING, LEAVE", "HOLDING, UNLOADING, LEAVE"),
    ("    private static int heldFrom;\n", """    private static int heldFrom;
    private static boolean cycled;
    private static final java.util.Set<ChunkPos> UNLOADED = new java.util.HashSet<>();

    @SubscribeEvent
    public static void unloaded(net.neoforged.neoforge.event.level.ChunkEvent.Unload event) {
        if (stage == Stage.UNLOADING && event.getLevel() instanceof net.minecraft.server.level.ServerLevel level
                && level.dimension() == net.minecraft.world.level.Level.OVERWORLD) UNLOADED.add(event.getChunk().getPos());
    }
"""),
    ("chunks.getChunkNow(pos.x, pos.z) == null)", "chunks.getChunkNow(pos.x, pos.z) == null\n"
     "                    || !server.overworld().areEntitiesLoaded(pos.toLong()))"),
    ("            stage = Stage.LEAVE;\n", """            stage = PART == 2 && !cycled ? Stage.UNLOADING : Stage.LEAVE;
            cycled = true;
        } else if (stage == Stage.UNLOADING && UNLOADED.containsAll(wanted())
                && wanted().stream().noneMatch(pos -> server.overworld().areEntitiesLoaded(pos.toLong()))) {
            LogUtils.getLogger().info("AF_ZCT_GROWTH unloaded part={} chunks={}", PART, wanted().size());
            for (var pos : wanted()) chunks.addRegionTicket(TICKET, pos, 0, pos);
            stage = Stage.GENERATING;
"""),
)
MARK = re.compile(r"AF_ZCT_GROWTH (ready|unloaded) part=(\d+) chunks=(\d+)")
STEPS = {1: [("ready", 36)], 2: [("ready", 81), ("unloaded", 81), ("ready", 81)], 3: [("ready", 81)]}
OPEN = (
    "visible seams and damage: a person has to look at the border in the game",
    "opened loot and a carried inventory across new land, unloading and restart. The player here is a spectator without items",
    "zombies, NPCs and settlement progress in a city. This world has none",
    "vehicles, cargo and engine fuel. This profile has none",
    "crashes and sudden exits. Only orderly exits are covered",
    "city gameplay, exploration, zombie population and performance",
)


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The frozen fixture no longer has exactly once: {old.strip()}")
        source = source.replace(old, new)
    return source


def check_logs(root, codes):
    failures, review, found = [], [], []
    for part, code in enumerate(codes, 1):
        path = root / "logs" / f"part{part}.log"
        log = path.read_text(encoding="utf8", errors="replace") if path.is_file() else ""
        for target, problems in zip((failures, review), reopen_check.check_log(log, code, "zct", (), f"DONE part={part}")):
            target.extend(f"Process {part}: {problem}" for problem in problems)
        steps = MARK.findall(log)
        if steps != [(name, str(part), str(count)) for name, count in STEPS[part]]:
            failures.append(f"Process {part}: no proof of the steps {STEPS[part]}, found {steps}")
        found += PROCESS.findall(log)
    print("Processes, part, id and start time", found)
    starts = [int(start) for _, _, start in found]
    if [part for part, _, _ in found] != ["1", "2", "3"] or not starts[0] < starts[1] < starts[2]:
        failures.append("The logs do not show three separate processes in order")
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    return failures, review


def read_entities(world):
    """Map the UUID of every saved entity, passengers included, to its chunk and data. Also return repeated UUIDs."""
    found, repeated = {}, []
    for key, raw in save_check.records(world / "entities"):
        queue = list(save_check.parse(raw).get("Entities", []))
        while queue:
            entity = queue.pop()
            queue += entity.get("Passengers", [])
            uuid = save_check.plain(entity["UUID"])
            if uuid in found:
                repeated.append(f"{entity['id']} in chunk {key}")
            found[uuid] = key, entity
    return found, repeated


def stored(entity):
    """Kind, loot table with seed, and everything stored inside."""
    return str(entity["id"]), save_check.loot(entity), save_check.payloads(entity)


def judge_data(label, rows):
    """rows holds place, old data and new data. Lost, new or altered things fail. Any other change needs an explanation."""
    failures, fields = [], {}
    for place, old, new in rows:
        if old is None or new is None:
            failures.append(f"{label} {'appeared' if old is None else 'lost'}: {(new or old)['id']} at {place}")
        elif stored(old) != stored(new):
            failures.append(f"{label} changed its kind, loot or contents: {old['id']} at {place}")
        else:
            for path, *_ in save_check.differences(old, new):
                fields.setdefault((str(old["id"]), path), []).append(place)
    return failures, [f"{label} {kind}: field {path} changed in {len(places)} places, first {places[0]}"
                      for (kind, path), places in sorted(fields.items())]


def compare_blocks(before, after, keys):
    """Count changed blocks at every height, and return the first place."""
    changes, first = Counter(), None
    for key in sorted(keys):
        if before[key] == after[key]:
            continue
        chunks = [save_check.parse(side[key]) for side in (before, after)]
        if growth_check.block_states(chunks[0]) == growth_check.block_states(chunks[1]):
            continue
        left, right = map(save_check.decode, chunks)
        for y in sorted(left.keys() | right.keys()):
            a, b = (side.get(y, lambda i: "no section") for side in (left, right))
            for i in range(4096):
                if a(i) != b(i):
                    changes[a(i), b(i)] += 1
                    first = first or (16 * key[0] + i % 16, 16 * y + i // 256, 16 * key[1] + i // 16 % 16)
    return changes, first


def compare_pair(before, after, wanted, boxes):
    """Compare one copy with the next. wanted are the site chunks that must be complete in the first one."""
    old, new = map(save_check.full_chunks, (before, after))
    failures, review = save_check.check(before, after, boxes), []
    if missing := sorted(key for key in wanted if key not in old or key not in new):
        return failures + [f"{len(missing)} site chunks are not complete in both copies, first {missing[0]}"], review, Counter()

    changes, first = compare_blocks(old, new, wanted)
    print("Finished site chunks compared", len(wanted), " changed blocks", sum(changes.values()))
    if changes:
        sculk = sum(count for pair, count in changes.items() if "sculk" in "".join(pair))
        failures.append(f"{sum(changes.values())} blocks changed in finished chunks, {sculk} of them sculk, "
                        f"first at {first}: {changes.most_common(5)}")
    ticked, _ = compare_blocks(old, new, (old.keys() & new.keys()) - wanted)
    print("Not judged, changed blocks in complete chunks outside the site, where the game may tick:", ticked.most_common(5))

    seen, sides = Counter(), ({}, {})
    for key in sorted(wanted):
        chunks = [save_check.parse(side[key]) for side in (old, new)]
        for found, chunk in zip(sides, chunks):
            found.update((save_check.position(entity), entity) for entity in chunk.get("block_entities", []))
        seen["chunks with sculk"] += any("sculk" in str(entry["Name"]) for section in chunks[0]["sections"]
                                         if "block_states" in section for entry in section["block_states"]["palette"])
        if save_check.plain(chunks[0].get("structures", {})) != save_check.plain(chunks[1].get("structures", {})):
            review.append(f"The structure records of chunk {key} changed")
    seen["unopened containers"] = sum("LootTable" in entity for entity in sides[0].values())
    result = judge_data("Block entity", [(pos, sides[0].get(pos), sides[1].get(pos)) for pos in sorted(sides[0].keys() | sides[1].keys())])

    (left, _), (right, repeated) = map(read_entities, (before, after))
    failures += [f"Entity saved twice: {row}" for row in repeated]
    if left and not left.keys() & right.keys():
        failures.append("No entity of the first copy is in the second one, so these are not copies of one world")
    rows, outside = [], []
    for uuid in left.keys() | right.keys():
        (place, a), (now, b) = left.get(uuid, (None, None)), right.get(uuid, (None, None))
        if place in wanted or now in wanted:
            if a and b and place != now:
                failures.append(f"Entity moved from chunk {place} to {now}: {a['id']}")
            rows.append((place or now, a, b))
            seen["entities"] += place in wanted
        elif place in old and b is None:
            outside.append(str(a["id"]))
            if "LootTable" in a or "Items" in a:
                failures.append(f"Entity with loot lost outside the site: {a['id']} in chunk {place}")
    if outside:
        review.append(f"Entities gone from chunks outside the site: {dict(Counter(outside))}")
    for found in (result, judge_data("Entity", sorted(rows, key=lambda row: row[0]))):
        failures += found[0]
        review += found[1]
    print("Compared in finished site chunks:", dict(seen), " block entities", len(sides[0]), "to", len(sides[1]))
    return failures, review, seen


def check_time_and_player(worlds):
    import nbtlib

    data = [nbtlib.load(world / "level.dat")["Data"] for world in worlds]
    failures = []
    played = [int(row.get("LastPlayed", 0)) for row in data]
    if not played[0] < played[1] < played[2]:
        failures.append(f"The three copies were not saved one after the other: {played}")
    things = [[save_check.plain(row.get("Player", {}).get(name, [])) for name in ("Inventory", "EnderItems")] for row in data]
    if not things[0] == things[1] == things[2]:
        failures.append("The player's inventory or ender chest changed")
    return failures


def judge(root, codes):
    failures, review = check_logs(root, codes)
    worlds = root / "copies/1", root / "copies/2", root / "saves" / WORLD
    if not all((world / "level.dat").is_file() for world in worlds):
        return failures + ["Not all three copies of the world exist, so nothing was compared"], review
    try:
        review += growth_check.check_absent(worlds[0])  # Otherwise nothing new was generated after the restart.
        failures += check_time_and_player(worlds)
        failures += [f"First copy: entity saved twice: {row}" for row in read_entities(worlds[0])[1]]
        total = Counter()
        for number, wanted, boxes in ((1, growth_check.OLD, [growth_check.SHOP]), (2, growth_check.SITE, growth_check.ZCT["boxes"])):
            print(f"--- Copy {number} against copy {number + 1} of the same world")
            *found, seen = compare_pair(*worlds[number - 1:number + 1], wanted, boxes)
            for target, problems in zip((failures, review), found):
                target.extend(f"Step {number}: {problem}" for problem in problems)
            total += seen
        for name in ("chunks with sculk", "unopened containers", "entities"):
            if not total[name]:
                review.append(f"No {name} in the finished site chunks, so nothing shows that they survive")
        for number, world in enumerate(worlds[1:], 2):
            kinds = dict(Counter(row[3].rsplit("/", 1)[-1] for row in compare.sample(world, growth_check.ZCT["site"])[1]))
            print(f"Unopened containers of the known rooms in copy {number}", kinds)
            if kinds != growth_check.ZCT["loot"]:
                failures.append(f"Copy {number}: the rooms should hold {growth_check.ZCT['loot']}, found {kinds}")
    except (KeyError, OSError, ValueError) as problem:
        failures.append(f"The copies could not be compared: {problem!r}")
    return failures, review


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, copies and saves")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / growth_control.FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}")
        return 0
    failures, review = judge(args.root, args.exits)
    for problem in failures:
        print("FAIL", problem)
    for problem in review:
        print("INCOMPLETE", problem)
    print("SAME SAVE:", "FAILED" if failures else "INCOMPLETE" if review else
          "PASSED for new land, unloading and restarts at Calvale, one world, ZCT Cities alone")
    print("RELEASE: BLOCKED. Not covered by this check:")
    for row in OPEN:
        print("  -", row)
    return 1 if failures else 2 if review else 0


if __name__ == "__main__":
    raise SystemExit(main())
