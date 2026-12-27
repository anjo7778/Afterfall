package dev.afterfall;

import java.util.Collection;
import java.util.EnumSet;

/** Decides what may happen to one recorded transfer after a restart. No Minecraft types. */
enum Settlement {
    /** Every side is in the save. Forget the record. */
    RETIRE,
    /** Nothing to do now. Keep the record in case the save brings a departed side back. */
    WAIT,
    /** Finish the sides that missed the transfer. */
    REPLAY,
    /** Move nothing and close the unsettled sides. */
    HOLD;

    /** What the loaded world and the log say about one side of a transfer. */
    enum Side {
        /** Loaded, with the transfer included. */
        CURRENT,
        /** Loaded without the transfer. Its slots still hold the recorded stock. */
        LAGGING,
        /** Loaded without the transfer. Its slots hold something else. */
        CHANGED,
        /** Not loaded, or a soldier that disappeared without a recorded death. */
        AWAY,
        /** Recorded as dead or broken after the transfer. The save may still hold an older copy. */
        LEFT,
        /** Recorded as dead or broken after the transfer, and the save is known to include that. */
        ERASED,
        /** Recorded as dead or broken before the transfer reached it, so its older stock left with it. */
        LOST,
        /** A barrel absent from its loaded chunk with no record of how it left. */
        UNKNOWN;

        /** The transfer reached this side, so its stock is accounted for. */
        boolean settled() {
            return this == CURRENT || this == LEFT || this == ERASED;
        }

        /** Needs a person to look at it. An unloaded side is routine. */
        boolean suspicious() {
            return this == CHANGED || this == LOST || this == UNKNOWN;
        }
    }

    /** @param behind an unsettled side already waits on an earlier transfer */
    static Settlement of(Collection<Side> sides, boolean behind) {
        var open = EnumSet.noneOf(Side.class);
        for (var side : sides) if (!side.settled()) open.add(side);
        if (open.isEmpty()) return sides.contains(Side.LEFT) ? WAIT : RETIRE;
        return !behind && open.equals(EnumSet.of(Side.LAGGING)) ? REPLAY : HOLD;
    }

    /**
     * Whether an operator may forget the record. An unloaded side has to be loaded and inspected first. A side that
     * only waits behind an earlier transfer can still be finished, so it is not given up.
     */
    static boolean clearable(Collection<Side> sides) {
        return !sides.contains(Side.AWAY)
                && (sides.stream().allMatch(Side::settled) || sides.stream().anyMatch(Side::suspicious));
    }
}
