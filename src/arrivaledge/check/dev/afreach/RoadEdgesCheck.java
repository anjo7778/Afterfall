package dev.afreach;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Checks RoadEdges on painted land, through the derived RoadShape. The materials are invented and say nothing about ZCT. No Minecraft. */
final class RoadEdgesCheck {
    private static final int X = -500;
    private static final int Z = 1064;
    private static final Set<String> HERE = Set.of("zct:town@1");
    private static int checks;

    private RoadEdgesCheck() {}

    private static final class Painted implements RoadShape.Land, ResidentStreet.Land {
        final Map<String, RoadShape.Column> columns = new HashMap<>();
        Set<String> owner = HERE;

        /** Positions count from the player. Both ends are included. */
        Painted box(int fromX, int toX, int fromZ, int toZ, int feet, String block, boolean hollow) {
            for (int x = fromX; x <= toX; x++) {
                for (int z = fromZ; z <= toZ; z++) columns.put((X + x) + "," + (Z + z), new RoadShape.Column(feet, block, false, hollow));
            }
            return this;
        }

        @Override
        public RoadShape.Column column(int x, int z) {
            return columns.getOrDefault(x + "," + z, new RoadShape.Column(70, "grass", true, false));
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            throw new AssertionError("RoadEdges must not use the strict surface");
        }

        @Override
        public boolean open(int x, int y, int z) {
            throw new AssertionError("RoadEdges must not measure admission");
        }

        @Override
        public Set<String> city(int chunkX, int chunkZ) {
            return chunkX == X >> 4 && chunkZ == Z >> 4 ? owner : HERE;
        }
    }

    /** Nine wide, 28 to 45 blocks away where it counts, and as long as the land that is read. */
    private static Painted road() {
        return new Painted().box(-77, 77, 30, 38, 70, "curb", false).box(-77, 77, 31, 37, 70, "tar", false);
    }

    public static void main(String[] args) {
        same("countryside", pieces(new Painted()).size(), 0);

        var found = one("road", road());
        has("road", found, Map.of("guess", "road", "rows", "155", "gaps", "0", "width", "9..9", "ends", "open,open", "sides", "land*100", "slant", "false"));
        has("road", found, Map.of("surface", "tar*77,curb*22", "edge1", "curb*100", "edge2", "tar*100", "middle", "tar*100"));

        // Mixed blocks give many different rows, but one piece with steady edges.
        var land = road();
        for (int x = -77; x <= 77; x++) for (int z = 31; z <= 37; z++) if (Math.floorMod(x * x + 3 * z, 7) < 3) land.box(x, x, z, z, 70, "soot", false);
        has("mixed surface", one("mixed surface", land), Map.of("guess", "road", "rows", "155", "edge1", "curb*100"));

        // A driveway widens three rows. The road goes on behind it. The three rows are a short piece of their own.
        var all = pieces(road().box(0, 2, 39, 45, 70, "tar", false));
        same("driveway", all.size(), 2);
        has("driveway", all.getFirst(), Map.of("guess", "road", "rows", "152", "gaps", "3", "ends", "open,open"));
        has("driveway", all.getLast(), Map.of("guess", "short", "rows", "3"));

        // Four arms of a crossing. The crossing itself is wide.
        all = pieces(road().box(0, 8, -77, 77, 70, "tar", false));
        same("crossing", all.size(), 4);
        for (var arm : all) has("crossing", arm, Map.of("guess", "road", "ends", "open,wider"));

        // A wreck on the middle cuts the road.
        all = pieces(road().box(0, 4, 33, 35, 72, "wreck", false));
        same("wreck", all.size(), 2);
        for (var part : all) has("wreck", part, Map.of("guess", "road", "ends", "open,wall"));

        land = new Painted();
        for (int x = -77; x <= 77; x++) {
            for (int z = -77; z <= 77; z++) if (Math.abs(x - z - 40) <= 6) land.box(x, x, z, z, 70, "tar", false);
        }
        all = pieces(land);
        same("diagonal road", all.isEmpty(), false);
        for (var part : all) has("diagonal road", part, Map.of("guess", "road", "slant", "true", "surface", "tar*100"));

        // Walls on both sides are a street between houses. Walls at the ends too are a courtyard.
        has("between houses", one("between houses", new Painted().box(-77, 77, 29, 39, 76, "brick", false).box(-77, 77, 30, 38, 70, "tar", false)),
                Map.of("guess", "road", "sides", "wall*100", "ends", "open,open"));
        has("courtyard", one("courtyard", new Painted().box(-21, 20, 29, 39, 76, "brick", false).box(-20, 19, 30, 38, 70, "tar", false)),
                Map.of("guess", "court", "rows", "40", "sides", "wall*100", "ends", "wall,wall"));

        // RoadShape calls a solid roof two blocks above the land a road. The sides tell it apart.
        has("low roof", one("low roof", new Painted().box(-20, 19, 30, 38, 72, "tar", false)), Map.of("guess", "raised", "sides", "drop*100"));
        same("roof with a room", pieces(new Painted().box(-20, 19, 30, 38, 72, "tar", true)).size(), 0);
        same("parking lot", pieces(new Painted().box(-20, 19, 28, 60, 70, "tar", false)).size(), 0);
        same("sidewalk", pieces(new Painted().box(-77, 77, 30, 31, 70, "walk", false)).size(), 0);

        same("road three blocks lower", pieces(new Painted().box(-77, 77, 30, 38, 67, "tar", false)).size(), 0);
        land = road();
        land.owner = Set.of("zct:town@2");
        same("another town", pieces(land).size(), 0);
        System.out.println("ROAD EDGES CHECK: PASSED, " + checks + " checks");
    }

    /** The pieces, after checking that they hold every column that was kept. */
    private static List<Map<String, String>> pieces(Painted land) {
        var lines = RoadShape.explain(land, land, X, 70, Z);
        var sums = rows(lines, "edges ").getFirst();
        var pieces = rows(lines, "piece ");
        same("number of pieces", Integer.toString(pieces.size()), sums.get("pieces"));
        same("columns of pieces", total(pieces), sums.get("kept"));
        same("columns of guesses", total(rows(lines, "guess ")), sums.get("kept"));
        if (land.owner.equals(HERE)) same("agrees with RoadShape", sums.get("kept"), rows(lines, "sums ").getFirst().get("ring_level"));
        return pieces;
    }

    private static Map<String, String> one(String name, Painted land) {
        var pieces = pieces(land);
        same(name + ", pieces", pieces.size(), 1);
        return pieces.getFirst();
    }

    private static String total(List<Map<String, String>> rows) {
        return Integer.toString(rows.stream().mapToInt(row -> Integer.parseInt(row.get("columns"))).sum());
    }

    private static List<Map<String, String>> rows(List<String> lines, String start) {
        return lines.stream().filter(line -> line.startsWith(start)).map(line -> {
            Map<String, String> found = new HashMap<>();
            for (var part : line.split(" ")) if (part.contains("=")) found.put(part.split("=")[0], part.split("=")[1]);
            return found;
        }).toList();
    }

    private static void has(String name, Map<String, String> found, Map<String, String> wanted) {
        wanted.forEach((key, value) -> same(name + ", " + key, found.get(key), value));
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
