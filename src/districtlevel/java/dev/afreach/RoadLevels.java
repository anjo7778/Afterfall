package dev.afreach;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * On which road, at any height, does a birth stand? Diagnostic only and never a gate. The strict answer stays with RoadBirths.
 *
 * <p>RoadRows follows only roads within two blocks of the height it is given. That is the only place where the owner's height counts. So the
 * unchanged RoadRows is asked once for each band of heights in which the ring has road-shaped columns, all from one reading of the land.
 * Ring, ZCT structure, shape, piece, width, sides and freshness are checked as before. Plain Java, for RoadLevelsCheck.java.
 */
final class RoadLevels {
    /** RoadRows accepts this much above and below the height it is given. */
    private static final int BAND = 2;

    /** ROAD: a full row. NO_ROW: road-shaped, but another ZCT structure, a courtyard, a short piece, off the ring, changed or unloaded. */
    enum Why { OUTSIDE, BELOW_TOP, ABOVE_TOP, LAND, ROOF, SMALL, UNSURE, NARROW, WIDE, NO_ROW, ROAD }

    /** rise: the birth above the owner. gap: the highest surface above the birth, 0 if it stands on it. block: that surface. */
    record Answer(Why why, int rise, int gap, String block, Optional<RoadRows.Row> row) {}

    /** Gives what was read until all bands are done, and the live land afterwards, so that RoadRows still notices changes. */
    private static final class Kept implements RoadShape.Land {
        private final RoadShape road;
        private final RoadShape.Land live;
        private final int atX;
        private final int atZ;
        private boolean reading = true;

        Kept(RoadShape road, RoadShape.Land live, int atX, int atZ) {
            this.road = road;
            this.live = live;
            this.atX = atX;
            this.atZ = atZ;
        }

        @Override
        public RoadShape.Column column(int x, int z) {
            return reading ? road.columns[x - atX + RoadShape.REACH][z - atZ + RoadShape.REACH] : live.column(x, z);
        }
    }

    private final RoadShape road = new RoadShape();
    private final List<RoadRows> bands = new ArrayList<>();
    private final int atX;
    private final int atY;
    private final int atZ;

    private RoadLevels(int atX, int atY, int atZ) {
        this.atX = atX;
        this.atY = atY;
        this.atZ = atZ;
    }

    /** Reads every column once. Empty if one is not loaded. */
    static Optional<RoadLevels> read(RoadShape.Land land, ResidentStreet.Land cities, int atX, int atY, int atZ) {
        var found = new RoadLevels(atX, atY, atZ);
        var columns = found.road.columns;
        for (int x = 0; x < columns.length; x++) {
            for (int z = 0; z < columns.length; z++) {
                columns[x][z] = land.column(atX + x - RoadShape.REACH, atZ + z - RoadShape.REACH);
                if (columns[x][z] == null) return Optional.empty();
            }
        }
        var kept = new Kept(found.road, land, atX, atZ);
        for (int height : found.heights()) RoadRows.read(kept, cities, atX, height, atZ).ifPresent(found.bands::add);
        kept.reading = false;
        return Optional.of(found);
    }

    /** The owner's height first, then as few others as cover every road-shaped column in the ring. */
    private List<Integer> heights() {
        var open = new TreeSet<Integer>();
        for (int dx = -ResidentStreet.OUTER; dx <= ResidentStreet.OUTER; dx++) {
            for (int dz = -ResidentStreet.OUTER; dz <= ResidentStreet.OUTER; dz++) {
                int square = dx * dx + dz * dz;
                if (square < ResidentStreet.INNER * ResidentStreet.INNER || square > ResidentStreet.OUTER * ResidentStreet.OUTER) continue;
                int feet = road.columns[dx + RoadShape.REACH][dz + RoadShape.REACH].feet();
                if (Math.abs(feet - atY) <= BAND || open.contains(feet)) continue;
                if (road.shape(dx + RoadShape.REACH, dz + RoadShape.REACH).kind() == RoadShape.Kind.ROAD) open.add(feet);
            }
        }
        var heights = new ArrayList<>(List.of(atY));
        while (!open.isEmpty()) {
            int height = open.first() + BAND;
            heights.add(height);
            open.headSet(height + BAND, true).clear();
        }
        return heights;
    }

    int bands() {
        return bands.size();
    }

    Answer at(int x, int y, int z) {
        int inX = x - atX + RoadShape.REACH;
        int inZ = z - atZ + RoadShape.REACH;
        if (!RoadShape.inside(inX, inZ)) return new Answer(Why.OUTSIDE, y - atY, 0, "none", Optional.empty());
        var column = road.columns[inX][inZ];
        int gap = column.feet() - y;
        var why = gap > 0 ? Why.BELOW_TOP : gap < 0 ? Why.ABOVE_TOP : switch (road.shape(inX, inZ).kind()) {
            case LAND -> Why.LAND;
            case ROOF -> Why.ROOF;
            case SMALL -> Why.SMALL;
            case UNSURE -> Why.UNSURE;
            case NARROW -> Why.NARROW;
            case WIDE -> Why.WIDE;
            case ROAD -> Why.NO_ROW;
        };
        Optional<RoadRows.Row> row = Optional.empty();
        if (why == Why.NO_ROW) {
            for (var band : bands) {
                row = band.at(x, y, z);
                if (row.isPresent()) {
                    why = Why.ROAD;
                    break;
                }
            }
        }
        return new Answer(why, y - atY, gap, column.block(), row);
    }
}
