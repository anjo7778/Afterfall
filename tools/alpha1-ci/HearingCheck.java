package dev.afterfall;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import static dev.afterfall.ShotResponse.*;

/** Synthetic server posts, before search throttling. No gun, projectile or game runtime. */
final class HearingCheck {
    // The trial uses one identity key per paid post, never a shooter, tick or pellet.
    private record PaidSound(int distance, boolean quiet) {}
    private final Map<Object, PaidSound> sounds = Collections.synchronizedMap(new WeakHashMap<>());

    private void capture(Object post, int distance, boolean quiet) {
        sounds.putIfAbsent(post, new PaidSound(distance, quiet));
    }

    private ShotResponse consume(Object post) {
        var sound = sounds.remove(post);
        if (sound == null) return IGNORE;
        return choose(sound.quiet(), Math.min(24, sound.distance()), true, false, false);
    }

    public static void main(String[] args) {
        for (boolean external : new boolean[]{false, true}) {
            expect(NATIVE_PLAYER, choose(false, 24, true, external, true));
            expect(external ? EXTERNAL : LOCAL_NPC, choose(false, 24, true, external, false));
            for (boolean player : new boolean[]{false, true}) {
                expect(IGNORE, choose(true, 24, true, external, player));
                expect(IGNORE, choose(false, 24, false, external, player));
                expect(IGNORE, choose(false, 0, true, external, player));
                expect(IGNORE, choose(false, -1, true, external, player));
            }
        }

        var bridge = new HearingCheck();
        Object first = new Object(), quiet = new Object(), last = new Object();
        bridge.capture(first, 24, false);
        bridge.capture(quiet, 24, true);
        bridge.capture(quiet, 24, false); // A late attachment change must not unmute this post.
        bridge.capture(last, 24, false);
        expect(IGNORE, bridge.consume(new Object())); // No matching paid post.
        expect(LOCAL_NPC, bridge.consume(first));
        for (int pellet = 0; pellet < 8; pellet++) expect(IGNORE, bridge.consume(first));
        expect(IGNORE, bridge.consume(quiet));
        expect(LOCAL_NPC, bridge.consume(last));

        burst(3, false, 0, 3, 3); // full
        burst(1, false, 0, 3, 1); // empty during burst
        burst(3, false, 2, 3, 2); // middle cycle canceled
        burst(3, false, 7, 3, 0); // all cycles canceled
        burst(3, true, 0, 3, 0);  // trigger canceled
        burst(3, false, 0, 1, 1); // interrupted after the first round
        burst(0, false, 0, 3, 0); // no ammo
        System.out.println("PASS ownership, disabled, quiet, range, post identity, pellets and seven burst traces");
    }

    private static void burst(int ammo, boolean canceled, int skipMask, int cycles, int expected) {
        var bridge = new HearingCheck();
        int responses = 0;
        for (int i = 0; i < 3; i++) {
            Object post = new Object();
            if (!canceled && i < cycles && (skipMask & (1 << i)) == 0 && ammo > 0) {
                ammo--;
                bridge.capture(post, 24, false);
            }
            if (bridge.consume(post) == LOCAL_NPC) responses++;
            expect(IGNORE, bridge.consume(post));
        }
        if (responses != expected) throw new AssertionError("wrong burst response count: " + responses);
    }

    private static void expect(ShotResponse expected, ShotResponse actual) {
        if (actual != expected) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
