package dev.afreach;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Checks RoadShape on painted land. The materials are invented and say nothing about ZCT. Plain Java, no Minecraft. */
final class RoadShapeCheck {
    private static final int X = -500;
    private static final int Z = 1064;
    private static final Set<String> HERE = Set.of("zct:town@1");
    private static int checks;

    private RoadShapeCheck() {}

    private static final class Painted implements RoadShape.Land, ResidentStreet.Land {
        final Map<String, RoadShape.Column> columns = new HashMap<>();
        Set<String> owner = HERE;
        boolean loaded = true;

        /** Positions count from the player. Both ends are included. */
        Painted box(int fromX, int toX, int fromZ, int toZ, int feet, String block, boolean hollow) {
            for (int x = fromX; x <= toX; x++) {
                for (int z = fromZ; z <= toZ; z++) columns.put((X + x) + "," + (Z + z), new RoadShape.Column(feet, block, false, hollow));
            }
            return this;
        }

        @Override
        public RoadShape.Column column(int x, int z) {
            return loaded ? columns.getOrDefault(x + "," + z, new RoadShape.Column(70, "grass", true, false)) : null;
        }

        @Override
        public ResidentStreet.Surface surface(int x, int z) {
            throw new AssertionError("RoadShape must not use the strict surface");
        }

        @Override
        public boolean open(int x, int y, int z) {
            throw new AssertionError("RoadShape must not measure admission");
        }

        @Override
        public Set<String> city(int chunkX, int chunkZ) {
            return chunkX == X >> 4 && chunkZ == Z >> 4 ? owner : HERE;
        }
    }

    private static Painted road(int first, int last, String left, String right) {
        return new Painted().box(-77, 77, first, first, 70, left, false).box(-77, 77, first + 1, last - 1, 70, "tar", false)
                .box(-77, 77, last, last, 70, right, false);
    }

    public static void main(String[] args) {
        only("countryside", new Painted(), "land");
        same("countryside", sums(new Painted()).get("player_block"), "grass");
        only("gravel patch", new Painted().box(5, 14, 5, 14, 70, "gravel", false), "small");

        // Nine wide and as long as the land that is read. Every material may be unknown.
        var land = road(30, 38, "curb", "curb");
        only("road", land, "road");
        var sums = sums(land);
        same("road in the ring", sums.get("ring_road"), sums.get("road"));
        same("road at the player's height", sums.get("ring_level"), sums.get("road"));
        same("road in the same town", sums.get("ring_shared"), sums.get("road"));
        has("road", land, "section kind=road runs=67 slant=false bands=curb^0*1,tar^0*7,curb^0*1");
        has("road", land, "total kind=road runs=67 different=1");
        same("mirrored", sections(road(30, 38, "curb", "wall")), sections(road(30, 38, "wall", "curb")));
        land = new Painted().box(30, 38, -77, 77, 70, "tar", false);
        only("road to the south", land, "road");
        has("road to the south", land, "section kind=road runs=67 slant=false bands=tar^0*9");
        land = road(30, 38, "curb", "curb").box(-77, 77, 30, 30, 71, "walk", false).box(-77, 77, 38, 38, 71, "walk", false);
        has("raised sidewalks", land, "section kind=road runs=67 slant=false bands=walk^1*1,tar^0*7,walk^1*1");
        land = road(30, 38, "curb", "curb");
        land.owner = Set.of("zct:town@2");
        same("another town", sums(land).get("ring_shared"), "0");
        has("structures without their start", land, "structure name=zct:town chunks=");
        land = new Painted().box(-77, 77, 30, 38, 80, "tar", false).box(-77, 77, 39, 77, 80, "stone", false).box(-77, 77, -77, 29, 80, "stone", false);
        only("rock on all sides", land, "wide");
        land = new Painted().box(-77, 77, 30, 38, 60, "tar", false);
        only("road in a cutting", land, "road");
        same("road in a cutting", sums(land).get("ring_level"), "0");

        land = new Painted();
        for (int x = -77; x <= 77; x++) {
            for (int z = -77; z <= 77; z++) if (Math.abs(x - z - 40) <= 6) land.box(x, x, z, z, 70, "tar", false);
        }
        only("diagonal road", land, "road");
        same("diagonal road", String.join("\n", sections(land)).contains("slant=true"), true);

        only("sidewalk alone", new Painted().box(-77, 77, 30, 31, 70, "walk", false), "narrow");
        only("parking lot", new Painted().box(-20, 19, 1, 40, 70, "tar", false), "wide");
        only("small parking lot", new Painted().box(-15, 14, 10, 25, 70, "tar", false), "wide");
        only("roof", new Painted().box(-15, 14, 10, 21, 78, "tar", true), "roof");
        only("solid roof", new Painted().box(-15, 14, 10, 21, 78, "tar", false), "unsure");
        only("road above a cellar", new Painted().box(-77, 77, 30, 38, 70, "tar", true), "unsure");

        // A wreck two blocks high does not hide the road before and behind it.
        sums = sums(road(30, 38, "curb", "curb").box(0, 4, 33, 34, 72, "wreck", false));
        same("wreck", sums.get("small"), "10");
        same("road around the wreck", Integer.parseInt(sums.get("road")) > 400, true);

        // More materials than lines. Nothing may get lost.
        land = new Painted();
        for (int number = 0; number < 20; number++) land.box(number, number, 0, 0, 70, "kind" + number, false);
        only("many materials", land, "small");
        has("many materials", land, "material name=others columns=");

        land = new Painted();
        land.loaded = false;
        same("not loaded", lines(land), List.of("unloaded"));
        System.out.println("ROAD SHAPE CHECK: PASSED, " + checks + " checks");
    }

    private static List<String> lines(Painted land) {
        return RoadShape.explain(land, land, X, 70, Z);
    }

    private static List<String> sections(Painted land) {
        return lines(land).stream().filter(line -> line.startsWith("section ")).toList();
    }

    private static Map<String, String> fields(String line) {
        var found = new HashMap<String, String>();
        for (var part : line.split(" ")) if (part.contains("=")) found.put(part.split("=")[0], part.split("=")[1]);
        return found;
    }

    /** The first line, after checking that shapes and materials both add up to all columns. */
    private static Map<String, String> sums(Painted land) {
        var lines = lines(land);
        var sums = fields(lines.getFirst());
        int shapes = 0;
        for (var kind : RoadShape.Kind.values()) shapes += Integer.parseInt(sums.get(kind.name().toLowerCase(java.util.Locale.ROOT)));
        int materials = lines.stream().filter(line -> line.startsWith("material ")).mapToInt(line -> Integer.parseInt(fields(line).get("columns"))).sum();
        same("sum of shapes", shapes, Integer.parseInt(sums.get("columns")));
        same("sum of materials", materials, shapes);
        same("last line", lines.getLast(), "done");
        return sums;
    }

    /** All paved columns have this one shape. */
    private static void only(String name, Painted land, String wanted) {
        var sums = sums(land);
        for (var kind : RoadShape.Kind.values()) {
            String key = kind.name().toLowerCase(java.util.Locale.ROOT);
            if (key.equals(wanted)) same(name + " is " + key, Integer.parseInt(sums.get(key)) > 0, true);
            else if (kind != RoadShape.Kind.LAND) same(name + " is not " + key, sums.get(key), "0");
        }
    }

    private static void has(String name, Painted land, String start) {
        same(name + ": " + start, lines(land).stream().anyMatch(line -> line.startsWith(start)), true);
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
