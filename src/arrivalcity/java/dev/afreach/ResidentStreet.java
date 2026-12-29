package dev.afreach;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One bounded search for a ZCT street around a place. It knows nothing of Minecraft, so StreetCheck.java can test it without the game.
 *
 * <p>A site is six gray concrete cells in a row, level, open and all INNER to OUTER blocks away on the ground, with the street of PATTERN
 * around the first cell. The nearest centre wins, then the smaller x, the smaller z, the X direction, and the centre as the earliest of the
 * six cells.
 */
final class ResidentStreet {
    static final int INNER = 28;
    static final int OUTER = 45;
    static final int CELLS = 6;
    static final int CENTERS_PER_STEP = 128;
    /** The first cell is at most OUTER away on each axis, and the pattern reaches 32 further. */
    static final int REACH = 77;
    static final int WIDTH = 2 * REACH + 1;

    enum Ground { GRAY, LIGHT_GRAY, ANDESITE, OTHER }

    enum State { SEARCHING, FOUND, NONE, LOST }

    /** Along the street from the first cell, and to its side. */
    private record Strip(Ground ground, int side, int from, int to) {}

    private static final List<Strip> PATTERN = List.of(
            new Strip(Ground.GRAY, 0, -17, 32), new Strip(Ground.GRAY, 2, -17, 32), new Strip(Ground.GRAY, -2, -12, 23),
            new Strip(Ground.LIGHT_GRAY, 8, -1, 9), new Strip(Ground.LIGHT_GRAY, -8, -1, 9),
            new Strip(Ground.ANDESITE, 6, -1, 2), new Strip(Ground.ANDESITE, 6, 15, 18));

    /** X runs east with positive sides to the south. Z is the same street after a quarter turn: south, with positive sides to the west. */
    enum Heading {
        X, Z;

        int x(int x, int along, int side) {
            return this == X ? x + along : x - side;
        }

        int z(int z, int along, int side) {
            return this == X ? z + side : z + along;
        }
    }

    /** The highest surface of a column. A player stands at the height feet. */
    record Surface(int feet, Ground ground) {}

    /** The first of the six cells, the way they run, and the city structures that the place and all chunks of the street share. */
    record Site(int x, int y, int z, Heading heading, Set<String> city) {}

    /** The world. It must never load anything. */
    interface Land {
        /** Null if the chunk is not loaded. */
        Surface surface(int x, int z);

        /** Whether the cell is free, under open sky and without block light. */
        boolean open(int x, int y, int z);

        /** The starts of the city structures that reach into this chunk. Null if it is not loaded. */
        Set<String> city(int chunkX, int chunkZ);
    }

    private static final class Unloaded extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private final Land land;
    private final int atX;
    private final int atZ;
    private final Surface[] seen = new Surface[WIDTH * WIDTH];
    private final List<int[]> centers = new ArrayList<>();
    private int next;
    private int reads;
    private int withoutCity;
    private Site site;
    private State state = State.SEARCHING;

    ResidentStreet(Land land, int atX, int atZ) {
        this.land = land;
        this.atX = atX;
        this.atZ = atZ;
        for (int dx = -OUTER; dx <= OUTER; dx++) {
            for (int dz = -OUTER; dz <= OUTER; dz++) centers.add(new int[] {dx, dz});
        }
        centers.sort(Comparator.<int[]>comparingInt(at -> at[0] * at[0] + at[1] * at[1]).thenComparingInt(at -> at[0]).thenComparingInt(at -> at[1]));
    }

    /** Looks at the next centers. Once the state is no longer SEARCHING it never changes. */
    State step() {
        if (state != State.SEARCHING) return state;
        try {
            for (int end = Math.min(next + CENTERS_PER_STEP, centers.size()); next < end; next++) {
                var at = centers.get(next);
                if (!inRing(atX + at[0], atZ + at[1])) continue;
                for (var heading : Heading.values()) {
                    for (int offset = 0; offset < CELLS; offset++) {
                        site = check(heading.x(atX + at[0], -offset, 0), heading.z(atZ + at[1], -offset, 0), heading);
                        if (site != null) return state = State.FOUND;
                    }
                }
            }
        } catch (Unloaded missing) {
            return state = State.LOST;
        }
        if (next == centers.size()) state = State.NONE;
        return state;
    }

    /** Whether a frozen site still stands exactly as it was found. Reads the world again. */
    static boolean holds(Land land, int atX, int atZ, Site frozen) {
        try {
            return frozen.equals(new ResidentStreet(land, atX, atZ).check(frozen.x(), frozen.z(), frozen.heading()));
        } catch (Unloaded missing) {
            return false;
        }
    }

    /** The site whose first cell lies here, or null. */
    private Site check(int x, int z, Heading heading) {
        for (int along = 0; along < CELLS; along++) {
            if (!inRing(heading.x(x, along, 0), heading.z(z, along, 0))) return null;
        }
        int feet = surface(x, z).feet();
        for (int along = 0; along < CELLS; along++) {
            var cell = surface(heading.x(x, along, 0), heading.z(z, along, 0));
            if (cell.ground() != Ground.GRAY || cell.feet() != feet) return null;
        }
        for (var strip : PATTERN) {
            for (int along = strip.from(); along <= strip.to(); along++) {
                if (surface(heading.x(x, along, strip.side()), heading.z(z, along, strip.side())).ground() != strip.ground()) return null;
            }
        }
        for (int along = 0; along < CELLS; along++) {
            if (!land.open(heading.x(x, along, 0), feet, heading.z(z, along, 0))) return null;
        }
        var city = city(x, z, heading);
        if (city.isEmpty()) {
            withoutCity++;
            return null;
        }
        return new Site(x, feet, z, heading, city);
    }

    /** What the chunk of the place shares with every chunk of the street. A chunk that is not loaded says nothing about the city. */
    private Set<String> city(int x, int z, Heading heading) {
        var shared = new HashSet<>(loadedCity(atX, atZ));
        for (var strip : PATTERN) {
            for (int along = strip.from(); along <= strip.to(); along++) {
                shared.retainAll(loadedCity(heading.x(x, along, strip.side()), heading.z(z, along, strip.side())));
            }
        }
        return Set.copyOf(shared);
    }

    private Set<String> loadedCity(int x, int z) {
        var here = land.city(x >> 4, z >> 4);
        if (here == null) throw new Unloaded();
        return here;
    }

    private boolean inRing(int x, int z) {
        int dx = x - atX;
        int dz = z - atZ;
        int square = dx * dx + dz * dz;
        return square >= INNER * INNER && square <= OUTER * OUTER;
    }

    private Surface surface(int x, int z) {
        int index = (x - atX + REACH) * WIDTH + z - atZ + REACH;
        if (seen[index] == null) {
            var found = land.surface(x, z);
            if (found == null) throw new Unloaded();
            seen[index] = found;
            reads++;
        }
        return seen[index];
    }

    Site site() {
        return site;
    }

    int centersDone() {
        return next;
    }

    /** Different columns read, never more than WIDTH times WIDTH. */
    int reads() {
        return reads;
    }

    /** Streets that fit in every other way, but share no city structure with the place. One street can count several times. */
    int withoutCity() {
        return withoutCity;
    }
}
