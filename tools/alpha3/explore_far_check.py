"""The exploration check of explore_check.py with a far stop that is really far enough. All rules stay the same.

Run 52469947822 waited for something impossible. The game drops a chunk only above ChunkLevel.MAX_LEVEL, which is 44. The player's
tickets give level 31 up to the view distance of 4, and one level more for each chunk beyond. So everything up to 17 chunks away
stays in memory, though only chunks up to 6 away can be read. From 18 chunks east, 36 of the 81 site chunks were still that near.
Here the far stops are 27 chunks away, and the nearest site chunk 23. The fixture also checks the distance against the game's own
numbers at the start, and logs the state of the trip every ten seconds. It forces nothing and has no longer time limit.

prepare                  Write the fixture.
judge ROOT --exits A B C As in explore_check.py, with the same exits. Read-only. Requires nbtlib 2.0.4.
"""
import re
from unittest import mock

import explore_check

FAR = 27
TRIPS = {1: (), 2: (9, FAR, 0), 3: (-9, -FAR, 9, 0)}
VIEW, KEPT = 4, 17  # The view distance in options.txt, and the greatest distance at which the game keeps a chunk for it.
PROGRESS = re.compile(r"AF_ZCT_PROGRESS .+")
WATCH = """    private static long shown;
    private static int ticks;
    private static int spare;

    /** The far stop must be further away than the game keeps chunks for a player. Level 31 reaches as far as the view distance. */
    private static void requireFar(ServerLevel level) {
        int kept = level.getServer().getPlayerList().getViewDistance() + net.minecraft.server.level.ChunkLevel.MAX_LEVEL - 31;
        LogUtils.getLogger().info("AF_ZCT_TRIP kept={} nearest={}", kept, FAR - RADIUS);
        require(FAR - RADIUS > kept, "far stop is too near, the game keeps chunks up to " + kept + " away");
    }

    /**
     * Only reads. held counts site chunks that the game keeps for their distance. A chunk that is neither held nor unloaded waits
     * for a tick with time to spare, because the game unloads only in those.
     */
    @SubscribeEvent
    public static void progress(ServerTickEvent.Post event) {
        if (stage != Stage.TRAVELLING || event.getServer().isDedicatedServer()) return;
        ticks++;
        if (event.hasTime()) spare++;
        if (System.nanoTime() - shown < 10_000_000_000L) return;
        shown = System.nanoTime();
        var level = event.getServer().overworld();
        LogUtils.getLogger().info("AF_ZCT_PROGRESS pass={} east={} land={} site={} held={} unloaded={} entities={} spare={}/{} mean_ms={}",
                pass, stop < 0 ? 0 : TRIPS[pass - 1][stop], loaded(level, stop < 0 ? CENTER : at(stop)), loaded(level, CENTER),
                ChunkPos.rangeClosed(CENTER, RADIUS).filter(pos -> !level.getChunkSource().getChunkDebugData(pos).equals("null")).count(),
                ChunkPos.rangeClosed(CENTER, RADIUS).filter(UNLOADED::contains).count(),
                ChunkPos.rangeClosed(CENTER, RADIUS).filter(pos -> level.areEntitiesLoaded(pos.toLong())).count(),
                spare, ticks, event.getServer().getAverageTickTimeNanos() / 1_000_000);
        ticks = spare = 0;
    }

"""
UNLOAD = "    @SubscribeEvent\n    public static void unloaded("
REPLACED = (
    ("FAR = 18;", f"FAR = {FAR};"),
    ("{9, 18, 0}, {-9, -18, 9, 0}", f"{{9, {FAR}, 0}}, {{-9, -{FAR}, 9, 0}}"),
    ("go(player, level, CENTER);", "requireFar(level);\n                go(player, level, CENTER);"),
    (UNLOAD, WATCH + UNLOAD),
)
derive_first, check_first = explore_check.derive, explore_check.check_trip


def derive(source):
    source = derive_first(source)
    for old, new in REPLACED:
        if source.count(old) != 1:
            raise ValueError(f"The exploration fixture no longer has exactly once: {old}")
        source = source.replace(old, new)
    return source


def check_trip(log, number):
    """The rule of explore_check.py. Before it, the last known state, which explains a trip that did not finish."""
    lines = PROGRESS.findall(log)
    print(f"Process {number}, {len(lines)} progress lines, last:", lines[-1] if lines else "none")
    return check_first(log, number)


def main(argv=None):
    with mock.patch.multiple(explore_check, FAR=FAR, TRIPS=TRIPS, derive=derive, check_trip=check_trip):
        return explore_check.main(argv)


if __name__ == "__main__":
    raise SystemExit(main())
