"""Zombies on two streets of Calvale in one night, and why there are few or many. NeoForge 21.1.262, gun mods, two processes.

Process 1 is the first one of the exploration check: it makes the world and opens loot. Process 2 is a copy of the frozen CityNight.java
with the few changes in REPLACED: it reopens that save at nightfall and puts the player on two streets under open sky. Without two
separate streets it still saves and closes normally, and the verdict is incomplete. In run 52510923830 it crashed there.
In run 52505899685 the stops were a shop, an upper floor and land. Zombies "nearby" were not told apart from those in cellars and caves.

prepare                 Write the changed copy of CityNight.java.
judge ROOT --exits A B  The save before and after the night by the unchanged rules of city_night_check.py, then the streets.
                        Read-only. Requires nbtlib 2.0.4.

Zombies have no target, so their numbers cannot pass or fail. Exit 0 complete and nothing changed without a proven cause, 1 failure,
2 incomplete. No exit is a release.
"""
import argparse
import math
from pathlib import Path
import re
from unittest import mock

import city_night_check
import city_population_check as population
from reopen_check import check_log

REPO = Path(__file__).resolve().parents[2]
FROZEN = "src/citynight/java/dev/afterfall/CityNight.java"
DERIVED = "build/alpha3-city-street/java/dev/afterfall/CityNight.java"
PART = 2
STOPS = "street1", "street2"
APART = 64
METHODS = """    /** What a column of the site is. All but STREET name the first check that it failed. */
    private enum Ground { STREET, SOIL, UNEVEN, HOLLOW, SHORT }

    /**
     * Two streets at least APART blocks from each other, as near to the shop as possible. If there is no such pair, only the street
     * nearest to the shop is visited, or none. The log then says why, and city_street_check.py calls the run incomplete.
     */
    private static void streets(ServerLevel level) {
        var shop = new BlockPos((SHOP_LOW.getX() + SHOP_HIGH.getX()) / 2, SHOP_LOW.getY(), (SHOP_LOW.getZ() + SHOP_HIGH.getZ()) / 2);
        var places = new ArrayList<BlockPos>();
        var kinds = new TreeMap<String, Integer>();
        var heights = new TreeMap<String, Integer>();
        var blocks = new TreeMap<String, Integer>();
        ChunkPos.rangeClosed(CENTER, RADIUS).forEach(chunk -> {
            for (int i = 0; i < 256; i++) {
                var pos = top(level, chunk.getBlockAt(i % 16, 0, i / 16));
                var kind = ground(level, pos);
                kinds.merge(kind.name(), 1, Integer::sum);
                blocks.merge(kind + ":" + BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos.below()).getBlock()), 1, Integer::sum);
                if (kind != Ground.STREET) continue;
                heights.merge(Integer.toString(pos.getY()), 1, Integer::sum);
                places.add(pos);
            }
        });
        places.sort(Comparator.comparingDouble(pos -> pos.distSqr(shop)));
        for (var first : places) {
            var second = places.stream().filter(pos -> flat(first, pos) >= APART).findFirst();
            if (second.isEmpty()) continue;
            STOPS.add(new Stop("street1", first));
            STOPS.add(new Stop("street2", second.get()));
            break;
        }
        if (STOPS.isEmpty() && !places.isEmpty()) STOPS.add(new Stop("street1", places.getFirst()));
        double farthest = places.stream().mapToDouble(pos -> flat(places.getFirst(), pos)).max().orElse(0);
        LogUtils.getLogger().info("AF_ZCT_NIGHT select stops={} places={} farthest={} kinds={}", STOPS.size(), places.size(), Math.round(farthest), kinds);
        LogUtils.getLogger().info("AF_ZCT_NIGHT select shop floor={} street heights={}", shop.getY(), heights);
        for (var kind : Ground.values()) {
            var most = blocks.entrySet().stream().filter(row -> row.getKey().startsWith(kind + ":"))
                    .sorted((a, b) -> b.getValue() - a.getValue()).limit(8).toList();
            LogUtils.getLogger().info("AF_ZCT_NIGHT select blocks {}", most);
        }
    }

    /** The first free place above the ground, a roof or a tree. Reads loaded chunks only. */
    private static BlockPos top(ServerLevel level, BlockPos pos) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return pos.atY(chunk == null ? level.getMinBuildHeight()
                : chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ()) + 1);
    }

    /** A street is five wide with steps of at most one, not soil, solid below unlike a roof, and long unlike a yard. */
    private static Ground ground(ServerLevel level, BlockPos pos) {
        if (!hard(level, pos)) return Ground.SOIL;
        for (var near : BlockPos.betweenClosed(pos.offset(-2, 0, -2), pos.offset(2, 0, 2))) {
            var other = top(level, near);
            if (Math.abs(other.getY() - pos.getY()) > 1 || !hard(level, other)) return Ground.UNEVEN;
        }
        for (var below : BlockPos.betweenClosed(pos.offset(-2, -DEEP, -2), pos.offset(2, -3, 2))) {
            if (level.getBlockState(below).getCollisionShape(level, below).isEmpty()) return Ground.HOLLOW;
        }
        return Math.max(length(level, pos, 1, 0), length(level, pos, 0, 1)) < LONG ? Ground.SHORT : Ground.STREET;
    }

    private static boolean hard(ServerLevel level, BlockPos pos) {
        var block = level.getBlockState(pos.below());
        return !block.isAir() && block.getFluidState().isEmpty() && !block.is(BlockTags.DIRT) && !block.is(BlockTags.SAND)
                && !block.is(BlockTags.LEAVES) && !block.is(BlockTags.LOGS);
    }

    /** How far the same surface goes on in both directions, in steps of at most one. */
    private static int length(ServerLevel level, BlockPos pos, int dx, int dz) {
        int total = 1;
        for (int way = -1; way <= 1; way += 2) {
            var at = pos;
            for (int i = 1; i < LONG; i++) {
                var next = top(level, at.offset(way * dx, 0, way * dz));
                if (Math.abs(next.getY() - at.getY()) > 1 || !hard(level, next)) break;
                total++;
                at = next;
            }
        }
        return total;
    }

    /** The distance on the map. A different height does not make another street. */
    private static double flat(BlockPos a, BlockPos b) {
        return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ());
    }

"""
REPLACED = (
    ("PART = 4;", f"PART = {PART};"),
    ("    private static final int STAY_TICKS = 1900;\n",
     f"    private static final int STAY_TICKS = 3600;\n    private static final int APART = {APART};\n"
     "    private static final int LONG = 24;\n    private static final int DEEP = 6;\n"),
    ('root.resolve("copies/3/level.dat")', 'root.resolve("copies/1/level.dat")'),
    ("this is not the save of the three processes before", "this is not the save of the first process"),
    ('choose(server.getServerDirectory().resolve("live/1-opened"));',
     "streets(level);\n"
     "                if (STOPS.isEmpty()) { // Saves and closes as usual, so that all records and the copy exist.\n"
     '                    LogUtils.getLogger().info("AF_ZCT_NIGHT end stops=0");\n'
     "                    stage = Stage.LEAVE;\n"
     "                    return;\n"
     "                }"),
    ("import java.util.List;\n", "import java.util.List;\nimport java.util.TreeMap;\n"),
    ("import net.minecraft.core.BlockPos;\n", "import net.minecraft.core.BlockPos;\nimport net.minecraft.core.registries.BuiltInRegistries;\n"),
    ("import net.minecraft.world.Difficulty;\n", "import net.minecraft.tags.BlockTags;\nimport net.minecraft.world.Difficulty;\n"),
    ("    private static boolean inShop(BlockPos pos) {\n", METHODS + "    private static boolean inShop(BlockPos pos) {\n"),
)
SELECT = re.compile(r"AF_ZCT_NIGHT (select .+)")
SEE = re.compile(r"AF_ZCT_STREET see clock=(\d+) list=(\S+)")
COUNT = re.compile(r"AF_ZCT_STREET count x=(-?\d+) y=(-?\d+) z=(-?\d+) missing=(\d+) (.+) refused=(\S+)")
LAYERS = {"street": "under open sky at street height", "indoors": "under a roof at street height", "below": "further below", "above": "further above"}
LEVEL = 4  # As in StreetWatch.java.
NOTICE = 35  # A zombie of Minecraft notices a player within this distance.


def derive(source):
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The frozen fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def read(log):
    """Return the zombies of each record and the counted places, both by stop."""
    seen, counted, stop, number = {}, {}, None, 0
    for line in log.splitlines():
        if match := city_night_check.STOP.search(line):
            stop, number = match[1], 0
            seen[stop], counted[stop] = [], []
        elif stop and "AF_ZCT_NIGHT end" in line:
            stop = None
        elif stop and (match := COUNT.search(line)):
            layers = {key: tuple(map(int, value.split(","))) for key, value in (part.split("=") for part in match[5].split())}
            counted[stop].append((int(match[4]), layers, match[6]))
        elif stop and (match := SEE.search(line)):
            number += 1
            if number > population.SKIP:
                rows = [text.split(":") for text in match[2].split(";")] if match[2] != "-" else []
                seen[stop].append([(row[0], *map(int, row[1:4]), row[4] == "true", row[5] == "true") for row in rows])
    return seen, counted


def report(stop, records):
    """Print what a player on this street could meet."""
    street = [[row for row in rows if row[4] and abs(row[2]) <= LEVEL] for rows in records]
    roof = [[row for row in rows if not row[4] and abs(row[2]) <= LEVEL] for rows in records]
    every = [row for rows in street for row in rows]
    near = [row for row in every if row[1] ** 2 + row[2] ** 2 + row[3] ** 2 <= NOTICE ** 2]
    print(f"--- Streets, {stop}: {len(records)} records, zombies within 48 blocks")
    print(f"  on the street: mean {len(every) / len(records):.1f}, highest {max(map(len, street))}, {len({row[0] for row in every})} different ones, "
          f"at least one in {sum(map(bool, street))} records, over time {list(map(len, street))}")
    print(f"  of these within {NOTICE} blocks: {len({row[0] for row in near})} different ones, in clear view {len({row[0] for row in near if row[5]})}")
    print(f"  under a roof at street height: mean {sum(map(len, roof)) / len(records):.1f}, {len({row[0] for rows in roof for row in rows})} different ones")
    print(f"  further up or down, 5 to 16 blocks: mean {sum(abs(row[2]) > LEVEL for rows in records for row in rows) / len(records):.1f}")


def check_streets(log):
    """Judge only whether the record is complete."""
    review, (seen, counted), places = [], read(log), city_night_check.read(log)[1]
    for text in SELECT.findall(log):
        print("SELECTION", text.strip())
    if tuple(seen) != STOPS:
        review.append(f"Expected the streets {STOPS}, found {tuple(seen)}. The selection above says why")
    elif (apart := math.dist(*(places[stop][:3:2] for stop in STOPS))) < APART:
        review.append(f"The two streets are only {apart:.0f} blocks apart, needs {APART}")
    for stop, records in seen.items():
        if records:
            report(stop, records)
        if len(records) < population.LEAST:
            review.append(f"{stop}: {len(records)} usable street records, needs {population.LEAST}")
        if len(counted[stop]) != 1 or counted[stop][0][0] or counted[stop][0][1].keys() != LAYERS.keys():
            review.append(f"{stop}: no complete count of spawn places, {counted[stop]}")
            continue
        _, layers, refused = counted[stop][0]
        every = sum(row[4] for row in layers.values())
        for key, (floors, close, blocked, lit, free) in layers.items():
            print(f"  floors {LAYERS[key]}: {floors}, too close {close}, refused by block or space {blocked}, lit {lit}, "
                  f"open for zombies {free}, {free / max(every, 1):.1%} of all open ones")
        print(f"  blocks of the street that refuse: {refused}")
    return review


def judge(root, codes):
    logs = []
    for number in (1, PART):
        path = root / f"logs/part{number}.log"
        logs.append(path.read_text(encoding="utf8", errors="replace") if path.is_file() else "")
    failures, review = map(list, check_log(logs[0], codes[0], "zct", [1], "DONE pass=1"))
    with mock.patch.multiple(city_night_check, PART=PART, STOPS=STOPS):
        found = city_night_check.judge(root, codes[1])
    return failures + found[0], review + found[1] + check_streets(logs[1])


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("prepare")
    command = commands.add_parser("judge")
    command.add_argument("root", type=Path, help="Stopped game directory with logs, live and copies")
    command.add_argument("--exits", type=int, nargs=2, required=True, metavar=("FIRST", "SECOND"))
    args = parser.parse_args(argv)
    if args.command == "prepare":
        text = derive((REPO / FROZEN).read_text(encoding="utf8"))
        (REPO / DERIVED).parent.mkdir(parents=True)  # An existing folder means that this is not a new checkout.
        (REPO / DERIVED).write_text(text, encoding="utf8")
        print(f"Wrote {DERIVED}")
        return 0
    failures, review = judge(args.root, args.exits)
    for word, problems in (("FAIL", failures), ("INCOMPLETE", review)):
        for problem in problems:
            print(word, problem)
    code = 1 if failures else 2 if review else 0
    print("CITY STREETS:", ("complete, and the city stayed the same", "FAILED", "INCOMPLETE")[code])
    print("RELEASE: BLOCKED. The zombie numbers have no target. The player is in creative mode, so nothing attacks")
    return code


if __name__ == "__main__":
    raise SystemExit(main())
