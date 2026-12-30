package dev.afreach;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Counts on what kind of surface births stand, with roads at any height. Numbers only. Diagnostic, never a gate, and no pass of any strict
 * check: it knows nothing of the ring at the birth, of the height rule or of any time.
 *
 * <p>It uses the snapshot and the structure cache of the strict index. The rules are those of RoadLevels, without its own reading.
 * A count reads at most the one row of the birth again. Plain Java.
 */
final class RoadHeights {
    /** RoadEdges accepts this much above and below the height it is given. */
    private static final int BAND = 2;

    /**
     * INDEX_ROW: the strict index has a row there. OTHER_HEIGHT_ROW: only the same rules at another height have one. NO_ROW: road-shaped, but
     * another structure, a courtyard, a short piece, off the ring, changed or unloaded. The others are the first reason against a road.
     */
    private enum Kind { INDEX_ROW, OTHER_HEIGHT_ROW, NO_ROW, WIDE, NARROW, UNSURE, SMALL, ROOF, LAND, BELOW_TOP, ABOVE_TOP, OUTSIDE, NOT_ASKED }

    private final RoadRows strict;
    private final List<RoadRows> others = new ArrayList<>();
    private final int atX;
    private final int atZ;
    private final int[] counts = new int[Kind.values().length];

    RoadHeights(RoadRows strict, ResidentStreet.Land cities, int atX, int atY, int atZ) {
        this.strict = strict;
        this.atX = atX;
        this.atZ = atZ;
        for (int height : heights(atY)) others.add(strict.atHeight(cities, height));
    }

    /** As few heights as cover every road-shaped column in the ring that the owner's height leaves out. */
    private List<Integer> heights(int atY) {
        var open = new TreeSet<Integer>();
        for (int dx = -ResidentStreet.OUTER; dx <= ResidentStreet.OUTER; dx++) {
            for (int dz = -ResidentStreet.OUTER; dz <= ResidentStreet.OUTER; dz++) {
                int square = dx * dx + dz * dz;
                if (square < ResidentStreet.INNER * ResidentStreet.INNER || square > ResidentStreet.OUTER * ResidentStreet.OUTER) continue;
                int x = dx + RoadShape.REACH;
                int z = dz + RoadShape.REACH;
                int feet = strict.road.columns[x][z].feet();
                if (Math.abs(feet - atY) <= BAND || open.contains(feet)) continue;
                if (strict.road.shape(x, z).kind() == RoadShape.Kind.ROAD) open.add(feet);
            }
        }
        var heights = new ArrayList<Integer>();
        while (!open.isEmpty()) {
            int height = open.first() + BAND;
            heights.add(height);
            open.headSet(height + BAND, true).clear();
        }
        return heights;
    }

    void count(int x, int y, int z) {
        counts[kind(x, y, z).ordinal()]++;
    }

    /** A birth that could not be asked about. */
    void skip() {
        counts[Kind.NOT_ASKED.ordinal()]++;
    }

    String counts() {
        int births = 0;
        var text = new StringBuilder();
        for (var kind : Kind.values()) {
            births += counts[kind.ordinal()];
            text.append(' ').append(kind.name().toLowerCase(Locale.ROOT)).append('=').append(counts[kind.ordinal()]);
        }
        return "diagnostic_heights births=" + births + text;
    }

    private Kind kind(int x, int y, int z) {
        int inX = x - atX + RoadShape.REACH;
        int inZ = z - atZ + RoadShape.REACH;
        if (!RoadShape.inside(inX, inZ)) return Kind.OUTSIDE;
        int feet = strict.road.columns[inX][inZ].feet();
        if (y != feet) return y < feet ? Kind.BELOW_TOP : Kind.ABOVE_TOP;
        return switch (strict.road.shape(inX, inZ).kind()) {
            case LAND -> Kind.LAND;
            case ROOF -> Kind.ROOF;
            case SMALL -> Kind.SMALL;
            case UNSURE -> Kind.UNSURE;
            case NARROW -> Kind.NARROW;
            case WIDE -> Kind.WIDE;
            case ROAD -> {
                if (strict.at(x, y, z).isPresent()) yield Kind.INDEX_ROW;
                for (var other : others) if (other.at(x, y, z).isPresent()) yield Kind.OTHER_HEIGHT_ROW;
                yield Kind.NO_ROW;
            }
        };
    }
}
