package dev.afreach;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Checks StreetReasons on painted land, and that it always agrees with ResidentStreet. Plain Java, no Minecraft. */
final class StreetReasonsCheck {
    private static final int X = -500;
    private static final int Z = 1064;
    private static final Set<String> HERE = Set.of("city@1");
    private static int checks;

    private StreetReasonsCheck() {}

    private static final class Painted implements ResidentStreet.Land {
        final Map<String, ResidentStreet.Surface> columns = new HashMap<>();
        Set<String> owner = HERE;
        boolean open = true;
        boolean loaded = true;

        /** Steps along and to the side are given, so that a street can lie in any direction. The first cell is given from the player. */
        Painted street(int x, int z, int alongX, int alongZ, int sideX, int sideZ) {
            int[][] strips = {{0, 0, -17, 32}, {0, 2, -17, 32}, {0, -2, -12, 23}, {1, 8, -1, 9}, {1, -8, -1, 9}, {2, 6, -1, 2}, {2, 6, 15, 18}};
            for (var strip : strips) {
                for (int along = strip[2]; along <= strip[3]; along++) {
                    set(x + along * alongX + strip[1] * sideX, z + along * alongZ + strip[1] * sideZ, 70, ResidentStreet.Ground.values()[strip[0]]);
                }
            }
            return this;
        }

        void set(int x, int z, int feet, ResidentStreet.Ground ground) {
            columns.put((X + x) + "," + (Z + z), new ResidentStreet.Surface(feet, ground));
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            return loaded ? columns.getOrDefault(x + "," + z, new ResidentStreet.Surface(70, ResidentStreet.Ground.OTHER)) : null;
        }

        @Override
        public boolean open(int x, int y, int z) {
            return open;
        }

        @Override
        public Set<String> city(int chunkX, int chunkZ) {
            return chunkX == X >> 4 && chunkZ == Z >> 4 ? owner : HERE;
        }
    }

    public static void main(String[] args) {
        var sums = explain(new Painted());
        that("no road", sums, "level", 0);
        that("no road", sums, "fits", 0);
        that("no road", sums, "closest", -1);
        same("all lanes are not gray", sums.get("not_gray"), sums.get("lanes"));
        same("no road", sums.get("same_elevation"), "false");

        // Both known directions fit, and nothing else is wrong with the best lane.
        for (var painted : new Painted[] {new Painted().street(-33, 4, 1, 0, 0, 1), new Painted().street(4, -33, 0, 1, -1, 0)}) {
            sums = explain(painted);
            that("known street", sums, "fits", 1);
            that("known street", sums, "closest", 0);
            same("known street", sums.get("same_elevation"), "true");
        }
        // The other six ways. Their first cells lie so that all six cells are in the ring.
        int[][] others = {{33, 4, -1, 0, 0, -1}, {4, 33, 0, -1, 1, 0}, {-33, 4, 1, 0, 0, -1}, {4, -33, 0, 1, 1, 0}, {33, 4, -1, 0, 0, 1}, {4, 33, 0, -1, -1, 0}};
        for (var way : others) {
            sums = explain(new Painted().street(way[0], way[1], way[2], way[3], way[4], way[5]));
            that("other way", sums, "fits", 0);
            that("other way", sums, "turned", 1);
        }

        var land = new Painted().street(-33, 4, 1, 0, 0, 1);
        land.set(-33 + 32, 4, 70, ResidentStreet.Ground.OTHER);
        sums = explain(land);
        that("one wrong cell", sums, "closest", 1);
        that("one wrong cell", sums, "fits", 0);
        that("one wrong cell", sums, "not_open", 0);
        same("the center strip is named", number(sums, "gray_center") > 0, true);

        land = new Painted().street(-33, 4, 1, 0, 0, 1);
        land.open = false;
        sums = explain(land);
        same("closed", sums.get("not_open"), sums.get("level"));
        that("closed", sums, "closest", 0);
        land = new Painted().street(-33, 4, 1, 0, 0, 1);
        land.owner = Set.of("city@2");
        sums = explain(land);
        same("another city", sums.get("not_shared"), sums.get("level"));

        land = new Painted();
        for (int x = -33; x <= -28; x++) land.set(x, 4, 60 - x, ResidentStreet.Ground.GRAY);
        sums = explain(land);
        that("slope", sums, "not_level", 1);
        that("slope", sums, "level", 0);
        land = new Painted();
        for (int x = -33; x <= -28; x++) land.set(x, 4, 75, ResidentStreet.Ground.GRAY);
        sums = explain(land);
        that("higher road", sums, "level", 1);
        same("higher road", sums.get("same_elevation"), "false");

        land = new Painted();
        land.loaded = false;
        same("not loaded", StreetReasons.explain(land, X, 70, Z), "unloaded");
        System.out.println("STREET REASONS CHECK: PASSED, " + checks + " checks");
    }

    /** The sums, after checking that they add up and that ResidentStreet comes to the same end. */
    private static Map<String, String> explain(Painted land) {
        var sums = new HashMap<String, String>();
        for (var part : StreetReasons.explain(land, X, 70, Z).split(" ")) sums.put(part.split("=")[0], part.split("=")[1]);
        same("sum of lanes", number(sums, "not_gray") + number(sums, "not_level") + number(sums, "level"), number(sums, "lanes"));
        var street = new ResidentStreet(land, X, Z);
        ResidentStreet.State state;
        do state = street.step(); while (state == ResidentStreet.State.SEARCHING);
        same("ResidentStreet agrees", state == ResidentStreet.State.FOUND, number(sums, "fits") > 0);
        return sums;
    }

    private static int number(Map<String, String> sums, String name) {
        return Integer.parseInt(sums.get(name));
    }

    private static void that(String name, Map<String, String> sums, String key, int wanted) {
        same(name + ", " + key, number(sums, key), wanted);
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
