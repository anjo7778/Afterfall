package dev.afreach;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Why no street fits around a place, as sums only. It decides nothing: ResidentStreet stays the only judge. It names no position and no
 * block. Plain Java, like ResidentStreet, and it asks the same loaded land.
 *
 * <p>A lane is six cells in a row, all in the ring, in one of the two known directions. A lane whose six cells are gray concrete and level
 * is held against every rule, and each broken rule counts, not only the first.
 */
final class StreetReasons {
    /** Ground, side, from, to. The same strips as in ResidentStreet, in the same order. */
    private static final Object[][] PATTERN = {
            {ResidentStreet.Ground.GRAY, 0, -17, 32}, {ResidentStreet.Ground.GRAY, 2, -17, 32}, {ResidentStreet.Ground.GRAY, -2, -12, 23},
            {ResidentStreet.Ground.LIGHT_GRAY, 8, -1, 9}, {ResidentStreet.Ground.LIGHT_GRAY, -8, -1, 9},
            {ResidentStreet.Ground.ANDESITE, 6, -1, 2}, {ResidentStreet.Ground.ANDESITE, 6, 15, 18}};
    private static final String[] RULES = {"gray_center", "gray_plus_2", "gray_minus_2", "light_plus_8", "light_minus_8", "andesite_near", "andesite_far",
            "not_open", "not_shared"};
    /** Step along the street in x and z, then step to its positive side. The first two are X and Z of ResidentStreet. */
    private static final int[][] WAYS = {{1, 0, 0, 1}, {0, 1, -1, 0},
            {-1, 0, 0, -1}, {0, -1, 1, 0}, {1, 0, 0, -1}, {0, 1, 1, 0}, {-1, 0, 0, 1}, {0, -1, -1, 0}};
    private static final int KNOWN = 2;

    private static final class Unloaded extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private final ResidentStreet.Land land;
    private final int atX;
    private final int atZ;
    private final Map<Long, Set<String>> cities = new HashMap<>();

    private StreetReasons(ResidentStreet.Land land, int atX, int atZ) {
        this.land = land;
        this.atX = atX;
        this.atZ = atZ;
    }

    /** One line of sums for the player who stands here. */
    static String explain(ResidentStreet.Land land, int atX, int atY, int atZ) {
        try {
            return new StreetReasons(land, atX, atZ).sums(atY);
        } catch (Unloaded missing) {
            return "unloaded";
        }
    }

    private String sums(int atY) {
        int lanes = 0;
        int notGray = 0;
        int notLevel = 0;
        int level = 0;
        int fits = 0;
        int turned = 0;
        int closest = -1;
        boolean same = false;
        var broken = new int[RULES.length];
        for (int dx = -ResidentStreet.OUTER; dx <= ResidentStreet.OUTER; dx++) {
            for (int dz = -ResidentStreet.OUTER; dz <= ResidentStreet.OUTER; dz++) {
                for (int number = 0; number < WAYS.length; number++) {
                    var way = WAYS[number];
                    int x = atX + dx;
                    int z = atZ + dz;
                    if (!inRing(x, z, way)) continue;
                    boolean known = number < KNOWN;
                    boolean gray = true;
                    boolean flat = true;
                    int feet = surface(x, z).feet();
                    for (int along = 0; along < ResidentStreet.CELLS; along++) {
                        var cell = surface(x + along * way[0], z + along * way[1]);
                        gray &= cell.ground() == ResidentStreet.Ground.GRAY;
                        flat &= cell.feet() == feet;
                    }
                    if (known) {
                        lanes++;
                        if (!gray) notGray++;
                        else if (!flat) notLevel++;
                        else level++;
                    }
                    if (!gray || !flat) continue;
                    var wrong = wrong(x, feet, z, way);
                    int cells = 0;
                    boolean fit = true;
                    for (int rule = 0; rule < wrong.length; rule++) {
                        if (rule < PATTERN.length) cells += wrong[rule];
                        if (wrong[rule] == 0) continue;
                        fit = false;
                        if (known) broken[rule]++;
                    }
                    if (!known) {
                        if (fit) turned++;
                        continue;
                    }
                    if (fit) fits++;
                    if (closest < 0 || cells < closest) closest = cells;
                    same |= feet == atY;
                }
            }
        }
        var text = new StringBuilder("lanes=" + lanes + " not_gray=" + notGray + " not_level=" + notLevel + " level=" + level);
        for (int rule = 0; rule < RULES.length; rule++) text.append(' ').append(RULES[rule]).append('=').append(broken[rule]);
        return text + " fits=" + fits + " turned=" + turned + " closest=" + closest + " same_elevation=" + same;
    }

    /** Wrong cells for each strip, then closed cells of the six, then 1 if player and street share no city structure. */
    private int[] wrong(int x, int feet, int z, int[] way) {
        var wrong = new int[RULES.length];
        var shared = new HashSet<>(city(atX >> 4, atZ >> 4));
        for (int number = 0; number < PATTERN.length; number++) {
            var strip = PATTERN[number];
            int side = (int) strip[1];
            for (int along = (int) strip[2]; along <= (int) strip[3]; along++) {
                int cellX = x + along * way[0] + side * way[2];
                int cellZ = z + along * way[1] + side * way[3];
                if (surface(cellX, cellZ).ground() != strip[0]) wrong[number]++;
                if (!shared.isEmpty()) shared.retainAll(city(cellX >> 4, cellZ >> 4));
            }
        }
        for (int along = 0; along < ResidentStreet.CELLS; along++) {
            if (!land.open(x + along * way[0], feet, z + along * way[1])) wrong[PATTERN.length]++;
        }
        if (shared.isEmpty()) wrong[PATTERN.length + 1] = 1;
        return wrong;
    }

    private boolean inRing(int x, int z, int[] way) {
        for (int along = 0; along < ResidentStreet.CELLS; along++) {
            int dx = x + along * way[0] - atX;
            int dz = z + along * way[1] - atZ;
            int square = dx * dx + dz * dz;
            if (square < ResidentStreet.INNER * ResidentStreet.INNER || square > ResidentStreet.OUTER * ResidentStreet.OUTER) return false;
        }
        return true;
    }

    private ResidentStreet.Surface surface(int x, int z) {
        var found = land.surface(x, z);
        if (found == null) throw new Unloaded();
        return found;
    }

    private Set<String> city(int chunkX, int chunkZ) {
        return cities.computeIfAbsent((long) chunkX << 32 | chunkZ & 0xffffffffL, key -> {
            var found = land.city(chunkX, chunkZ);
            if (found == null) throw new Unloaded();
            return found;
        });
    }
}
