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

    private boolean capture(Object post, int distance, boolean quiet) {
        return sounds.putIfAbsent(post, new PaidSound(distance, quiet)) == null;
    }

    private ShotResponse consume(Object post) {
        var sound = sounds.remove(post);
        if (sound == null) return IGNORE;
        return choose(sound.quiet(), Math.min(24, sound.distance()), true, false, false);
    }

    public static void main(String[] args) {
        auditPosts();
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

    private static void auditPosts() {
        var post = new Object();
        var single = new ShotAudit();
        deliver(single, post, 0, 1, 1);
        require(single.matches(1, 1, 1, 1, 1, 1), "single shot");
        require(single.matches(1, 1, 1, 1, 10, 10), "one paid shotgun shell");
        require(!single.matches(1, 1, 1, 1, 9, 10), "missing pellet");
        require(!single.matches(1, 1, 2, 1, 10, 10), "late zombie request");
        require(!single.matches(1, 1, 1, 2, 10, 10), "late staff request");

        var bridge = new HearingCheck();
        var duplicate = new ShotAudit();
        for (int i = 0; i < 2; i++) {
            duplicate.capture(post);
            duplicate.inserted(post, bridge.capture(post, 24, false));
        }
        duplicate.enter(post, 0, 0);
        expect(LOCAL_NPC, bridge.consume(post));
        duplicate.consume(post, true);
        duplicate.observe(post, true, 1, 1);
        require(!duplicate.matches(1, 1, 1, 1, 1, 1), "duplicate hidden by putIfAbsent");

        var burst = new ShotAudit();
        record SameTick(int tick) {}
        for (int i = 0; i < 3; i++) deliver(burst, new SameTick(7), i, i + 1, i + 1);
        require(burst.matches(3, 3, 3, 3, 3, 3), "distinct equal-valued events");
        var shells = new ShotAudit();
        for (int i = 0; i < 10; i++) deliver(shells, new Object(), i, i + 1, i + 1);
        require(!shells.matches(1, 1, 10, 10, 10, 10), "pellet treated as distinct paid shot");
        var wrong = new ShotAudit();
        wrong.capture(post);
        wrong.inserted(post, true);
        wrong.enter(post, 0, 0);
        wrong.consume(new Object(), true);
        wrong.observe(post, true, 1, 1);
        require(!wrong.matches(1, 1, 1, 1, 1, 1), "unrelated sound consumed");
        var shifted = new ShotAudit();
        deliver(shifted, new Object(), 0, 2, 1);
        deliver(shifted, new Object(), 2, 2, 2);
        require(!shifted.matches(2, 2, 2, 2, 2, 2), "double then missing response");

        var quiet = new ShotAudit();
        require(quiet.matches(0, 0, 0, 0, 0, 0), "no paid rounds");
        quiet.capture(post);
        require(!quiet.matches(0, 0, 0, 0, 0, 0), "orphan capture");
        quiet.inserted(post, true);
        quiet.enter(post, 0, 0);
        quiet.consume(post, true);
        quiet.observe(post, false, 0, 0);
        require(quiet.matches(1, 0, 0, 0, 1, 1), "quiet paid round");
        quiet.enter(post, 0, 0);
        quiet.consume(post, false);
        require(!quiet.matches(1, 0, 0, 0, 1, 1), "repeated delivery");
        System.out.println("PASS capture identity, hidden duplicate, pellet count and per-post requests");
    }

    private static void deliver(ShotAudit audit, Object post, int before, int routes, int staff) {
        audit.capture(post);
        audit.inserted(post, true);
        audit.enter(post, before, before);
        audit.consume(post, true);
        audit.observe(post, true, routes, staff);
    }

    private static void require(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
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
