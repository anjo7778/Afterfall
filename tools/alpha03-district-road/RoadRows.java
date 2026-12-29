package dev.afreach;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * The road rows around one owner, read once. Shapes come from RoadShape and pieces from RoadEdges, both with unchanged rules, and before
 * RoadEdges shortens its list for the log. Diagnostic only: it admits, refuses and changes nothing.
 *
 * <p>A lookup never searches. It reads the one row of the birth again, at most 18 columns, and says nothing if that row has changed.
 * Plain Java, so RoadRowsCheck.java can test it without the game.
 */
final class RoadRows {
    /** The first column of the row inside the road, its way as in RoadShape.WAYS, and the columns from step -1 to the width, both included. */
    record Row(int x, int feet, int z, int way, List<RoadShape.Column> cells) {}

    private final RoadShape road = new RoadShape();
    private final Set<RoadShape.Run> rows = new HashSet<>();
    private final int[][] used;
    private final RoadShape.Land land;
    private final int atX;
    private final int atZ;

    private RoadRows(RoadShape.Land land, int atX, int atZ) {
        this.land = land;
        this.atX = atX;
        this.atZ = atZ;
        used = new int[road.columns.length][road.columns.length];
    }

    /** Empty if any column is not loaded. Both lands must only look at what is there. */
    static Optional<RoadRows> read(RoadShape.Land land, ResidentStreet.Land cities, int atX, int atY, int atZ) {
        var found = new RoadRows(land, atX, atZ);
        var columns = found.road.columns;
        for (int x = 0; x < columns.length; x++) {
            for (int z = 0; z < columns.length; z++) {
                columns[x][z] = land.column(atX + x - RoadShape.REACH, atZ + z - RoadShape.REACH);
                if (columns[x][z] == null) return Optional.empty();
            }
        }
        var edges = new RoadEdges(found.road);
        edges.explain(cities, atX, atY, atZ);
        edges.rows.forEach((row, piece) -> {
            for (int step = 0; step < row.steps(); step++) found.used[along(row, step, 0)][along(row, step, 1)]++;
            if (piece.guess() == RoadEdges.Guess.ROAD) found.rows.add(row);
        });
        return Optional.of(found);
    }

    /** The row of the road on which these feet stand, or empty. */
    Optional<Row> at(int x, int y, int z) {
        int inX = x - atX + RoadShape.REACH;
        int inZ = z - atZ + RoadShape.REACH;
        if (!RoadShape.inside(inX, inZ) || road.columns[inX][inZ].feet() != y) return Optional.empty();
        var shape = road.shape(inX, inZ);
        // Exactly one row of any piece may hold this column, and it must be the one that made it a road.
        if (shape.kind() != RoadShape.Kind.ROAD || !rows.contains(shape.across()) || used[inX][inZ] != 1) return Optional.empty();
        var row = shape.across();
        boolean slant = row.way() >= 2;
        if (row.steps() < (slant ? 4 : 5) || row.steps() > (slant ? 11 : 16)) return Optional.empty();
        var cells = new ArrayList<RoadShape.Column>();
        for (int step = -1; step <= row.steps(); step++) {
            int cellX = along(row, step, 0);
            int cellZ = along(row, step, 1);
            if (!RoadShape.inside(cellX, cellZ)) return Optional.empty(); // The true side was never seen.
            var seen = road.columns[cellX][cellZ];
            if (!seen.equals(land.column(atX + cellX - RoadShape.REACH, atZ + cellZ - RoadShape.REACH))) return Optional.empty();
            cells.add(seen);
        }
        return Optional.of(new Row(atX + row.x() - RoadShape.REACH, cells.get(1).feet(), atZ + row.z() - RoadShape.REACH, row.way(), List.copyOf(cells)));
    }

    private static int along(RoadShape.Run row, int step, int axis) {
        return (axis == 0 ? row.x() : row.z()) + step * RoadShape.WAYS[row.way()][axis];
    }
}
