package dev.afterfall;

import java.util.Optional;

/** Proposal, nothing calls it. Joins BellGuardGoal to Phase 4's real grant. Of its own so that BellGuardGoal can be checked without it. */
final class ResidentBellGuard {
    private ResidentBellGuard() {}

    /** Needs ResidentBellDuty.connect before. A grant suspended while the founder is away goes on with it, a new one has to begin again. */
    static Optional<BellGuardGoal> begin(Responder guard) {
        return ResidentBellDuty.begin(guard).flatMap(stay -> BellGuardGoal.begin(guard, stay.duty().grant().bell(),
                () -> ResidentBellDuty.check(stay) == BellDuty.Answer.ON_DUTY));
    }
}
