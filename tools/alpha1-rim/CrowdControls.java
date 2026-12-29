package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Compare paired real pushes on the same actors with the trial off and on before starting the group. */
final class CrowdControls {
    private enum Case { EDGE, REVERSED, MIRROR, FLAT, STEP, AIR, OTHER, HIT }
    private record Motion(Vec3 receiver, Vec3 peer, int changes) {}
    private CrowdControls() {}

    static void run(GameTestHelper h, BlockPos deck) {
        h.assertTrue(!CrowdEdge.enabled, "guard must default off");
        for (var trial : Case.values()) compare(h, deck, trial);
        CrowdEdge.limited = 0;
        CrowdEdge.enabled = true;
        LogUtils.getLogger().info("AF_RIM CONTROLS cases=8 edge=3 unchanged=5");
    }

    private static void compare(GameTestHelper h, BlockPos deck, Case trial) {
        var level = h.getLevel();
        var actor = EntityType.ZOMBIE.create(level);
        Entity peer = trial == Case.OTHER ? EntityType.VILLAGER.create(level) : EntityType.ZOMBIE.create(level);
        int direction = trial == Case.MIRROR ? -1 : 1;
        // Reproduce the measured tick 99 support margin, incoming velocity and overlapping peer.
        double x = switch (trial) {
            case FLAT -> 4.5;
            case MIRROR -> 14 - 0.272988;
            case AIR -> 9.85;
            default -> 9 + 0.272988;
        };
        double z = 6.887390;
        actor.moveTo(deck.getX() + x, deck.getY() + 1, deck.getZ() + z, 0, 0);
        peer.moveTo(actor.getX() - direction * 0.57405, actor.getY(), actor.getZ() - 0.57424, 0, 0);
        var step = deck.offset(9, -1, 6);
        if (trial == Case.STEP) level.setBlockAndUpdate(step, Blocks.STONE.defaultBlockState());
        try {
            h.assertTrue(level.addFreshEntity(actor) && level.addFreshEntity(peer)
                    && actor.getBoundingBox().intersects(peer.getBoundingBox()), "setup " + trial);
            var before = new Vec3(direction * 0.024554, -0.0784, 0);
            var off = measure(actor, peer, trial, before, false);
            var on = measure(actor, peer, trial, before, true);
            LogUtils.getLogger().info("AF_RIM CONTROL case={} offX={} onX={} offZ={} onZ={} limited={}",
                    trial, off.receiver.x, on.receiver.x, off.receiver.z, on.receiver.z, on.changes);
            h.assertTrue(off.changes == 0 && off.peer.equals(on.peer) && off.receiver.y == on.receiver.y
                    && off.receiver.z == on.receiver.z, "other motion changed " + trial);
            if (trial == Case.HIT) {
                h.assertTrue(off.receiver.x > 0.3 && off.receiver.y > 0, "combat knockback absent");
            } else {
                h.assertTrue((off.receiver.x - before.x) * direction > 0.03 && off.receiver.z > 0.03
                        && off.peer.x * direction < -0.03, "missing real bilateral contact " + trial);
            }
            if (trial == Case.EDGE || trial == Case.REVERSED || trial == Case.MIRROR) {
                h.assertTrue(on.changes == 1 && on.receiver.x == before.x, "new outward impulse survived " + trial);
                double margin = actor.getBbWidth() / 2 - 0.272988;
                h.assertTrue(off.receiver.x * direction > margin && on.receiver.x * direction < margin,
                        "wrong immediate support boundary " + trial);
            } else {
                h.assertTrue(on.changes == 0 && on.receiver.equals(off.receiver), "side effect " + trial);
            }
        } finally {
            CrowdEdge.enabled = false;
            actor.discard();
            peer.discard();
            if (trial == Case.STEP) level.setBlockAndUpdate(step, Blocks.AIR.defaultBlockState());
        }
    }

    private static Motion measure(Zombie actor, Entity peer, Case trial, Vec3 incoming, boolean enabled) {
        actor.setOnGround(trial != Case.AIR);
        peer.setOnGround(trial != Case.AIR);
        actor.setDeltaMovement(incoming);
        peer.setDeltaMovement(Vec3.ZERO);
        CrowdEdge.limited = 0;
        CrowdEdge.enabled = enabled;
        if (trial == Case.HIT) actor.knockback(0.4, -1, 0);
        else if (trial == Case.REVERSED) peer.push(actor);
        else actor.push(peer);
        return new Motion(actor.getDeltaMovement(), peer.getDeltaMovement(), CrowdEdge.limited);
    }
}
