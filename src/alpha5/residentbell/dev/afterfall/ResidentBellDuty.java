package dev.afterfall;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/**
 * Proposal, nothing calls it yet. Answers {@link BellDuty} from Phase 4's own record, {@link ResidentGuardDuty}. It compiles only
 * together with that class, on purpose: without the real authority there is no adapter, and no made-up one takes its place.
 *
 * <p>Only reads. No goal, target, post, item or save is touched, and a yes is no permission to shoot.
 */
final class ResidentBellDuty {
    /** Phase 4's whole grant, because BellDuty compares neither the home, the role nor which bell stands at the place. Never save it. */
    record Stay(BellDuty.Duty duty, ResidentGuardDuty.Grant grant) {}

    private ResidentBellDuty() {}

    /** Once in the life of the game. */
    static void connect() {
        BellDuty.connect(ResidentBellDuty::current);
    }

    static Optional<Stay> begin(Responder resident) {
        var duty = BellDuty.begin(resident);
        if (duty.isEmpty()) return Optional.empty();
        var grant = read(resident);
        return grant == null ? Optional.empty() : Optional.of(new Stay(duty.get(), grant));
    }

    /** Ask right before every step, and keep no answer for later. */
    static BellDuty.Answer check(Stay stay) {
        var answer = BellDuty.check(stay.duty);
        if (answer != BellDuty.Answer.ON_DUTY) return answer;
        var now = read(stay.duty.resident());
        return now == null ? BellDuty.Answer.UNREADABLE : now.equals(stay.grant) ? answer : BellDuty.Answer.CHANGED;
    }

    /** Phase 4's grant names no dimension. Afterfall's staff only serves in the overworld, so nothing else is guessed. */
    private static Optional<BellDuty.Grant> current(ServerLevel level, UUID resident) {
        if (level.dimension() != Level.OVERWORLD) return Optional.empty();
        return ResidentGuardDuty.liveBell(level, resident).map(grant -> accept(level.getEntity(resident), grant));
    }

    /** Null if there is no usable grant any more. */
    private static ResidentGuardDuty.Grant read(Entity resident) {
        try {
            var grant = ResidentGuardDuty.liveBell((ServerLevel) resident.level(), resident.getUUID()).orElse(null);
            if (grant != null) accept(resident, grant);
            return grant;
        } catch (RuntimeException unclear) {
            return null;
        }
    }

    /** Throws for whatever does not fit. BellDuty makes a no of it and reports the first one. */
    static BellDuty.Grant accept(Entity entity, ResidentGuardDuty.Grant grant) {
        if (!(entity instanceof Responder resident) || resident.role != Responder.Role.POLICE && resident.role != Responder.Role.SOLDIER)
            throw new IllegalStateException("bell duty granted to somebody who is neither police nor soldier: " + entity);
        // Phase 4 has its own roles, and its own answer to which one this responder has.
        if (!resident.getUUID().equals(grant.member()) || grant.role() == null || grant.role() != CampGuard.role(resident))
            throw new IllegalStateException("bell duty granted to another member or role: " + grant);
        if (grant.id() == null || grant.home() == null || grant.founder() == null || grant.bell() == null || grant.bell().pos() == null
                || grant.bell().identity() == null) throw new IllegalStateException("incomplete bell duty: " + grant);
        return new BellDuty.Grant(grant.id(), grant.founder(), grant.member(), Level.OVERWORLD, grant.bell().pos());
    }
}
