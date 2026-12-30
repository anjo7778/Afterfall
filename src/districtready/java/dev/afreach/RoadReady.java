package dev.afreach;

import java.util.Optional;
import java.util.OptionalLong;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Waits until all land that RoadBirths reads is there, and then takes its snapshot once. Diagnostic only.
 *
 * <p>Phase 1 keeps one instance per watch and calls it on the server thread at each eligible boundary, before that boundary can admit a birth:
 * <pre>
 * roads.poll(level, ownerFeet).ifPresent(index -> OpenDay.bindEdges(level, index));
 * </pre>
 * It only looks at chunks that are there. It requests none, schedules nothing and never delays a boundary. Births before takenAt were not
 * covered and must stay unbound. Do not look them up later.
 */
public final class RoadReady {
    private record Place(ServerLevel level, BlockPos feet) {}

    private final OnceReady<RoadBirths> once = new OnceReady<>();

    /** The index in the one call that takes the snapshot, otherwise empty. A second call in the same game tick does nothing. */
    public Optional<RoadBirths> poll(ServerLevel level, BlockPos ownerFeet) {
        if (!level.getServer().isSameThread()) return Optional.empty();
        var feet = ownerFeet.immutable();
        return once.poll(level.getGameTime(), new Place(level, feet), () -> RoadBirths.ready(level, feet), () -> RoadBirths.take(level, feet));
    }

    /** WAITING, TAKEN, FAILED or OWNER_CHANGED. Only WAITING can still change. */
    public String state() {
        return once.state().name();
    }

    /** How many boundaries have asked for the chunks. */
    public int checks() {
        return once.checks();
    }

    /** The game time of the snapshot, or empty. */
    public OptionalLong takenAt() {
        return once.takenAt();
    }
}
