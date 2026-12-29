package dev.afreach;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What kind of paved surface lies around a place, as sums only: materials, shapes and cross sections, never a position. It judges nothing and
 * accepts no street. ResidentStreet stays the only judge. Plain Java, so RoadShapeCheck.java can test it without the game.
 *
 * <p>Paved means every top block that is not earth, sand, plants, ice, snow or water. The material does not decide the shape, so that an
 * unknown road surface is found too. Neighbouring columns belong together if their heights differ by at most one.
 */
final class RoadShape {
    static final int RADIUS = ResidentStreet.OUTER;
    static final int REACH = ResidentStreet.REACH;
    private static final int WIDTH = 2 * REACH + 1;
    /** Blocks. A shorter surface is SMALL. Up to NARROW it may be a sidewalk, up to BROAD a road if it is also three times as long. */
    private static final double LONG = 24;
    private static final double NARROW = 4.5;
    private static final double BROAD = 16.5;
    private static final int DROP = 3;
    private static final int NAMES = 15;
    private static final int SECTIONS = 5;
    private static final int BANDS = 12;
    /** East, south and the two diagonals. The partner of each way crosses it at a right angle. */
    private static final int[][] WAYS = {{1, 0}, {0, 1}, {1, 1}, {1, -1}};

    /**
     * LAND is not paved. ROOF is hollow below and drops on both sides. UNSURE is long and only one of the two, such as a bridge, a road
     * above a cellar, or a solid roof. WIDE is a lot, a yard or a crossing.
     */
    enum Kind { LAND, ROOF, SMALL, UNSURE, NARROW, ROAD, WIDE }

    /** The highest surface: the height of feet on it, the block's name, whether it is land, and whether there is a room below. */
    record Column(int feet, String block, boolean land, boolean hollow) {}

    /** The world. It must never load anything. */
    interface Land {
        /** Null if the chunk is not loaded. */
        Column column(int x, int z);
    }

    /** From its first column, steps along one way. */
    private record Run(int x, int z, int way, int steps) {
        double blocks() {
            return way < 2 ? steps : steps * Math.sqrt(2);
        }
    }

    private record Shape(Kind kind, Run across) {}

    private final Column[][] columns = new Column[WIDTH][WIDTH];

    private RoadShape() {}

    /** All lines for the player who stands here, or only "unloaded". */
    static List<String> explain(Land land, ResidentStreet.Land cities, int atX, int atY, int atZ) {
        var shape = new RoadShape();
        for (int x = 0; x < WIDTH; x++) {
            for (int z = 0; z < WIDTH; z++) {
                shape.columns[x][z] = land.column(atX + x - REACH, atZ + z - REACH);
                if (shape.columns[x][z] == null) return List.of("unloaded");
            }
        }
        return shape.lines(cities, atX, atY, atZ);
    }

    private List<String> lines(ResidentStreet.Land cities, int atX, int atY, int atZ) {
        var structures = new TreeMap<String, Integer>();
        for (int x = atX - RADIUS >> 4; x <= atX + RADIUS >> 4; x++) {
            for (int z = atZ - RADIUS >> 4; z <= atZ + RADIUS >> 4; z++) {
                var here = cities.city(x, z);
                if (here == null) return List.of("unloaded");
                var names = new HashSet<String>();
                for (var start : here) names.add(start.substring(0, start.indexOf('@')));
                for (var name : names) structures.merge(name, 1, Integer::sum);
            }
        }
        var owner = cities.city(atX >> 4, atZ >> 4);
        int total = 0;
        int ring = 0;
        int level = 0;
        int shared = 0;
        var kinds = new int[Kind.values().length];
        var materials = new TreeMap<String, int[]>();
        var sections = new EnumMap<Kind, Map<String, Integer>>(Kind.class);
        var counted = new HashSet<String>();
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                int square = dx * dx + dz * dz;
                if (square > RADIUS * RADIUS) continue;
                int x = dx + REACH;
                int z = dz + REACH;
                var column = columns[x][z];
                var shape = shape(x, z);
                int kind = shape.kind().ordinal();
                total++;
                kinds[kind]++;
                materials.computeIfAbsent(column.block(), name -> new int[kinds.length])[kind]++;
                if (shape.kind() == Kind.ROAD && square >= ResidentStreet.INNER * ResidentStreet.INNER) {
                    ring++;
                    if (Math.abs(column.feet() - atY) <= 2) level++;
                    if (!Collections.disjoint(owner, cities.city(atX + dx >> 4, atZ + dz >> 4))) shared++;
                }
                // One cross section counts once, not once for each of its columns.
                if (shape.kind().compareTo(Kind.UNSURE) >= 0 && counted.add(shape.kind() + " " + shape.across())) {
                    String text = "slant=" + (shape.across().way() >= 2) + " bands=" + bands(shape.across());
                    sections.computeIfAbsent(shape.kind(), key -> new TreeMap<>()).merge(text, 1, Integer::sum);
                }
            }
        }
        var lines = new ArrayList<String>();
        lines.add("sums columns=" + total + counts(kinds) + " ring_road=" + ring + " ring_level=" + level + " ring_shared=" + shared
                + " player_on=" + name(shape(REACH, REACH).kind()) + " player_block=" + columns[REACH][REACH].block());
        structures.forEach((name, chunks) -> lines.add("structure name=" + name + " chunks=" + chunks));
        var names = new ArrayList<>(materials.entrySet());
        names.sort((a, b) -> Integer.compare(sum(b.getValue()), sum(a.getValue()))); // Stable, so equal ones stay in the order of their names.
        var rest = new int[kinds.length];
        for (int number = 0; number < names.size(); number++) {
            var row = names.get(number);
            if (number < NAMES) lines.add("material name=" + row.getKey() + " columns=" + sum(row.getValue()) + counts(row.getValue()));
            else for (int kind = 0; kind < rest.length; kind++) rest[kind] += row.getValue()[kind];
        }
        if (names.size() > NAMES) lines.add("material name=others columns=" + sum(rest) + counts(rest));
        sections.forEach((kind, found) -> {
            int runs = found.values().stream().mapToInt(Integer::intValue).sum();
            lines.add("total kind=" + name(kind) + " runs=" + runs + " different=" + found.size());
            found.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue(), a.getValue())).limit(SECTIONS)
                    .forEach(row -> lines.add("section kind=" + name(kind) + " runs=" + row.getValue() + " " + row.getKey()));
        });
        lines.add("done");
        return lines;
    }

    private Shape shape(int x, int z) {
        var column = columns[x][z];
        if (column.land()) return new Shape(Kind.LAND, null);
        var length = run(x, z, 0);
        var across = run(x, z, 1);
        if (Math.max(length.blocks(), across.blocks()) < LONG) {
            // Only a clearly long diagonal counts, because every square is longer from corner to corner.
            var one = run(x, z, 2);
            var other = run(x, z, 3);
            if (Math.max(one.blocks(), other.blocks()) >= 2 * LONG) {
                length = one;
                across = other;
            }
        }
        if (across.blocks() > length.blocks()) {
            var swap = length;
            length = across;
            across = swap;
        }
        boolean raised = drops(across, -1) && drops(across, across.steps());
        if (column.hollow() && raised) return new Shape(Kind.ROOF, across);
        if (length.blocks() < LONG) return new Shape(Kind.SMALL, across);
        if (column.hollow() || raised) return new Shape(Kind.UNSURE, across);
        if (across.blocks() < NARROW) return new Shape(Kind.NARROW, across);
        return new Shape(across.blocks() < BROAD && length.blocks() >= 3 * across.blocks() ? Kind.ROAD : Kind.WIDE, across);
    }

    private Run run(int x, int z, int way) {
        int stepX = WAYS[way][0];
        int stepZ = WAYS[way][1];
        int back = 0;
        while (joined(x - back * stepX, z - back * stepZ, x - (back + 1) * stepX, z - (back + 1) * stepZ)) back++;
        int on = 0;
        while (joined(x + on * stepX, z + on * stepZ, x + (on + 1) * stepX, z + (on + 1) * stepZ)) on++;
        return new Run(x - back * stepX, z - back * stepZ, way, back + on + 1);
    }

    private boolean joined(int x, int z, int nextX, int nextZ) {
        if (!inside(nextX, nextZ) || columns[nextX][nextZ].land()) return false;
        return Math.abs(columns[x][z].feet() - columns[nextX][nextZ].feet()) <= 1;
    }

    /** Whether the ground lies at least DROP lower just outside this end. The end of what was read says nothing. */
    private boolean drops(Run run, int outside) {
        int inside = outside < 0 ? 0 : run.steps() - 1;
        int x = run.x() + outside * WAYS[run.way()][0];
        int z = run.z() + outside * WAYS[run.way()][1];
        if (!inside(x, z)) return false;
        return columns[run.x() + inside * WAYS[run.way()][0]][run.z() + inside * WAYS[run.way()][1]].feet() - columns[x][z].feet() >= DROP;
    }

    private static boolean inside(int x, int z) {
        return x >= 0 && z >= 0 && x < WIDTH && z < WIDTH;
    }

    /** Block, height above the lowest column of the section, and how many in a row. A section and its mirror image read the same. */
    private String bands(Run run) {
        int lowest = Integer.MAX_VALUE;
        for (int step = 0; step < run.steps(); step++) lowest = Math.min(lowest, at(run, step).feet());
        var bands = new ArrayList<String>();
        for (int step = 0; step < run.steps(); ) {
            var first = at(run, step);
            int count = 0;
            while (step < run.steps() && at(run, step).block().equals(first.block()) && at(run, step).feet() == first.feet()) {
                step++;
                count++;
            }
            bands.add(first.block() + "^" + (first.feet() - lowest) + "*" + count);
        }
        if (bands.size() > BANDS) return "mixed";
        String one = String.join(",", bands);
        Collections.reverse(bands);
        String other = String.join(",", bands);
        return one.compareTo(other) <= 0 ? one : other;
    }

    private Column at(Run run, int step) {
        return columns[run.x() + step * WAYS[run.way()][0]][run.z() + step * WAYS[run.way()][1]];
    }

    private static String counts(int[] kinds) {
        var text = new StringBuilder();
        for (var kind : Kind.values()) text.append(' ').append(name(kind)).append('=').append(kinds[kind.ordinal()]);
        return text.toString();
    }

    private static int sum(int[] counts) {
        int sum = 0;
        for (int count : counts) sum += count;
        return sum;
    }

    private static String name(Kind kind) {
        return kind.name().toLowerCase(java.util.Locale.ROOT);
    }
}
