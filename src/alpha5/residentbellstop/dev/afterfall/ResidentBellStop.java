package dev.afterfall;

/**
 * Proposal, only called by its own probe. Takes the bell guard out of a resident at once. By itself it notices a revocation up to two
 * ticks later, and then stops the navigation, which would also end a way that a squad order has started in the meantime.
 */
final class ResidentBellStop {
    private ResidentBellStop() {}

    /**
     * On the server thread right after a revocation and before the next order, never from within a goal. Calling it again or too late is
     * harmless: a goal that no longer runs does not touch the navigation.
     */
    static void end(Responder resident) {
        for (var old : resident.goalSelector.getAvailableGoals()) if (old.getGoal() instanceof BellGuardGoal) old.stop();
        resident.goalSelector.removeAllGoals(goal -> goal instanceof BellGuardGoal);
    }
}
