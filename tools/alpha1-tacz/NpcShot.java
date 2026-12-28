package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.util.DefaultGunAttachments;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** One fresh server per case. No player, simulated gun event or manually spawned projectile. */
@GameTestHolder(Afterfall.MOD_ID)
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class NpcShot {
    private static final IdentityHashMap<LivingEntity, NpcShot> shooters = new IdentityHashMap<>();
    private static final HashSet<UUID> ids = new HashSet<>();
    private static PlayerCheck playerCase;
    private static long lastTick;
    static int requests, searches;

    // A cancelled cycle still returns SUCCESS from shoot(). Only a paid post can start hearing.
    private enum Refusal {
        NONE(null, 0, 0), EMPTY(ShootResult.NO_AMMO, 0, 0),
        TRIGGER(ShootResult.FORGE_EVENT_CANCEL, 1, 0), CYCLE(ShootResult.SUCCESS, 1, 1);

        final ShootResult result;
        final int triggers, cycles;

        Refusal(ShootResult result, int triggers, int cycles) {
            this.result = result;
            this.triggers = triggers;
            this.cycles = cycles;
        }

        static Refusal forCase(String name) {
            return switch (name) {
                case "empty" -> EMPTY;
                case "deny_trigger" -> TRIGGER;
                case "deny_cycle" -> CYCLE;
                default -> NONE;
            };
        }
    }

    private final Refusal refusal;
    private boolean recovering;
    private int cancellations;

    private final Villager gunner;
    private final ItemStack issued, stick;
    private final IGunOperator operator;
    private final int expected;
    private final List<EntityKineticBullet> joins = new ArrayList<>();
    private int triggers, cycles, posts, paid, admitted;
    private long postTick = -1;
    private BurstCheck burst;

    public static boolean isGunner(LivingEntity entity) {
        return shooters.containsKey(entity);
    }

    // TaCZ uses elapsed time for draw. Pace only this short-lived server fixture.
    @SubscribeEvent
    public static void pace(ServerTickEvent.Pre event) {
        if (!(event.getServer() instanceof GameTestServer server)) return;
        var source = playerCase != null ? playerCase.player : shooters.keySet().stream().findFirst().orElse(null);
        if (source == null || source.level().getServer() != server) return;
        long remaining = 50_000_000L - (System.nanoTime() - lastTick);
        if (remaining > 0) LockSupport.parkNanos(remaining);
        lastTick = System.nanoTime();
    }

    public static void capture(GunFirePostEvent post, int distance, boolean quiet) {
        if (post.getLogicalSide() == LogicalSide.SERVER
                && (isGunner(post.getShooter()) || GuardRoute.paid(post))) {
            ShotListener.capture(post, distance, quiet);
        }
    }

    @SubscribeEvent
    public static void trigger(GunShootEvent e) {
        if (playerCase != null && playerCase.player == e.getShooter() && e.getLogicalSide() == LogicalSide.SERVER)
            playerCase.pulls++;
        var shot = shooters.get(e.getShooter());
        if (shot == null || e.getLogicalSide() != LogicalSide.SERVER) return;
        shot.triggers++;
        if (!shot.recovering && shot.refusal == Refusal.TRIGGER) {
            e.setCanceled(true);
            shot.cancellations++;
        }
    }

    @SubscribeEvent
    public static void cycle(GunFireEvent e) {
        if (playerCase != null && playerCase.player == e.getShooter() && e.getLogicalSide() == LogicalSide.SERVER)
            playerCase.cycles++;
        var shot = shooters.get(e.getShooter());
        if (shot == null || e.getLogicalSide() != LogicalSide.SERVER) return;
        shot.cycles++;
        if (!shot.recovering && shot.refusal == Refusal.CYCLE) {
            e.setCanceled(true);
            shot.cancellations++;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent e) {
        if (e.getEntity() instanceof EntityKineticBullet b) {
            if (playerCase != null && playerCase.player == b.getOwner() && e.getLevel() == playerCase.player.level())
                playerCase.bullets.add(b);
            var shot = shooters.get(b.getOwner());
            if (shot != null && e.getLevel() == shot.gunner.level()) shot.joins.add(b);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void post(GunFirePostEvent e) {
        if (playerCase != null && playerCase.player == e.getShooter() && e.getLogicalSide() == LogicalSide.SERVER)
            playerCase.observe(e);
        var shot = shooters.get(e.getShooter());
        if (shot != null && e.getLogicalSide() == LogicalSide.SERVER) shot.observe(e);
    }

    private void observe(GunFirePostEvent e) {
        postTick = gunner.level().getGameTime();
        posts++;
        ShotListener.audit.observe(e, true, requests, ShotListener.staffRequests);
        int balance = burst == null ? 2 : BurstCheck.LOADED - posts;
        if (e.getGunItemStack() == issued && equipped() && rounds() == balance && cycles == refusal.cycles + posts) paid++;
        // Join is cancellable and precedes the server's UUID check. Require both lookups.
        var level = (ServerLevel) gunner.level();
        for (var b : joins) {
            if (!b.isRemoved() && b.getOwner() == gunner && ids.add(b.getUUID())
                    && level.getEntity(b.getId()) == b && level.getEntity(b.getUUID()) == b) admitted++;
        }
        if (burst != null) burst.observe(postTick, posts, triggers, cycles, paid, joins.size(), admitted, rounds());
    }

    private boolean equipped() {
        return gunner.getOffhandItem() == issued && gunner.getMainHandItem() == stick && stick.is(Items.STICK);
    }

    private int rounds() {
        var gun = IGun.getIGunOrNull(issued);
        return gun.getCurrentAmmoCount(issued) + (gun.hasBulletInBarrel(issued) ? 1 : 0);
    }

    @GameTest(template = "hearing", timeoutTicks = 300)
    @PrefixGameTestTemplate(false)
    public static void npcHearing(GameTestHelper h) {
        var level = h.getLevel();
        String name = System.getProperty("afterfall.shot");
        boolean apart = "apart".equals(name);
        boolean near = "near".equals(name);
        boolean bursts = "burst".equals(name);
        boolean player = "player".equals(name);
        h.assertTrue((apart || near || bursts || player || "glock_17".equals(name) || "aa12".equals(name) || Refusal.forCase(name) != Refusal.NONE)
                && shooters.isEmpty() && playerCase == null && level.getServer() instanceof GameTestServer
                && level.players().isEmpty() && !AfterfallConfig.ALPHA1_OUTBREAK.get()
                && !AfterfallConfig.PERSONNEL.get(), "expected a clean NPC trial");
        for (int x = 0; x <= 22; x++) for (int z = 0; z <= 12; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            h.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
            if (x == 0 || x == 22 || z == 0 || z == 12 || x == 11 && z >= 3 && z <= 9) {
                for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(x, y, z), Blocks.STONE);
            }
        }
        if (player) {
            playerCase = new PlayerCheck(h, medic(h, 18, 4));
            h.runAfterDelay(80, () -> {
                boolean scheduled = false;
                try {
                    playerCase.fire();
                    h.runAfterDelay(24, () -> {
                        try {
                            playerCase.finish();
                        } finally {
                            stopPlayerCase();
                        }
                        h.succeed();
                    });
                    scheduled = true;
                } finally {
                    if (!scheduled) stopPlayerCase();
                }
            });
            return;
        }
        var first = new NpcShot(h, apart ? "glock_17" : near ? "aa12" : name, apart ? 5 : 17, near ? 5 : 6);
        if (bursts) {
            first.burst = new BurstCheck(h, first.gunner, medic(h, 18, 4), listener(h, 5, 5), listener(h, 5, 7));
            h.runAfterDelay(61, () -> first.fireBurst(h, 0));
            return;
        }
        var second = apart || near ? new NpcShot(h, "aa12", 17, near ? 7 : 6) : null;
        var medics = apart ? List.of(medic(h, 1, 1), medic(h, 21, 1)) : List.of(medic(h, 18, 4));
        var group = new ArrayList<Husk>();
        if (apart) {
            // A husk beside each shooter is outside that shooter's investigation band.
            // The third can hear both and must retain its route to the first shot.
            group.add(listener(h, 17, 7));
            group.add(listener(h, 9, 11));
            group.add(listener(h, 5, 7));
        } else {
            for (int z : new int[]{4, 5, 7, 8}) group.add(listener(h, 5, z));
        }
        h.runAfterDelay(61, () -> {
            if (first.refusal == Refusal.NONE) first.fire(h, second, medics, group, name);
            else first.refuseThenFire(h, medics, group, name);
        });
    }

    private static Responder medic(GameTestHelper h, int x, int z) {
        var bell = new BlockPos(x, 1, z == 1 ? 2 : 3);
        h.setBlock(bell, Blocks.BELL);
        var medic = h.spawn(Responder.Role.MEDIC.type.get(), x, 1, z);
        medic.station(h.absolutePos(bell));
        return medic;
    }

    private static Husk listener(GameTestHelper h, int x, int z) {
        var mob = h.spawn(EntityType.HUSK, x, 1, z);
        mob.targetSelector.removeAllGoals(goal -> true);
        mob.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
        mob.setPersistenceRequired();
        return mob;
    }

    private NpcShot(GameTestHelper h, String name, int x, int z) {
        var level = h.getLevel();
        refusal = Refusal.forCase(name);
        boolean burstMode = "burst".equals(name);
        String weapon = switch (refusal) {
            case NONE -> burstMode ? "m16a4" : name;
            case EMPTY, TRIGGER -> "glock_17";
            case CYCLE -> "aa12";
        };
        expected = "aa12".equals(weapon) ? 10 : 1;
        int initial = burstMode ? BurstCheck.LOADED : refusal == Refusal.EMPTY ? 0 : 3;
        boolean chamber = expected == 1 && initial > 0;
        gunner = h.spawn(EntityType.VILLAGER, x, 1, z);
        gunner.setNoAi(true);
        shooters.put(gunner, this);
        var id = ResourceLocation.fromNamespaceAndPath("tacz", weapon);
        var mode = burstMode ? FireMode.BURST : FireMode.SEMI;
        issued = GunItemBuilder.create().setId(id).setFireMode(mode)
                .setAmmoCount(chamber ? initial - 1 : initial).setAmmoInBarrel(chamber)
                .putAllVirtualAttachment(DefaultGunAttachments.defaults(id)).build(level.registryAccess());
        var gun = IGun.getIGunOrNull(issued);
        h.assertTrue(gun != null && id.equals(gun.getGunId(issued)) && gun.getFireMode(issued) == mode
                && !gun.useDummyAmmo(issued) && !gun.useInventoryAmmo(issued)
                && gun.hasBulletInBarrel(issued) == chamber && rounds() == initial, "invalid initial loadout");
        stick = new ItemStack(Items.STICK);
        gunner.setItemSlot(EquipmentSlot.MAINHAND, stick);
        gunner.setItemSlot(EquipmentSlot.OFFHAND, issued);
        operator = IGunOperator.fromLivingEntity(gunner);
        operator.initialData();
        operator.draw(gunner::getOffhandItem);
    }

    private void fireBurst(GameTestHelper h, int completed) {
        boolean scheduled = false;
        try {
            if (completed == 0) {
                AfterfallConfig.ALPHA1_OUTBREAK.set(true);
                AfterfallConfig.PERSONNEL.set(true);
                burst.start();
            }
            h.assertTrue(triggers == completed && cancellations == 0 && equipped() && gunner.isAlive(),
                    "burst trigger or equipment mismatch");
            burst.checkGap(completed * 3, posts, cycles, paid, joins.size(), admitted, ids.size(), rounds());
            if (completed == 2) {
                LogUtils.getLogger().info("AF_SHOT PASS gun=burst spent={} projectiles={} paths={} staff={} requests={}/{} searches={}/{}",
                        paid, ids.size(), ShotListener.paths, ShotListener.alerted, requests,
                        ShotListener.staffRequests, searches, ShotListener.staffSearches);
            } else {
                var result = operator.shoot(() -> 0F, () -> -90F);
                h.assertTrue(result == ShootResult.SUCCESS, "burst rejected " + result);
                h.runAfterDelay(24, () -> fireBurst(h, completed + 1));
                scheduled = true;
            }
        } finally {
            if (!scheduled) {
                disable();
                burst.discard();
                gunner.discard();
                shooters.clear();
            }
        }
        if (!scheduled) h.succeed();
    }

    private void assertSilent(GameTestHelper h, List<Responder> medics, List<Husk> group) {
        var gun = IGun.getIGunOrNull(issued);
        boolean chamber = refusal == Refusal.TRIGGER;
        int magazine = refusal == Refusal.EMPTY ? 0 : chamber ? 2 : 3;
        h.assertTrue(equipped() && gunner.isAlive() && gun.getCurrentAmmoCount(issued) == magazine
                && gun.hasBulletInBarrel(issued) == chamber, "refusal changed ammunition or equipment");
        h.assertTrue(triggers == refusal.triggers && cycles == refusal.cycles && cancellations == refusal.triggers
                && posts == 0 && paid == 0 && joins.isEmpty() && admitted == 0 && ids.isEmpty(),
                "wrong refusal stage or unexpected shot");
        h.assertTrue(ShotListener.audit.matches(0, 0, requests, ShotListener.staffRequests, ids.size(), 0)
                && searches == 0 && ShotListener.staffSearches == 0 && ShotListener.paths == 0
                && ShotListener.alerted == 0 && medics.stream().allMatch(m -> m.onDuty() && !m.alerted())
                && group.stream().allMatch(m -> m.isAlive() && m.getTarget() == null && m.getNavigation().isDone()),
                "refusal caused hearing or movement");
    }

    private void refuseThenFire(GameTestHelper h, List<Responder> medics, List<Husk> group, String name) {
        var level = h.getLevel();
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        boolean scheduled = false;
        try {
            var data = RegionalOutbreak.get(level);
            var district = medics.getFirst().district();
            var before = data.report(level.getSeed(), district);
            int initial = rounds();
            h.assertTrue(initial == (refusal == Refusal.EMPTY ? 0 : 3) && triggers == 0 && cycles == 0
                    && equipped() && medics.getFirst().onDuty() && !medics.getFirst().alerted()
                    && group.stream().allMatch(m -> m.onGround() && m.getTarget() == null
                    && m.getNavigation().isDone() && !m.hasLineOfSight(gunner)), "invalid refusal setup");
            var result = operator.shoot(() -> 0F, () -> -90F);
            h.assertTrue(result == refusal.result, "wrong refusal result " + result);
            assertSilent(h, medics, group);
            h.runAfterDelay(20, () -> {
                try {
                    assertSilent(h, medics, group);
                    h.assertTrue(before.equals(data.report(level.getSeed(), district)), "refusal changed supplies");
                    LogUtils.getLogger().info("AF_REFUSED case={} result={} triggers={} cycles={} cancelled={} rounds={}/{} posts={} joins={} requests={}/{}",
                            name, result, triggers, cycles, cancellations, initial, rounds(), posts,
                            joins.size(), requests, ShotListener.staffRequests);
                    if (refusal == Refusal.EMPTY) {
                        // Controlled refill of the same empty Glock. This does not exercise a reload system.
                        var gun = IGun.getIGunOrNull(issued);
                        gun.setCurrentAmmoCount(issued, 2);
                        gun.setBulletInBarrel(issued, true);
                    }
                    recovering = true;
                } finally {
                    if (!recovering) disable();
                }
                // Same operator, listeners and counters. A phantom cooldown must fail the control.
                fire(h, null, medics, group, name);
            });
            scheduled = true;
        } finally {
            if (!scheduled) disable();
        }
    }

    private boolean ready() {
        return equipped() && rounds() == 3 && triggers == refusal.triggers && cycles == refusal.cycles
                && joins.isEmpty() && posts == 0 && (refusal == Refusal.NONE || recovering);
    }

    private void verify(GameTestHelper h, long tick) {
        h.assertTrue(triggers == refusal.triggers + 1 && cycles == refusal.cycles + 1
                && cancellations == refusal.triggers && posts == 1 && paid == 1 && rounds() == 2
                && postTick == tick && equipped() && gunner.isAlive(), "trigger, timing, debit or offhand mismatch");
        h.assertTrue(joins.size() == expected && admitted == expected, "projectiles attributed to wrong NPC");
    }

    private void checkPath(GameTestHelper h, Husk mob) {
        var path = mob.getNavigation().getPath();
        h.assertTrue(mob.isAlive() && mob.getTarget() == null && path != null && path.canReach()
                && path.getTarget().equals(gunner.blockPosition()), "missing or reassigned investigation path");
    }

    private void fire(GameTestHelper h, NpcShot second, List<Responder> medics, List<Husk> group, String name) {
        var level = h.getLevel();
        boolean apart = medics.size() == 2;
        int shots = second == null ? 1 : 2;
        int total = expected + (second == null ? 0 : second.expected);
        h.assertTrue(ready() && (second == null || second.ready()) && requests == 0
                && ShotListener.staffRequests == 0 && medics.stream().noneMatch(Responder::alerted)
                && group.stream().allMatch(m -> m.onGround() && m.getTarget() == null
                && m.getNavigation().isDone() && (apart || !m.hasLineOfSight(gunner))), "firing lane not quiet");
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        boolean scheduled = false;
        try {
            var data = RegionalOutbreak.get(level);
            var districts = medics.stream().map(Responder::district).toList();
            var before = districts.stream().map(d -> data.report(level.getSeed(), d)).toList();
            h.assertTrue(medics.stream().allMatch(Responder::onDuty), "medic unavailable");
            if (second != null) {
                h.assertTrue(gunner != second.gunner && issued != second.issued
                        && gunner.distanceToSqr(second.gunner) == (apart ? 144 : 4), "pair geometry changed");
            }
            long tick = level.getGameTime();
            var result = operator.shoot(() -> 0F, () -> apart ? 90F : -90F);
            if (result == ShootResult.IS_DRAWING || result == ShootResult.COOL_DOWN) {
                h.runAfterDelay(2, () -> fire(h, second, medics, group, name));
                return;
            }
            LogUtils.getLogger().info("AF_PULL gun={} result={} triggers={} cycles={} posts={} rounds={}",
                    name, result, triggers, cycles, posts, rounds());
            h.assertTrue(result == ShootResult.SUCCESS, "trigger rejected " + result);
            if (second != null) {
                // Measure before the second trigger so opposite errors cannot cancel in the totals.
                verify(h, tick);
                h.assertTrue(second.ready() && requests == 1 && searches == 1 && ShotListener.staffRequests == 1
                        && ShotListener.staffSearches == 1 && ShotListener.alerted == 1 && medics.getFirst().alerted()
                        && ShotListener.paths == (apart ? 2 : 4), "first post misrouted");
                checkPath(h, group.get(0));
                checkPath(h, group.get(1));
                if (apart) h.assertTrue(!medics.getLast().alerted() && group.getLast().getNavigation().isDone(),
                        "first shot reached the second listener group");
                var next = second.operator.shoot(() -> 0F, () -> -90F);
                h.assertTrue(next == ShootResult.SUCCESS, "second trigger rejected " + next);
                second.verify(h, tick);
                LogUtils.getLogger().info("AF_PAIR case={} ticks={}/{} shooters={}/{} admitted={}/{}",
                        name, postTick, second.postTick, gunner.getId(), second.gunner.getId(), admitted, second.admitted);
            }
            h.runAfterDelay(10, () -> {
                try {
                    LogUtils.getLogger().info("AF_AUDIT case={} {} admitted={} paths={} staff={} searches={}/{}",
                            name, ShotListener.audit.summary(), ids.size(), ShotListener.paths,
                            ShotListener.alerted, searches, ShotListener.staffSearches);
                    verify(h, tick);
                    if (second != null) second.verify(h, tick);
                    h.assertTrue(ShotListener.audit.matches(shots, shots, requests,
                            ShotListener.staffRequests, ids.size(), total), "projectile or hearing mismatch");
                    h.assertTrue(searches == medics.size() && ShotListener.staffSearches == medics.size()
                            && ShotListener.paths == group.size() && ShotListener.alerted == medics.size()
                            && medics.stream().allMatch(Responder::alerted)
                            && before.equals(districts.stream().map(d -> data.report(level.getSeed(), d)).toList()),
                            "reaction or supply mismatch");
                    for (var mob : group) {
                        var owner = apart && mob == group.getLast() ? second : this;
                        owner.checkPath(h, mob);
                    }
                    LogUtils.getLogger().info("AF_SHOT PASS gun={} spent={} projectiles={} paths={} staff={} requests={}/{} searches={}/{}",
                            name, shots, ids.size(), ShotListener.paths, ShotListener.alerted,
                            requests, ShotListener.staffRequests, searches, ShotListener.staffSearches);
                } finally {
                    disable();
                    group.forEach(Husk::discard);
                    medics.forEach(Responder::discard);
                    shooters.keySet().forEach(LivingEntity::discard);
                    shooters.clear();
                }
                h.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) disable();
        }
    }

    private static void stopPlayerCase() {
        disable();
        playerCase.discard();
        playerCase = null;
    }

    private static void disable() {
        AfterfallConfig.PERSONNEL.set(false);
        AfterfallConfig.ALPHA1_OUTBREAK.set(false);
    }
}
