package dev.afreach;

import java.util.Optional;
import java.util.OptionalLong;

/** Checks OnceReady with counted calls. Plain Java, no Minecraft. */
final class OnceReadyCheck {
    private static int checks;
    private int asked;
    private int taken;
    private boolean ready;
    private final OnceReady<String> once = new OnceReady<>();

    private OnceReadyCheck() {}

    private Optional<String> poll(long now, String owner, String value) {
        return once.poll(now, owner, () -> {
            asked++;
            return ready;
        }, () -> {
            taken++;
            if (value.equals("throw")) throw new IllegalStateException("wanted");
            return value.isEmpty() ? Optional.empty() : Optional.of(value);
        });
    }

    private void is(String name, String state, int wantedAsked, int wantedTaken) {
        same(name + ", state", once.state().name(), state);
        same(name + ", asked", asked, wantedAsked);
        same(name + ", taken", taken, wantedTaken);
    }

    public static void main(String[] args) {
        var late = new OnceReadyCheck();
        same("not ready", late.poll(0, "here", "index"), Optional.empty());
        same("same tick", late.poll(0, "here", "index"), Optional.empty());
        late.is("not ready", "WAITING", 1, 0);
        same("no time before", late.once.takenAt(), OptionalLong.empty());
        late.ready = true;
        same("ready later in the same tick", late.poll(0, "here", "index"), Optional.empty());
        same("next boundary", late.poll(20, "here", "index"), Optional.of("index"));
        same("only once", late.poll(40, "here", "index"), Optional.empty());
        same("after a move", late.poll(60, "there", "index"), Optional.empty());
        late.is("taken", "TAKEN", 2, 1);
        same("time", late.once.takenAt(), OptionalLong.of(20));
        same("boundaries", late.once.checks(), 2);

        var moved = new OnceReadyCheck();
        moved.poll(1, "here", "index");
        moved.ready = true;
        same("moved while waiting", moved.poll(2, "there", "index"), Optional.empty());
        same("moved back", moved.poll(3, "here", "index"), Optional.empty());
        moved.is("moved", "OWNER_CHANGED", 1, 0);

        var nothing = new OnceReadyCheck();
        nothing.ready = true;
        same("nothing found", nothing.poll(1, "here", ""), Optional.empty());
        same("no second try", nothing.poll(2, "here", "index"), Optional.empty());
        nothing.is("nothing found", "FAILED", 1, 1);

        var broken = new OnceReadyCheck();
        broken.ready = true;
        boolean thrown = false;
        try {
            broken.poll(1, "here", "throw");
        } catch (IllegalStateException wanted) {
            thrown = true;
        }
        same("the fault is not hidden", thrown, true);
        same("no second try", broken.poll(2, "here", "index"), Optional.empty());
        broken.is("broken", "FAILED", 1, 1);
        System.out.println("ONCE READY CHECK: PASSED, " + checks + " checks");
    }

    private static void same(String name, Object found, Object wanted) {
        checks++;
        if (!wanted.equals(found)) throw new AssertionError(name + ": found " + found + ", wanted " + wanted);
    }
}
