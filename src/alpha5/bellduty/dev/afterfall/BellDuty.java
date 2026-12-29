package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/**
 * Proposal, only compiled with its own check. Phase 5 asks here whether a resident may stand guard at a bell right now. Who may grant
 * and revoke that is decided by the settlement code, which connects itself as the {@link Authority}.
 *
 * <p>Every answer is read again, and nothing is saved or changed. So a revoked grant counts from the next question on, and whatever is
 * unclear means no. A yes only allows duty. It is no permission to shoot, to take or give an item, or to load a chunk. Server thread only.
 */
final class BellDuty {
    /** As for Afterfall's own staff. */
    private static final double RANGE = 16;

    /** Everything except ON_DUTY means no. The rest only helps to find out why. */
    enum Answer { ON_DUTY, SWITCHED_OFF, NOT_HERE, NOT_CONNECTED, UNREADABLE, NOT_GRANTED, NO_BELL, CHANGED }

    /** @param id new for every grant and never used again, so that a grant given anew is not taken for the revoked one */
    record Grant(UUID id, UUID founder, UUID resident, ResourceKey<Level> dimension, BlockPos bell) {
        Grant {
            // A mutable position could change behind the comparison.
            if (bell != null) bell = bell.immutable();
        }

        private boolean complete() {
            return id != null && founder != null && resident != null && dimension != null && bell != null;
        }
    }

    interface Authority {
        /**
         * The grant that the present founder has given this resident and not revoked, or empty. Has to be the state of now and not a
         * copy, also after a crash or an older save. May neither load a chunk nor change anything.
         */
        Optional<Grant> current(ServerLevel level, UUID resident);
    }

    /** One stay of this very resident object. After an unload another object comes back, and duty has to begin again. Never save it. */
    record Duty(Mob resident, Grant grant) {}

    record Look(Answer answer, Grant grant) {}

    private static Authority authority;
    private static boolean told;

    private BellDuty() {}

    /** Once in the life of the game. A second one would leave open whose word counts. */
    static void connect(Authority source) {
        if (source == null || authority != null) throw new IllegalStateException("AF5 bell duty: one authority, not " + authority + " and " + source);
        authority = source;
    }

    static Optional<Duty> begin(Mob resident) {
        var now = look(resident);
        return now.answer == Answer.ON_DUTY ? Optional.of(new Duty(resident, now.grant)) : Optional.empty();
    }

    /** Ask right before every step, and keep no answer for later. */
    static Answer check(Duty duty) {
        var now = look(duty.resident);
        return now.answer != Answer.ON_DUTY || now.grant.equals(duty.grant) ? now.answer : Answer.CHANGED;
    }

    static Look look(Mob resident) {
        if (!AfterfallConfig.ALPHA5_LOGISTICS.get() || !(resident.level() instanceof ServerLevel level) || !level.getServer().isSameThread())
            return no(Answer.SWITCHED_OFF);
        // Compared by object. The one from before an unload still has its old place and data.
        if (!resident.isAlive() || level.getEntity(resident.getUUID()) != resident || resident.isBaby() || resident.isSleeping()
                || resident.isNoAi() || Infection.offDuty(resident)) return no(Answer.NOT_HERE);
        if (authority == null) return no(Answer.NOT_CONNECTED);
        Optional<Grant> found;
        try {
            found = authority.current(level, resident.getUUID());
        } catch (RuntimeException failure) {
            // Asked often, so only the first one is reported.
            if (!told) LogUtils.getLogger().error("AF5 bell duty: the authority failed, nobody is on duty", failure);
            told = true;
            return no(Answer.UNREADABLE);
        }
        if (found == null) return no(Answer.UNREADABLE);
        if (found.isEmpty()) return no(Answer.NOT_GRANTED);
        var grant = found.get();
        if (!grant.complete() || !grant.resident.equals(resident.getUUID())) return no(Answer.UNREADABLE);
        if (level.dimension() != grant.dimension || !grant.bell.closerToCenterThan(resident.position(), RANGE)
                || !level.hasChunkAt(grant.bell) || !level.getBlockState(grant.bell).is(Blocks.BELL)) return no(Answer.NO_BELL);
        return new Look(Answer.ON_DUTY, grant);
    }

    private static Look no(Answer answer) {
        return new Look(answer, null);
    }
}
