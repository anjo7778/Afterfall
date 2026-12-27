package dev.afterfall;

/** Owner of the zombie response to a confirmed, audible TaCZ round in the trial. */
enum ShotResponse {
    IGNORE, NATIVE_PLAYER, EXTERNAL, LOCAL_NPC;

    static ShotResponse choose(boolean suppressed, int distance, boolean nativeAnger,
                               boolean externalHearing, boolean playerShot) {
        // Disabling native mob reactions must not silently switch on another listener.
        if (!nativeAnger || suppressed || distance <= 0) return IGNORE;
        // TaCZ already handled real players at GunFireEvent. Never infer a miss from a route count.
        if (playerShot) return NATIVE_PLAYER;
        return externalHearing ? EXTERNAL : LOCAL_NPC;
    }
}
