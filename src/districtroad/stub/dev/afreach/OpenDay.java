package dev.afreach;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Only the agreed names, so that RoadBirths can be compiled before Phase 1's class is here. Never use it in a run. Phase 1 owns OpenDay.
 * The return type of bindEdges is a guess.
 */
public final class OpenDay {
    private OpenDay() {}

    /** Across is the way from one side of the road to the other: (1,0), (0,1), (1,1) and (1,-1) in x and z. */
    public enum Across { X, Z, XZ, X_NEG_Z }

    /** The height of feet on the highest surface that blocks motion, and the full name of its block. */
    public record EdgeCell(int feet, String block) {}

    /** The feet cell of the first column inside the road. The cells start one step before it and end one step behind the last column inside. */
    public record EdgeRow(BlockPos first, Across across, List<EdgeCell> cells) {}

    public interface EdgeIndex {
        Optional<EdgeRow> row(BlockPos ownerFeet, BlockPos birthFeet);
    }

    public static void bindEdges(ServerLevel level, EdgeIndex index) {
        throw new UnsupportedOperationException("This is the stub of Phase 3");
    }
}
