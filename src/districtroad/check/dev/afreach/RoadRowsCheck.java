package dev.afreach;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Checks RoadRows on painted land, through the derived RoadShape and RoadEdges. The materials are invented. Plain Java, no Minecraft. */
final class RoadRowsCheck {
    private static final int X = -500;
    private static final int Z = 1064;
    private static final Set<String> HERE = Set.of("zct:town@1");
    private static int checks;

    private RoadRowsCheck() {}

    private static final class Painted implements RoadShape.Land, ResidentStreet.Land {
        final Map<String, RoadShape.Column> columns = new HashMap<>();
        Set<String> owner = HERE;
        boolean loaded = true;
        int reads;

        /** Positions count from the owner. Both ends are included. */
        Painted box(int fromX, int toX, int fromZ, int toZ, int feet, String block) {
            for (int x = fromX; x <= toX; x++) {
                for (int z = fromZ; z <= toZ; z++) columns.put((X + x) + "," + (Z + z), new RoadShape.Column(feet, block, false, false));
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

    private static Painted road() {
        return new Painted().box(-77, 77, 30, 38, 70, "curb").box(-77, 77, 31, 37, 70, "tar");
    }

    /** The band around the diagonal x - z = 40, up to this far to both sides. */
    private static Painted slant(int half) {
        var land = new Painted();
        for (int x = -77; x <= 77; x++) for (int z = -77; z <= 77; z++) if (Math.abs(x - z - 40) <= half) land.box(x, x, z, z, 70, "tar");
        return land;
    }

    public static void main(String[] args) {
        // Land on one side and a wall on the other stay two different breaks.
        var land = road().box(-77, 77, 39, 39, 76, "brick");
        var rows = read(land);
        land.reads = 0;
        row("road to the east", rows.at(X, 70, Z + 34), 0, 30, 1, "grass@70 curb@70 tar@70 tar@70 tar@70 tar@70 tar@70 tar@70 tar@70 curb@70 brick@76");
        same("only one row is read", land.reads, 11);
        same("the same row from its curb", rows.at(X, 70, Z + 30), rows.at(X, 70, Z + 34));
        none("too high", rows.at(X, 71, Z + 34));
        none("too low", rows.at(X, 69, Z + 34));
        none("beside the road", rows.at(X, 70, Z + 29));
        none("on the wall", rows.at(X, 76, Z + 39));
        none("outside of what was read", rows.at(X + 78, 70, Z + 34));

        // A change in the row makes it stale, also just outside. A change elsewhere does not.
        land.box(5, 5, 34, 34, 70, "soot");
        same("changed beside", rows.at(X, 70, Z + 34).isPresent(), true);
        none("changed inside", rows.at(X + 5, 70, Z + 34));
        land.box(7, 7, 29, 29, 70, "soot");
        none("changed outside", rows.at(X + 7, 70, Z + 34));
        land.loaded = false;
        none("unloaded", rows.at(X, 70, Z + 34));
        same("missing land", RoadRows.read(land, land, X, 70, Z).isPresent(), false);

        row("road to the south", read(new Painted().box(30, 34, -77, 77, 70, "tar")).at(X + 32, 70, Z), 30, 0, 0, "grass@70 tar@70 tar@70 tar@70 tar@70 tar@70 grass@70");
        same("16 wide", read(new Painted().box(-77, 77, 28, 43, 70, "tar")).at(X, 70, Z + 34).orElseThrow().cells().size(), 18);
        none("17 wide", read(new Painted().box(-77, 77, 28, 44, 70, "tar")).at(X, 70, Z + 34));
        none("4 wide", read(new Painted().box(-77, 77, 30, 33, 70, "tar")).at(X, 70, Z + 31));

        rows = read(slant(6));
        row("diagonal road", rows.at(X + 20, 70, Z - 20), 17, -17, 3, "grass@70 tar@70 tar@70 tar@70 tar@70 tar@70 tar@70 tar@70 grass@70");
        none("side beyond what was read", rows.at(X + 76, 70, Z + 36));
        same("diagonal, 11 steps", read(slant(10)).at(X + 20, 70, Z - 20).orElseThrow().cells().size(), 13);
        none("diagonal, 13 steps", read(slant(12)).at(X + 20, 70, Z - 20));
        land = new Painted();
        for (int x = -77; x <= 77; x++) for (int z = -77; z <= 77; z++) if (Math.abs(x + z - 40) <= 6) land.box(x, x, z, z, 70, "tar");
        row("other diagonal", read(land).at(X + 20, 70, Z + 20), 17, 17, 2, "grass@70 tar@70 tar@70 tar@70 tar@70 tar@70 tar@70 tar@70 grass@70");

        none("courtyard", read(new Painted().box(-21, 20, 29, 39, 76, "brick").box(-20, 19, 30, 38, 70, "tar")).at(X, 70, Z + 34));
        none("low roof", read(new Painted().box(-20, 19, 30, 38, 72, "tar")).at(X, 72, Z + 34));
        none("parking lot", read(new Painted().box(-20, 19, 28, 60, 70, "tar")).at(X, 70, Z + 34));
        rows = read(road().box(0, 2, 39, 45, 70, "tar"));
        none("driveway", rows.at(X + 1, 70, Z + 34));
        same("behind the driveway", rows.at(X + 3, 70, Z + 34).isPresent(), true);
        land = road();
        land.owner = Set.of("zct:town@2");
        none("another town", read(land).at(X, 70, Z + 34));

        // The log shows eight pieces. The rows must know all of them.
        land = new Painted();
        for (int number = 0; number < 15; number++) land.box(-77, 77, 6 * number - 45, 6 * number - 41, 70, "tar");
        rows = read(land);
        for (int number = 0; number < 15; number++) same("road " + number, rows.at(X, 70, Z + 6 * number - 43).isPresent(), true);
        System.out.println("ROAD ROWS CHECK: PASSED, " + checks + " checks");
    }

    private static RoadRows read(Painted land) {
        return RoadRows.read(land, land, X, 70, Z).orElseThrow();
    }

    private static void row(String name, Optional<RoadRows.Row> found, int x, int z, int way, String cells) {
        var row = found.orElseThrow(() -> new AssertionError(name + ": no row"));
        same(name + ", first and way", (row.x() - X) + " " + row.feet() + " " + (row.z() - Z) + " " + row.way(), x + " 70 " + z + " " + way);
        same(name + ", cells", String.join(" ", row.cells().stream().map(cell -> cell.block() + "@" + cell.feet()).toList()), cells);
    }

    private static void none(String name, Optional<RoadRows.Row> found) {
        same(name, found.isPresent(), false);
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
