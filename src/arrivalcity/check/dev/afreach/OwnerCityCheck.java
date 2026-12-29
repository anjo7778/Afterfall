package dev.afreach;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Checks that player and street must lie in the same city, on painted land. Plain Java. StreetCheck.java covers everything else. */
final class OwnerCityCheck {
    private static final int X = 3186;
    private static final int Z = -1860;
    /** The chunk of the player. The street at x -33, z 4 from there does not touch it. */
    private static final String OWNER = "199,-117";
    private static final Set<String> HERE = Set.of("city@1");
    private static final Set<String> THERE = Set.of("city@2");

    private static int checks;

    private OwnerCityCheck() {}

    private static final class Painted implements ResidentStreet.Land {
        final Map<String, ResidentStreet.Ground> ground = new HashMap<>();
        /** Null as a value means that the chunk is not loaded. */
        final Map<String, Set<String>> cities = new HashMap<>();
        final Set<String> others;

        Painted(Set<String> owner, Set<String> others) {
            cities.put(OWNER, owner);
            this.others = others;
        }

        /** A street along X. The first of the six cells is given from the player. */
        Painted street(int x, int z) {
            strip(x - 17, x + 32, z, ResidentStreet.Ground.GRAY);
            strip(x - 17, x + 32, z + 2, ResidentStreet.Ground.GRAY);
            strip(x - 12, x + 23, z - 2, ResidentStreet.Ground.GRAY);
            strip(x - 1, x + 9, z + 8, ResidentStreet.Ground.LIGHT_GRAY);
            strip(x - 1, x + 9, z - 8, ResidentStreet.Ground.LIGHT_GRAY);
            strip(x - 1, x + 2, z + 6, ResidentStreet.Ground.ANDESITE);
            strip(x + 15, x + 18, z + 6, ResidentStreet.Ground.ANDESITE);
            return this;
        }

        private void strip(int from, int to, int z, ResidentStreet.Ground kind) {
            for (int x = from; x <= to; x++) ground.put((X + x) + "," + (Z + z), kind);
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            return new ResidentStreet.Surface(68, ground.getOrDefault(x + "," + z, ResidentStreet.Ground.OTHER));
        }

        @Override
        public boolean open(int x, int y, int z) {
            return true;
        }

        @Override
        public Set<String> city(int chunkX, int chunkZ) {
            String key = chunkX + "," + chunkZ;
            return cities.containsKey(key) ? cities.get(key) : others;
        }
    }

    public static void main(String[] args) {
        var land = new Painted(HERE, HERE).street(-33, 4);
        var site = run("same city", land, ResidentStreet.State.FOUND, false).site();
        same("site", site, new ResidentStreet.Site(3153, 68, -1856, ResidentStreet.Heading.X, HERE));
        same("same city holds", ResidentStreet.holds(land, X, Z, site), true);
        land.cities.put(OWNER, THERE);
        same("player's chunk in another city does not hold", ResidentStreet.holds(land, X, Z, site), false);
        land.cities.put(OWNER, null);
        same("player's chunk unloaded does not hold", ResidentStreet.holds(land, X, Z, site), false);

        // A loaded chunk with another city, or with none, is an answer. A chunk that is not loaded is not.
        run("disjoint", new Painted(THERE, HERE).street(-33, 4), ResidentStreet.State.NONE, true);
        run("player in no city", new Painted(Set.of(), HERE).street(-33, 4), ResidentStreet.State.NONE, true);
        run("player's chunk not loaded", new Painted(null, HERE).street(-33, 4), ResidentStreet.State.LOST, false);
        land = new Painted(THERE, HERE).street(-33, 4);
        land.cities.put("196,-116", null);
        run("street chunk not loaded, others disjoint", land, ResidentStreet.State.LOST, false);
        run("no street at all", new Painted(HERE, HERE), ResidentStreet.State.NONE, false);

        site = run("one of two shared", new Painted(Set.of("city@1", "city@2"), Set.of("city@2", "city@3")).street(-33, 4),
                ResidentStreet.State.FOUND, false).site();
        same("shared start only", site.city(), THERE);

        // The nearer street belongs to another city, the farther one to the player's.
        land = new Painted(HERE, THERE).street(-33, 4).street(-33, -30);
        for (int x = 190; x <= 210; x++) {
            land.cities.put(x + ",-118", HERE);
            land.cities.put(x + ",-119", HERE);
        }
        same("street of the player's city", run("two cities", land, ResidentStreet.State.FOUND, true).site().z(), Z - 30);
        System.out.println("OWNER CITY CHECK: PASSED, " + checks + " checks");
    }

    private static ResidentStreet run(String name, Painted land, ResidentStreet.State expected, boolean refused) {
        var street = new ResidentStreet(land, X, Z);
        int steps = 0;
        while (street.step() == ResidentStreet.State.SEARCHING) {
            if (++steps > 65) throw new AssertionError(name + ": too many steps");
        }
        same(name, street.step(), expected);
        same(name + ", street refused for its city", street.withoutCity() > 0, refused);
        same(name + ", site", street.site() != null, expected == ResidentStreet.State.FOUND);
        return street;
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
