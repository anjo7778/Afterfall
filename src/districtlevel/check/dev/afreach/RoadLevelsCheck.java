package dev.afreach;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Checks RoadLevels on painted land, next to the unchanged strict RoadRows. The materials are invented. Plain Java, no Minecraft. */
final class RoadLevelsCheck {
    private static final int X = -500;
    private static final int Z = 1064;
    private static final Set<String> HERE = Set.of("zct:town@1");
    private static int checks;

    private RoadLevelsCheck() {}

    private static final class Painted implements RoadShape.Land, ResidentStreet.Land {
        final Map<String, RoadShape.Column> columns = new HashMap<>();
        Set<String> owner = HERE;
        boolean loaded = true;
        int reads;

        /** Positions count from the owner. Both ends are included. Grass is land, everything else is paved. */
        Painted box(int fromX, int toX, int fromZ, int toZ, int feet, String block) {
            for (int x = fromX; x <= toX; x++) {
                for (int z = fromZ; z <= toZ; z++) columns.put((X + x) + "," + (Z + z), new RoadShape.Column(feet, block, block.equals("grass"), false));
            }
            return this;
        }

        @Override
        public RoadShape.Column column(int x, int z) {
            reads++;
            return loaded ? columns.getOrDefault(x + "," + z, new RoadShape.Column(70, "grass", true, false)) : null;
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            throw new AssertionError("not the strict search");
        }

        @Override
        public boolean open(int x, int y, int z) {
            throw new AssertionError("not admission");
        }

        @Override
        public Set<String> city(int chunkX, int chunkZ) {
            return chunkX == X >> 4 && chunkZ == Z >> 4 ? owner : HERE;
        }
    }

    /** One road at the owner's height, one on a terrace six higher, and one in a hollow six lower. */
    private static Painted town() {
        return new Painted().box(31, 39, -20, 20, 70, "tar")
                .box(-77, 77, 28, 60, 76, "grass").box(-77, 77, 31, 39, 76, "tar")
                .box(-77, 77, -60, -28, 64, "grass").box(-77, 77, -39, -31, 64, "tar");
    }

    public static void main(String[] args) {
        var land = town();
        var levels = read(land);
        same("every column is read once", land.reads, 155 * 155);
        same("bands", levels.bands(), 3);
        var strict = RoadRows.read(land, land, X, 70, Z).orElseThrow();

        is("owner's height", levels.at(X + 35, 70, Z), "ROAD", 0, 0);
        same("the strict row", levels.at(X + 35, 70, Z).row(), strict.at(X + 35, 70, Z));
        is("terrace", levels.at(X, 76, Z + 35), "ROAD", 6, 0);
        is("hollow", levels.at(X, 64, Z - 35), "ROAD", -6, 0);
        for (var row : new RoadRows.Row[] {levels.at(X, 76, Z + 35).row().orElseThrow(), levels.at(X, 64, Z - 35).row().orElseThrow()}) {
            same("nine wide", row.cells().size(), 11);
        }
        same("the strict index stays strict, terrace", strict.at(X, 76, Z + 35).isPresent(), false);
        same("the strict index stays strict, hollow", strict.at(X, 64, Z - 35).isPresent(), false);

        is("grass", levels.at(X, 70, Z), "LAND", 0, 0);
        is("in a cave", levels.at(X, 50, Z + 35), "BELOW_TOP", -20, 26);
        is("in the air", levels.at(X, 78, Z + 35), "ABOVE_TOP", 8, -2);
        is("far away", levels.at(X + 78, 70, Z), "OUTSIDE", 0, 0);
        land.box(0, 0, 33, 33, 76, "soot");
        is("changed row", levels.at(X, 76, Z + 35), "NO_ROW", 6, 0);
        is("row beside it", levels.at(X + 1, 76, Z + 35), "ROAD", 6, 0);
        land.loaded = false;
        is("unloaded", levels.at(X + 1, 76, Z + 35), "NO_ROW", 6, 0);
        same("missing land", RoadLevels.read(land, land, X, 70, Z).isPresent(), false);

        // A road that climbs through the owner's height is one piece. The strict index knows its far ends already.
        land = new Painted();
        for (int x = -77; x <= 77; x++) land.box(x, x, 28, 60, 60 + (x + 77) / 8, "grass").box(x, x, 31, 39, 60 + (x + 77) / 8, "tar");
        same("slope, strict", RoadRows.read(land, land, X, 70, Z).orElseThrow().at(X + 60, 77, Z + 35).isPresent(), true);
        is("slope", read(land).at(X + 60, 77, Z + 35), "ROAD", 7, 0);

        is("parking lot", read(new Painted().box(-20, 19, 28, 60, 70, "tar")).at(X, 70, Z + 35), "WIDE", 0, 0);
        is("sidewalk", read(new Painted().box(-77, 77, 30, 31, 70, "walk")).at(X, 70, Z + 30), "NARROW", 0, 0);
        is("courtyard", read(new Painted().box(-21, 20, 29, 39, 76, "brick").box(-20, 19, 30, 38, 70, "tar")).at(X, 70, Z + 34), "NO_ROW", 0, 0);
        is("solid roof", read(new Painted().box(-20, 19, 30, 38, 76, "tar")).at(X, 76, Z + 34), "UNSURE", 6, 0);
        land = town();
        land.owner = Set.of("zct:town@2");
        is("another town", read(land).at(X, 76, Z + 35), "NO_ROW", 6, 0);
        System.out.println("ROAD LEVELS CHECK: PASSED, " + checks + " checks");
    }

    private static RoadLevels read(Painted land) {
        return RoadLevels.read(land, land, X, 70, Z).orElseThrow();
    }

    private static void is(String name, RoadLevels.Answer found, String why, int rise, int gap) {
        same(name, found.why() + " " + found.rise() + " " + found.gap(), why + " " + rise + " " + gap);
        same(name + ", row", found.row().isPresent(), why.equals("ROAD"));
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
