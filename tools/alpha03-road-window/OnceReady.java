package dev.afreach;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** Asks at most once per game tick whether something is ready, and takes it at most once ever. Plain Java, for OnceReadyCheck.java. */
final class OnceReady<T> {
    /** All but WAITING are final. FAILED: it was ready, but taking it threw or gave nothing. */
    enum State { WAITING, TAKEN, FAILED, OWNER_CHANGED }

    private State state = State.WAITING;
    private Object owner;
    private long last;
    private long takenAt;
    private int checks;

    /** The value in the one call that takes it, otherwise empty. The first owner is kept, and any other one ends the waiting. */
    Optional<T> poll(long now, Object here, BooleanSupplier ready, Supplier<Optional<T>> take) {
        if (state != State.WAITING) return Optional.empty();
        if (owner == null) {
            owner = here;
        } else if (!owner.equals(here)) {
            state = State.OWNER_CHANGED;
            return Optional.empty();
        } else if (now <= last) {
            return Optional.empty();
        }
        last = now;
        checks++;
        if (!ready.getAsBoolean()) return Optional.empty();
        state = State.FAILED; // Set first, so that an exception cannot lead to a second try.
        var found = take.get();
        if (found.isPresent()) {
            state = State.TAKEN;
            takenAt = now;
        }
        return found;
    }

    State state() {
        return state;
    }

    int checks() {
        return checks;
    }

    OptionalLong takenAt() {
        return state == State.TAKEN ? OptionalLong.of(takenAt) : OptionalLong.empty();
    }
}
