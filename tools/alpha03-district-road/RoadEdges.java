package dev.afreach;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Follows the road-shaped surfaces that RoadShape found in the ring, near the player's height and in the player's own ZCT structure, row by
 * row, and tells what each piece is made of and what lies at its edges. Sums only, no positions. It judges nothing and accepts no street.
 *
 * <p>Rows need not be equal. A surface of mixed blocks still has steady shares, and its edges are counted by their distance from the side.
 * Plain Java. It reads only what RoadShape has already read, so it cannot load or wait.
 */
final class RoadEdges {
    /** A row belongs to a piece if its width differs from the first row by at most SAME. Up to GAP other rows, such as a driveway, are skipped. */
    private static final int SAME = 2;
    private static final int GAP = 3;
    private static final int LEVEL = 2;
    private static final int STEP = 2;
    private static final double LONG = 24;
    private static final int EDGE = 3;
    private static final int NAMES = 3;
    private static final int PIECES = 8;

    /** What lies beyond a side or an end. OPEN is the end of what was read, ANOTHER a piece that was followed before. */
    private enum Border { OPEN, LAND, WALL, DROP, WIDER, NARROWER, ANOTHER }

    /**
     * RAISED: a room below, or a drop on at least half of the sides, such as a low roof or a bridge. COURT: walls at both ends and on at
     * least half of the sides. LOT: not three times as long as wide.
     */
    private enum Guess { RAISED, COURT, SHORT, LOT, ROAD }

    private static final class Piece {
        final boolean slant;
        final List<Integer> widths = new ArrayList<>();
        final List<Border> ends = new ArrayList<>();
        final int[] sides = new int[Border.values().length];
        final Map<String, Integer> surface = new TreeMap<>();
        final Map<String, Integer> middle = new TreeMap<>();
        final List<Map<String, Integer>> edges = new ArrayList<>();
        int columns;
        int gaps;
        int cells;
        int hollow;

        Piece(boolean slant) {
            this.slant = slant;
            for (int depth = 0; depth < EDGE; depth++) edges.add(new TreeMap<>());
        }

        double blocks(int steps) {
            return slant ? steps * Math.sqrt(2) : steps;
        }

        Guess guess() {
            int beside = 2 * widths.size();
            if (2 * hollow >= cells || 2 * sides[Border.DROP.ordinal()] >= beside) return Guess.RAISED;
            if (ends.stream().allMatch(end -> end == Border.WALL) && 2 * sides[Border.WALL.ordinal()] >= beside) return Guess.COURT;
            if (blocks(widths.size()) < LONG) return Guess.SHORT;
            return widths.size() < 3 * widths.get(widths.size() / 2) ? Guess.LOT : Guess.ROAD;
        }
    }

    private final RoadShape road;
    private final Map<RoadShape.Run, Piece> rows = new HashMap<>();

    private RoadEdges(RoadShape road) {
        this.road = road;
    }

    static List<String> lines(RoadShape road, ResidentStreet.Land cities, int atX, int atY, int atZ) {
        return new RoadEdges(road).explain(cities, atX, atY, atZ);
    }

    private List<String> explain(ResidentStreet.Land cities, int atX, int atY, int atZ) {
        var owner = cities.city(atX >> 4, atZ >> 4);
        var pieces = new ArrayList<Piece>();
        int kept = 0;
        for (int dx = -ResidentStreet.OUTER; dx <= ResidentStreet.OUTER; dx++) {
            for (int dz = -ResidentStreet.OUTER; dz <= ResidentStreet.OUTER; dz++) {
                int square = dx * dx + dz * dz;
                if (square < ResidentStreet.INNER * ResidentStreet.INNER || square > ResidentStreet.OUTER * ResidentStreet.OUTER) continue;
                int x = dx + RoadShape.REACH;
                int z = dz + RoadShape.REACH;
                if (Math.abs(road.columns[x][z].feet() - atY) > LEVEL) continue;
                var shape = road.shape(x, z);
                if (shape.kind() != RoadShape.Kind.ROAD) continue;
                if (Collections.disjoint(owner, cities.city(atX + dx >> 4, atZ + dz >> 4))) continue;
                kept++;
                var piece = rows.get(shape.across());
                if (piece == null) pieces.add(piece = follow(shape.across()));
                piece.columns++;
            }
        }
        var lines = new ArrayList<String>();
        lines.add("edges kept=" + kept + " pieces=" + pieces.size());
        for (var guess : Guess.values()) {
            var same = pieces.stream().filter(piece -> piece.guess() == guess).toList();
            lines.add("guess name=" + name(guess) + " pieces=" + same.size() + " columns=" + same.stream().mapToInt(piece -> piece.columns).sum());
        }
        pieces.sort((a, b) -> Integer.compare(b.columns, a.columns));
        for (var piece : pieces.subList(0, Math.min(PIECES, pieces.size()))) lines.add(text(piece));
        return lines;
    }

    /** From this row both ways. Every step goes one row further, so it ends at the edge of what was read at the latest. */
    private Piece follow(RoadShape.Run first) {
        int across = first.way();
        int along = across ^ 1; // The ways of RoadShape are pairs at right angles.
        var piece = new Piece(across >= 2);
        add(piece, first);
        for (int sign = 1; sign >= -1; sign -= 2) {
            int x = middle(first, 0);
            int z = middle(first, 1);
            int gap = 0;
            Border end = null;
            while (end == null) {
                int nextX = x + sign * RoadShape.WAYS[along][0];
                int nextZ = z + sign * RoadShape.WAYS[along][1];
                end = beyond(x, z, nextX, nextZ);
                if (end != null) break;
                x = nextX;
                z = nextZ;
                var row = road.run(x, z, across);
                int more = row.steps() - first.steps();
                if (Math.abs(more) > SAME) {
                    if (++gap > GAP) end = more > 0 ? Border.WIDER : Border.NARROWER;
                } else if (rows.containsKey(row)) {
                    end = Border.ANOTHER;
                } else {
                    piece.gaps += gap;
                    gap = 0;
                    add(piece, row);
                    x = middle(row, 0);
                    z = middle(row, 1);
                }
            }
            piece.ends.add(end);
        }
        Collections.sort(piece.widths);
        Collections.sort(piece.ends); // So that the order tells no direction.
        return piece;
    }

    private void add(Piece piece, RoadShape.Run row) {
        rows.put(row, piece);
        piece.widths.add(row.steps());
        for (int step = 0; step < row.steps(); step++) {
            var column = road.columns[at(row, step, 0)][at(row, step, 1)];
            piece.cells++;
            if (column.hollow()) piece.hollow++;
            piece.surface.merge(column.block(), 1, Integer::sum);
            int depth = Math.min(step, row.steps() - 1 - step);
            if (depth < EDGE) piece.edges.get(depth).merge(column.block(), 1, Integer::sum);
            if (step == row.steps() / 2) piece.middle.merge(column.block(), 1, Integer::sum);
        }
        int last = row.steps() - 1;
        piece.sides[beyond(at(row, 0, 0), at(row, 0, 1), at(row, -1, 0), at(row, -1, 1)).ordinal()]++;
        piece.sides[beyond(at(row, last, 0), at(row, last, 1), at(row, last + 1, 0), at(row, last + 1, 1)).ordinal()]++;
    }

    /** Why the surface ends between two neighbours, or null if it goes on. */
    private Border beyond(int x, int z, int nextX, int nextZ) {
        if (!RoadShape.inside(nextX, nextZ)) return Border.OPEN;
        if (road.joined(x, z, nextX, nextZ)) return null;
        var next = road.columns[nextX][nextZ];
        int up = next.feet() - road.columns[x][z].feet();
        if (up <= -STEP) return Border.DROP;
        return next.land() ? Border.LAND : Border.WALL;
    }

    private static int at(RoadShape.Run row, int step, int axis) {
        return (axis == 0 ? row.x() : row.z()) + step * RoadShape.WAYS[row.way()][axis];
    }

    private static int middle(RoadShape.Run row, int axis) {
        return at(row, row.steps() / 2, axis);
    }

    private static String text(Piece piece) {
        var sides = new TreeMap<String, Integer>();
        for (var border : Border.values()) if (piece.sides[border.ordinal()] > 0) sides.put(name(border), piece.sides[border.ordinal()]);
        var text = new StringBuilder("piece guess=" + name(piece.guess()) + " slant=" + piece.slant + " columns=" + piece.columns + " rows=" + piece.widths.size()
                + " gaps=" + piece.gaps + " width=" + piece.widths.getFirst() + ".." + piece.widths.getLast() + " hollow=" + 100 * piece.hollow / piece.cells
                + " ends=" + name(piece.ends.getFirst()) + "," + name(piece.ends.getLast()) + " sides=" + shares(sides) + " surface=" + shares(piece.surface));
        for (int depth = 0; depth < EDGE; depth++) text.append(" edge").append(depth + 1).append('=').append(shares(piece.edges.get(depth)));
        return text + " middle=" + shares(piece.middle);
    }

    /** The most common names with their share in percent, rounded down. */
    private static String shares(Map<String, Integer> counts) {
        int all = counts.values().stream().mapToInt(Integer::intValue).sum();
        if (all == 0) return "none";
        return String.join(",", counts.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue(), a.getValue())).limit(NAMES)
                .map(row -> row.getKey() + "*" + 100 * row.getValue() / all).toList());
    }

    private static String name(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
