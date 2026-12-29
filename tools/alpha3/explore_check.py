"""Does Calvale stay the same while a player explores? One save on NeoForge 21.1.262 with ZCT Cities, TaCZ and LesRaisins.

The other loot and building checks hold the city chunks with tickets. Here only the player's own presence loads them, so they tick, unload for
real while the player is away, and load again. Three game processes use the same world:
1 opens loot containers and takes the contents of up to two.  2 visits new land in the east.  3 visits new land in the west,
then the east again. Processes 2 and 3 return to the site before they close. The player is placed at each stop, there is no route.

prepare                  Write the fixture, derived from the frozen GunCityCheck.java.
judge ROOT --exits A B C Read-only. Requires nbtlib 2.0.4.

Loot, containers, inventory and both known rooms are judged by loot_persist_check.py with its rules unchanged. Any other changed
block in the explored land, and any entity that vanished without proof, makes the result incomplete.
Exit 0 passed, 1 damage or a failed run, 2 incomplete, 3 incomplete only because of vanished entities that entity_life.py
explains one by one. 3 is not a pass. No exit is a release.
"""
import argparse
from collections import Counter
from pathlib import Path
import re

import compare
import entity_life
import gun_city_check
import gun_restart_check
import loot_persist_check
import same_save_check
import same_save_guns
import save_check
from reopen_check import CHUNKS, PASSES, SCOPES, check_log
from state_check import check_random_ticks

REPO = Path(__file__).resolve().parents[2]
DERIVED = "build/alpha3-explore/java/dev/afterfall/GunCityCheck.java"
SEED, *CENTER = compare.SITES["calvale"]
RADIUS = 4
LOOT, BOXES = SCOPES["zct"]["loot"], SCOPES["zct"]["boxes"]
# Stops by process, in chunks east of the site. The area at 9 touches the site. From 18, the whole site is out of reach.
FAR = 18
TRIPS = {1: (), 2: (9, FAR, 0), 3: (-9, -FAR, 9, 0)}
MARK = re.compile(r"AF_ZCT_TRIP stop pass=(\d+) east=(-?\d+) chunks=(\d+) site=(\d+) unloaded=(\d+)")
STOPS = ", ".join("{" + ", ".join(map(str, trip)) + "}" for trip in TRIPS.values())
METHODS = """    /** Loads nothing itself. The game loads what is within the player's view distance, and drops the rest. */
    private static void go(ServerPlayer player, ServerLevel level, ChunkPos pos) {
        player.teleportTo(level, pos.getMiddleBlockX() + 0.5, 200, pos.getMiddleBlockZ() + 0.5, 0, 90);
        player.getAbilities().flying = true; // A fall could trample something.
        player.onUpdateAbilities();
    }

    private static ChunkPos at(int number) {
        return new ChunkPos(CENTER.x + TRIPS[pass - 1][number], CENTER.z);
    }

    private static int loaded(ServerLevel level, ChunkPos center) {
        return (int) ChunkPos.rangeClosed(center, RADIUS)
                .filter(pos -> level.getChunkSource().getChunkNow(pos.x, pos.z) != null).count();
    }

    /** Every chunk of the site was unloaded on this trip, and neither its blocks nor its entities are loaded now. */
    private static boolean gone(ServerLevel level) {
        return loaded(level, CENTER) == 0 && ChunkPos.rangeClosed(CENTER, RADIUS)
                .allMatch(pos -> UNLOADED.contains(pos) && !level.areEntitiesLoaded(pos.toLong()));
    }

    @SubscribeEvent
    public static void unloaded(ChunkEvent.Unload event) {
        if (stage == Stage.TRAVELLING && event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD) {
            UNLOADED.add(event.getChunk().getPos());
        }
    }

    /** Called in each server tick. True once the player has stayed at every stop. */
    private static boolean travelled(ServerPlayer player, ServerLevel level) {
        int now = level.getServer().getTickCount();
        if (stop >= 0 && !arrived) {
            if (loaded(level, at(stop)) < CHUNKS || Math.abs(TRIPS[pass - 1][stop]) == FAR && !gone(level)) return false;
            arrived = true;
            since = now;
        }
        if (now - since < STAY_TICKS) return false;
        if (stop >= 0) {
            LogUtils.getLogger().info("AF_ZCT_TRIP stop pass={} east={} chunks={} site={} unloaded={}", pass, TRIPS[pass - 1][stop],
                    loaded(level, at(stop)), loaded(level, CENTER), ChunkPos.rangeClosed(CENTER, RADIUS).filter(UNLOADED::contains).count());
        }
        if (++stop == TRIPS[pass - 1].length) return true;
        arrived = false;
        go(player, level, at(stop));
        return false;
    }

"""
TAKE = "    /** Takes everything out of the first container with a gun, and out of the first with ammunition but no gun. */\n"
REPLACED = (
    ("SEED = 7211L;", f"SEED = {SEED}L;"),
    ("CENTER = new ChunkPos(114, 432);", f"CENTER = new ChunkPos({CENTER[0]}, {CENTER[1]});"),
    ("SITE = new ChunkPos(114, 430);", "SITE = CENTER;"),
    ("LIMIT = 480_000_000_000L;", "LIMIT = 1_200_000_000_000L;"),
    ("import java.util.Comparator;\n", ""),
    ("import net.minecraft.server.level.TicketType;\n", ""),
    ("import net.minecraft.world.level.GameType;\n",
     "import net.minecraft.world.level.GameType;\nimport net.minecraft.world.level.Level;\n"),
    ("import net.neoforged.neoforge.event.tick.ServerTickEvent;\n",
     "import net.neoforged.neoforge.event.level.ChunkEvent;\nimport net.neoforged.neoforge.event.tick.ServerTickEvent;\n"),
    ("    private static final TicketType<ChunkPos> TICKET =\n"
     '            TicketType.create("afterfall_guns", Comparator.comparingLong(ChunkPos::toLong));\n',
     "    private static final int CHUNKS = (2 * RADIUS + 1) * (2 * RADIUS + 1);\n"
     f"    private static final int FAR = {FAR};\n"
     "    /** Chunks east of the site, by process. */\n"
     f"    private static final int[][] TRIPS = {{{STOPS}}};\n"
     "    private static final int STAY_TICKS = 200;\n"
     "    private static final Set<ChunkPos> UNLOADED = new HashSet<>();\n"
     "    private static int stop = -1;\n"
     "    private static boolean arrived;\n"),
    ("SETTLING, OPENING, CLOSING,", "SETTLING, OPENING, TRAVELLING, CLOSING,"),
    ("            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, null);",
     "            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null); // Lightning would start fires.\n"
     "            rules.getRule(GameRules.RULE_RANDOMTICKING).set(0, null);"),
    ("level.getChunkSource().addRegionTicket(TICKET, CENTER, RADIUS, CENTER);", "go(player, level, CENTER);"),
    ("                level.getChunkSource().removeRegionTicket(TICKET, CENTER, RADIUS, CENTER);\n", ""),
    ("                    stage = Stage.CLOSING;\n", "                    stage = Stage.TRAVELLING;\n"),
    ("            case CLOSING -> {\n",
     "            case TRAVELLING -> {\n"
     "                if (!travelled(player, level)) return;\n"
     "                since = server.getTickCount();\n"
     "                stage = Stage.CLOSING;\n"
     "            }\n"
     "            case CLOSING -> {\n"),
    ('table.endsWith("/military") ? military : center ? site : null', "center ? site : null"),
    ("if (pass == 1 && MILITARY.contains(pos)) take(player, pos);", "if (pass == 1) take(player, pos);"),
    (TAKE, METHODS + "    /** Takes everything out of the first two containers with items, as in LootCheck. */\n"),
    ('        boolean gun = filled.stream().anyMatch(slot -> is(slot.getItem(), "tacz:modern_kinetic_gun"));\n'
     '        boolean ammo = !gun && filled.stream().anyMatch(slot -> is(slot.getItem(), "tacz:ammo"));\n'
     "        if (!(gun && !tookGun || ammo && !tookAmmo) || stacks + filled.size() > MAX_STACKS) return;\n",
     "        if (filled.isEmpty() || tookGun && tookAmmo || stacks + filled.size() > MAX_STACKS) return;\n"),
    ("        tookGun |= gun;\n        tookAmmo |= ammo;\n",
     "        tookAmmo = tookGun; // The second one. The names come from the frozen fixture.\n        tookGun = true;\n"),
    ('took {} stacks at {}, gun={}", filled.size(), pos.toShortString(), gun);',
     'took {} stacks at {}", filled.size(), pos.toShortString());'),
)
OPEN = (
    "a person walking through the city, visible seams, and how it looks and runs",
    "monsters, survival play, random ticks and weather. All are switched off here",
    "guns. The site has shop and office loot only",
    "vehicle mods, crashes and sudden exits, and the private Alpha",
)


def derive(source):
    source = gun_restart_check.derive(source)
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The gun restart fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def area(east):
    """The chunks that must be loaded around a stop."""
    x, z = CENTER
    return {(x + east + dx, z + dz) for dx in range(-RADIUS, RADIUS + 1) for dz in range(-RADIUS, RADIUS + 1)}


def check_trip(log, number):
    """Every stop in order, each fully loaded, the site really unloaded at the far ones and back at the end."""
    rows = [tuple(map(int, row)) for row in MARK.findall(log)]
    print(f"Process {number}, stops as (process, east, chunks there, site chunks loaded, site chunks unloaded so far)", rows)
    wrong = [row[:2] for row in rows] != [(number, east) for east in TRIPS[number]]
    for _, east, chunks, site, unloaded in rows:
        wrong |= chunks != CHUNKS or abs(east) == FAR and (site, unloaded) != (0, CHUNKS) or east == 0 and site != CHUNKS
    return [f"Process {number}: no proof of the stops {TRIPS[number]}, found {rows}"] if wrong else []


def check_land(number, old, new):
    """New land must be complete, and must have been missing before. Return also how many ZCT containers it holds."""
    failures, review, held = [], [], 0
    before = {east for part in range(1, number) for east in TRIPS[part]}
    for east in TRIPS[number]:
        if east == 0:
            continue
        wanted = area(east)
        if missing := sorted(wanted - new.keys()):
            failures.append(f"Process {number}: {len(missing)} chunks {east} east are not complete in the save, first {missing[0]}")
        fresh = wanted - old.keys()
        tables = Counter(save_check.loot(entity)[0] for key in wanted & new.keys()
                         for entity in save_check.containers(new[key]).values() if save_check.loot(entity))
        print(f"Process {number}, land {east} chunks east: {len(fresh)} of {len(wanted)} chunks are new, unopened containers", dict(tables))
        held += sum(count for table, count in tables.items() if table.startswith("zct"))
        if east not in before and not fresh:
            review.append(f"Process {number}: the land {east} chunks east was already complete, so nothing new was explored")
    return failures, review, held


def check_blocks(number, old, new):
    """The site and all explored land by block. Things tick here, so a change needs an explanation. Rooms are judged elsewhere."""
    review, site = [], area(0)
    explored = set().union(*map(area, {east for trip in TRIPS.values() for east in trip}))
    for label, keys in (("the site", site), ("the explored land around it", explored - site)):
        keys = keys & old.keys() & new.keys()
        changes, first = same_save_check.compare_blocks(old, new, keys)
        print(f"Copy {number} to {number + 1}, {label}: finished chunks {len(keys)}  changed blocks {sum(changes.values())}")
        if changes:
            sculk = sum(count for pair, count in changes.items() if "sculk" in "".join(pair))
            review.append(f"Copy {number} to {number + 1}: {sum(changes.values())} blocks changed in {label}, {sculk} of them sculk, "
                          f"first at {first}: {changes.most_common(5)}")
    others = (old.keys() & new.keys()) - explored
    changes, _ = same_save_check.compare_blocks(old, new, others)
    print(f"Not judged, changed blocks in {len(others)} other finished chunks, such as the world spawn:", changes.most_common(5))
    return review


def check_entities(number, before, after, rows):
    """Return failures, what is open, and vanished entities. The last ones are proven one by one if nothing is open."""
    label = f"Copy {number} to {number + 1}"
    left, (right, repeated) = same_save_check.read_entities(before)[0], same_save_check.read_entities(after)
    failures, review = [f"{label}: entity saved twice: {row}" for row in repeated], []
    for uuid, (place, a) in sorted(left.items()):
        holds, kind = "LootTable" in a or "Items" in a, str(a["id"])
        if uuid not in right:
            if holds:
                failures.append(f"{label}: entity with loot lost: {kind} in chunk {place}")
        elif kind != entity_life.ITEM and same_save_check.stored(a) != same_save_check.stored(right[uuid][1]):
            # The size of a stack on the ground may grow by merging. The proof below follows that.
            (failures if holds else review).append(f"{label}: entity changed what it holds: {kind} in chunk {place}")
    print(f"--- Vanished entities, {label.lower()}, {len(left)} before, {len(rows)} records")
    kinds, unexplained = entity_life.explain(entity_life.Step(before, after, rows), set())
    review += [f"{label}: {problem}" for problem in unexplained]
    return failures, review, [f"{label}: entities gone, {dict(kinds)}"] if kinds else []


def judge(root, codes):
    failures, review, known, logs, lives = [], [], [], [], {}

    def add(result, label=""):
        for target, problems in zip((failures, review), result):
            target.extend(label + problem for problem in problems)

    for number, code in enumerate(codes, 1):
        path = root / f"logs/part{number}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
        add(check_log(logs[-1], code, "zct", [number], f"DONE pass={number}"), f"Process {number}: ")
        failures.extend(check_trip(logs[-1], number))
        lives[number], problems = entity_life.read_life(logs[-1], number)
        review += problems
    add(gun_city_check.check_tables("\n".join(logs)))
    if any((root / "crash-reports").glob("*")):
        failures.append("There is a crash report")
    copies = [root / "copies" / str(number) for number in range(1, PASSES + 1)]
    if not all((copy / "level.dat").is_file() for copy in copies):
        return failures + ["Not all three saves exist, so none were compared"], review, known
    try:
        for copy in copies:
            failures += same_save_guns.check_profile(copy)
        add(check_random_ticks(root))
        gun_city_check.show_changes(root)
        add(loot_persist_check.check(root, LOOT, BOXES))
        failures += [f"Copy 1: entity saved twice: {row}" for row in same_save_check.read_entities(copies[0])[1]]
        held = 0
        for number, (before, after) in enumerate(zip(copies, copies[1:]), 1):
            old, new = map(save_check.full_chunks, (before, after))
            *result, found = check_land(number + 1, old, new)
            add(result)
            held += found
            review += check_blocks(number, old, new)
            *result, gone = check_entities(number, before, after, lives[number + 1])
            add(result)
            known += gone
        if not held:
            review.append("The land around the site holds no ZCT container, so no neighbouring building with loot was explored")
    except (KeyError, OSError, TypeError, ValueError) as problem:
        failures.append(f"The data could not be compared: {problem!r}")
    return failures, review, known


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exits", type=int, nargs=3, required=True, metavar=("FIRST", "SECOND", "THIRD"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / gun_restart_check.FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}")
        return 0
    failures, review, known = judge(args.root, args.exits)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review), ("GONE, see the proof of each one above", known)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 3 if known else 0
    print("EXPLORATION:", {
        0: "PASSED at Calvale, one save, one player, new land on two sides, real unloading and two restarts", 1: "FAILED",
        2: "INCOMPLETE", 3: "INCOMPLETE, only because entities vanished. Each one is explained. NOT A PASS"}[code])
    print("RELEASE: BLOCKED. Not covered by this check:")
    for row in OPEN:
        print("  -", row)
    return code


if __name__ == "__main__":
    raise SystemExit(main())
