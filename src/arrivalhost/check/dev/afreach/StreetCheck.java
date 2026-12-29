package dev.afreach;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Checks ResidentStreet on painted land. Plain Java, no Minecraft. The street is written out here again, on purpose. */
final class StreetCheck {
    private static final int X = 3186;
    private static final int Z = -1860;
    private static final Object[][] STREET = {
            {ResidentStreet.Ground.GRAY, 0, -17, 32}, {ResidentStreet.Ground.GRAY, 2, -17, 32}, {ResidentStreet.Ground.GRAY, -2, -12, 23},
            {ResidentStreet.Ground.LIGHT_GRAY, 8, -1, 9}, {ResidentStreet.Ground.LIGHT_GRAY, -8, -1, 9},
            {ResidentStreet.Ground.ANDESITE, 6, -1, 2}, {ResidentStreet.Ground.ANDESITE, 6, 15, 18}};

    private static int checks;

    private StreetCheck() {}

    private static final class Painted implements ResidentStreet.Land {
        final Map<Long, ResidentStreet.Surface> columns = new HashMap<>();
        final Set<Long> closed = new HashSet<>();
        final Map<Long, Set<String>> cities = new HashMap<>();
        ResidentStreet.Surface rest = new ResidentStreet.Surface(70, ResidentStreet.Ground.OTHER);
        long unloaded = Long.MIN_VALUE;

        static long key(int x, int z) {
            return (long) x << 32 | z & 0xffffffffL;
        }

        /** Places are given from the player. */
        Painted street(int x, int z, boolean turned) {
            for (var strip : STREET) {
                for (int along = (int) strip[2]; along <= (int) strip[3]; along++) {
                    int side = (int) strip[1];
                    set(turned ? x - side : x + along, turned ? z + along : z + side, 68, (ResidentStreet.Ground) strip[0]);
                }
            }
            return this;
        }

        void set(int x, int z, int feet, ResidentStreet.Ground ground) {
            columns.put(key(X + x, Z + z), new ResidentStreet.Surface(feet, ground));
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            return key(x >> 4, z >> 4) == unloaded ? null : columns.getOrDefault(key(x, z), rest);
        }

        @Override
        public boolean open(int x, int y, int z) {
            return !closed.contains(key(x, z));
        }

        @Override
        public Set<String> city(int chunkX, int chunkZ) {
            return key(chunkX, chunkZ) == unloaded ? null : cities.getOrDefault(key(chunkX, chunkZ), Set.of("city@1", "city@2"));
        }
    }

    public static void main(String[] args) {
        // The lane of Calvale, seen from the place that was once proposed.
        var land = new Painted().street(-33, 4, false);
        var found = search(land, ResidentStreet.State.FOUND);
        same("x lane", found, new ResidentStreet.Site(3153, 68, -1856, ResidentStreet.Heading.X, Set.of("city@1", "city@2")));
        that("frozen site holds", ResidentStreet.holds(land, X, Z, found));
        land.set(-33 + 32, 4 + 2, 68, ResidentStreet.Ground.OTHER);
        that("changed site does not hold", !ResidentStreet.holds(land, X, Z, found));

        found = search(new Painted().street(4, -33, true), ResidentStreet.State.FOUND);
        same("z lane", found, new ResidentStreet.Site(X + 4, 68, Z - 33, ResidentStreet.Heading.Z, Set.of("city@1", "city@2")));

        int cells = 0;
        for (var strip : STREET) {
            for (int along = (int) strip[2]; along <= (int) strip[3]; along++) {
                land = new Painted().street(-33, 4, false);
                land.set(-33 + along, 4 + (int) strip[1], 68, ResidentStreet.Ground.OTHER);
                search(land, ResidentStreet.State.NONE);
                cells++;
            }
        }
        same("cells of the pattern", cells, 166);
        for (int along = 0; along < 6; along++) {
            land = new Painted().street(-33, 4, false);
            land.closed.add(Painted.key(X - 33 + along, Z + 4));
            search(land, ResidentStreet.State.NONE);
            land = new Painted().street(-33, 4, false);
            land.set(-33 + along, 4, 69, ResidentStreet.Ground.GRAY);
            search(land, ResidentStreet.State.NONE);
        }

        search(new Painted().street(-32, 4, false), ResidentStreet.State.NONE); // The last cell is 27.3 blocks away.
        search(new Painted().street(-45, 4, false), ResidentStreet.State.NONE); // The first cell is 45.2 blocks away.
        same("nearest", search(new Painted().street(-33, -30, false).street(-33, 4, false), ResidentStreet.State.FOUND).z(), Z + 4);
        same("farther alone", search(new Painted().street(-33, -30, false), ResidentStreet.State.FOUND).z(), Z - 30);
        same("smaller x on a tie", search(new Painted().street(28, 4, false).street(-33, 4, false), ResidentStreet.State.FOUND).x(), X - 33);

        land = new Painted().street(-33, 4, false);
        land.cities.put(Painted.key(X - 33 >> 4, Z + 4 >> 4), Set.of("city@2", "city@3"));
        same("shared city only", search(land, ResidentStreet.State.FOUND).city(), Set.of("city@2"));
        land.cities.put(Painted.key(X - 33 >> 4, Z + 4 >> 4), Set.of("city@3"));
        var lost = new ResidentStreet(land, X, Z);
        same("another city", run(lost), ResidentStreet.State.NONE);
        that("another city is counted", lost.withoutCity() > 0);

        land = new Painted().street(-33, 4, false);
        land.unloaded = Painted.key(X - 33 >> 4, Z + 4 >> 4);
        search(land, ResidentStreet.State.LOST);

        land = new Painted();
        land.rest = new ResidentStreet.Surface(70, ResidentStreet.Ground.GRAY);
        search(land, ResidentStreet.State.NONE);
        System.out.println("STREET CHECK: PASSED, " + checks + " checks");
    }

    private static ResidentStreet.Site search(Painted land, ResidentStreet.State expected) {
        var street = new ResidentStreet(land, X, Z);
        same("state", run(street), expected);
        return street.site();
    }

    /** Runs to the end and checks the bounds of every search. */
    private static ResidentStreet.State run(ResidentStreet street) {
        int steps = 0;
        ResidentStreet.State state;
        do {
            int before = street.centersDone();
            state = street.step();
            steps++;
            that("128 centers in a step", street.centersDone() - before <= 128);
        } while (state == ResidentStreet.State.SEARCHING);
        that("65 steps", steps <= 65);
        that("155 x 155 columns", street.reads() <= 155 * 155);
        if (state == ResidentStreet.State.NONE) same("all centers", street.centersDone(), 91 * 91);
        same("no second search", street.step(), state);
        return state;
    }

    private static void same(String name, Object found, Object wanted) {
        that(name + ": found " + found + ", wanted " + wanted, wanted.equals(found));
    }

    private static void that(String name, boolean holds) {
        checks++;
        if (!holds) throw new AssertionError(name);
    }
}
