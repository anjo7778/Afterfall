package dev.afreach;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Counts all reads of the strict index and the diagnosis together. RoadReady, RoadBirths, RoadRows and RoadHeights are the real classes with
 * both patches. Only Minecraft and RoadLand are stand-ins.
 */
final class SharedSnapshotCheck {
    private static final int X = -500;
    private static final int Z = 1064;
    private static final BlockPos OWNER = new BlockPos(X, 70, Z);
    private static final int SNAPSHOT = 155 * 155;
    /** Nine columns and one outside of each side. */
    private static final int ROW = 11;
    private static int checks;

    private SharedSnapshotCheck() {}

    public static void main(String[] args) {
        // One road at the owner's height, one on a terrace six higher, and one in a hollow six lower.
        box(31, 39, -20, 20, 70, "tar");
        box(-77, 77, 28, 60, 76, "grass");
        box(-77, 77, 31, 39, 76, "tar");
        box(-77, 77, -60, -28, 64, "grass");
        box(-77, 77, -39, -31, 64, "tar");
        var level = new ServerLevel();
        var roads = new RoadReady();

        level.resident = false;
        same("nothing before the land is there", roads.poll(level, OWNER).isPresent(), false);
        reads("no column before the land is there", 0);
        level.resident = true;
        level.lookups = 0;
        level.time = 1;
        var index = roads.poll(level, OWNER).orElseThrow();
        reads("one snapshot", SNAPSHOT);
        same("not started", index.heightCounts(), "diagnostic_heights not_started");
        index.countHeight(OWNER, at(35, 70, 0));
        reads("no count before the start", SNAPSHOT);

        var road = index.row(OWNER, at(35, 70, 0));
        same("strict row", road.orElseThrow().cells().size(), ROW);
        reads("strict row", SNAPSHOT + ROW);
        same("strict, terrace", index.row(OWNER, at(0, 76, 35)).isPresent(), false);
        reads("strict, terrace", SNAPSHOT + ROW);

        level.server.sameThread = false;
        same("not from another thread", index.startHeights(), false);
        level.server.sameThread = true;
        same("start", index.startHeights(), true);
        same("only once", index.startHeights(), false);
        reads("other heights read no column", SNAPSHOT + ROW);

        // The strict answers are the same as before.
        same("strict row again", index.row(OWNER, at(35, 70, 0)), road);
        same("strict, terrace again", index.row(OWNER, at(0, 76, 35)).isPresent(), false);
        reads("strict again", SNAPSHOT + 2 * ROW);

        int before = SNAPSHOT + 2 * ROW;
        index.countHeight(OWNER, at(35, 70, 0));
        reads("count, strict row", before + ROW);
        index.countHeight(OWNER, at(0, 76, 35));
        reads("count, terrace", before + 2 * ROW);
        index.countHeight(OWNER, at(0, 64, -35));
        reads("count, hollow", before + 3 * ROW);
        index.countHeight(OWNER, at(0, 70, 0)); // Grass.
        index.countHeight(OWNER, at(0, 50, 35)); // Under the terrace.
        index.countHeight(OWNER, at(0, 78, 35)); // Above it.
        index.countHeight(OWNER, at(78, 70, 0)); // Outside of the snapshot.
        index.countHeight(at(1, 70, 0), at(0, 76, 35)); // Another owner.
        reads("no row, no read", before + 3 * ROW);

        // A change in the row is noticed at the fourth of its columns.
        box(0, 0, 33, 33, 76, "soot");
        index.countHeight(OWNER, at(0, 76, 35));
        reads("changed row", before + 3 * ROW + 4);
        same("counts", index.heightCounts(), "diagnostic_heights births=9 index_row=1 other_height_row=2 no_row=1 wide=0 narrow=0 unsure=0 small=0 roof=0"
                + " land=1 below_top=1 above_top=1 outside=1 not_asked=1");

        // One sweep of 11 x 11 chunks, and one lookup for each chunk whose structures were read, never twice.
        int asked = level.references.values().stream().mapToInt(Integer::intValue).sum();
        same("each chunk once", asked, level.references.size());
        same("one sweep", level.lookups - asked, 121);
        same("nothing taken later", roads.poll(level, OWNER).isPresent(), false);
        reads("nothing taken later", before + 3 * ROW + 4);
        System.out.println("SHARED SNAPSHOT CHECK: PASSED, " + checks + " checks");
    }

    private static BlockPos at(int x, int y, int z) {
        return new BlockPos(X + x, y, Z + z);
    }

    private static void box(int fromX, int toX, int fromZ, int toZ, int feet, String block) {
        for (int x = fromX; x <= toX; x++) {
            for (int z = fromZ; z <= toZ; z++) {
                RoadLand.COLUMNS.put((X + x) + "," + (Z + z), new RoadShape.Column(feet, block, block.equals("grass"), false));
            }
        }
    }

    private static void reads(String name, int wanted) {
        same(name + ", columns read", RoadLand.reads, wanted);
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
