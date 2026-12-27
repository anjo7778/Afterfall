package dev.afterfall;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

/** Exists only between creation of the world spawn and the end of the initial arrival. Never reconstructed on load. */
final class StartingParty {
    static final int ASK = -1;
    static final int LIMIT = 4;
    static final int ATTEMPTS = 10;
    static final int CHOICE_TICKS = 2400;
    record Friend(int slot, UUID id) {}

    private UUID owner;
    private int remaining;
    private int requested = ASK;
    private final List<Friend> pending = new ArrayList<>();
    private boolean trying;

    boolean begin(UUID player, int preference) {
        if (owner != null) return false;
        owner = player;
        remaining = CHOICE_TICKS;
        if (preference != ASK) choose(player, preference);
        return true;
    }

    boolean choose(UUID player, int count) {
        if (owner == null || !owner.equals(player) || requested != ASK || remaining <= 0
                || count < 0 || count > LIMIT) return false;
        requested = count;
        remaining = count == 0 ? 0 : ATTEMPTS * 20;
        for (int i = 0; i < count; i++) pending.add(new Friend(i, UUID.randomUUID()));
        return true;
    }

    boolean choosing() { return requested == ASK && remaining > 0; }
    boolean active() { return remaining > 0; }
    int missing() { return pending.size(); }

    void stop() { remaining = 0; }

    void tick(UUID player, boolean nearAndAlive, Predicate<Friend> spawn) {
        if (!active() || trying) return;
        if (!owner.equals(player) || !nearAndAlive) {
            stop();
            return;
        }
        boolean attempt = !choosing() && remaining % 20 == 0;
        remaining--;
        if (!attempt) return;
        trying = true;
        try {
            var iterator = pending.iterator();
            while (active() && iterator.hasNext()) {
                if (spawn.test(iterator.next())) iterator.remove();
            }
            if (pending.isEmpty()) stop();
        } finally {
            trying = false;
        }
    }
}
