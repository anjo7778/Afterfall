package dev.afterfall;

import static dev.afterfall.ReclamationTanks.Stage.*;

/** Dedicated residual receiver. Reclaimed storage stays available throughout. */
final class ResidualLimit {
    static final boolean ENABLED = "true".equals(System.getenv("AF_RESIDUAL_LIMIT"));

    static void audit(ReclamationTanks unit, int batches, int released) {
        unit.stock(0, 1, RECLAIMED, 252 * batches);
        unit.stock(0, 2, RESIDUAL, 8000 - released);
        unit.stock(0, 3, RESIDUAL, 28 * batches + released);
    }
}
