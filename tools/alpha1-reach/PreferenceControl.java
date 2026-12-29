package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;

/** Reuse the previously measured topology. No active player, attempts beyond the cap or client state. */
final class PreferenceControl {
    static void run(GameTestHelper h, BlockPos zero, BlockPos target, BlockPos street, BlockPos stair, BlockPos roof) {
        var world = h.getLevel();
        String flag = "afterfall.preferReachableDaylight";
        h.assertTrue(System.getProperty(flag) == null && DaylightChoice.forObserver(target) == null,
                "preference must default off");
        var prefill = new ArrayList<Zombie>();
        try {
            System.setProperty(flag, "true");
            for (int i = 0; i < 5; i++) {
                var z = ReachControls.candidate(h, zero.offset(2 + i, 1, 2));
                h.assertTrue(world.addFreshEntity(z), "missing control");
                prefill.add(z);
            }
            check(h, target, roof, street, false, false);
            check(h, target, roof, stair, false, false);
            check(h, target, roof, street, true, false);
            check(h, target, roof, roof.west(), false, true);
            var first = ReachControls.candidate(h, stair);
            var live = DaylightChoice.forObserver(target);
            h.assertTrue(live.consider(world, first) && !first.isAddedToLevel(), "reachable first choice");
            var observer = new AABB(target);
            var last = ReachControls.candidate(h, street);
            try {
                h.assertTrue(world.addFreshEntity(last) && !live.finish(new DaylightAdmission(world, observer))
                        && !first.isAddedToLevel(), "late population cap");
            } finally {
                last.discard();
            }
        } finally {
            System.clearProperty(flag);
            prefill.forEach(Zombie::discard);
        }
        h.assertTrue(DaylightChoice.forObserver(target) == null, "preference leaked");
        LogUtils.getLogger().info("AF_PREFER PASS defaultOff=true street=true stairs=true veto=true fallback=true lateCap=true");
        h.succeed();
    }

    private static void check(GameTestHelper h, BlockPos target, BlockPos roof, BlockPos alternative,
                              boolean veto, boolean fallback) {
        var world = h.getLevel();
        var observer = new AABB(target);
        var first = ReachControls.candidate(h, roof);
        var second = ReachControls.candidate(h, alternative);
        // Match the unjoined candidates created by DaylightCycle, before any physical ticks.
        first.setOnGround(false);
        second.setOnGround(false);
        var wanted = fallback ? first : second;
        var choice = DaylightChoice.forObserver(target);
        var cycle = new DaylightAdmission(world, observer);
        int[] events = new int[2];
        Consumer<FinalizeSpawnEvent> finalize = e -> {
            if (e.getEntity() instanceof Zombie) {
                h.assertTrue(e.getEntity() == wanted, "unselected finalization");
                events[0]++;
            }
        };
        Consumer<EntityJoinLevelEvent> join = e -> {
            if (e.getEntity() instanceof Zombie) {
                h.assertTrue(e.getEntity() == wanted, "unselected join");
                events[1]++;
                if (veto) e.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(FinalizeSpawnEvent.class, finalize);
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, join);
        try {
            h.assertTrue(cycle.available() && !choice.consider(world, first), "isolated first choice");
            h.assertTrue(choice.consider(world, second) != fallback, "unexpected alternative " + alternative);
            if (fallback) {
                var third = ReachControls.candidate(h, roof.east());
                h.assertTrue(choice.consider(world, third), "three-candidate budget");
            }
            h.assertTrue(events[0] == 0 && events[1] == 0, "selection spent a place");
            h.assertTrue(choice.finish(cycle) != veto && !choice.finish(cycle)
                    && events[0] == 1 && events[1] == 1, "duplicate or veto bypass");
            var local = world.getEntitiesOfClass(Zombie.class, observer.inflate(64, 32, 64), Zombie::isAlive);
            h.assertTrue(local.size() == (veto ? 5 : 6) && local.contains(wanted) != veto
                    && !local.contains(fallback ? second : first), "wrong place charged");
            LogUtils.getLogger().info("AF_PREFER PICK alternative={} veto={} fallback={} live={}",
                    alternative, veto, fallback, local.size());
        } finally {
            NeoForge.EVENT_BUS.unregister(join);
            NeoForge.EVENT_BUS.unregister(finalize);
            if (wanted.isAddedToLevel()) wanted.discard();
        }
    }
}
