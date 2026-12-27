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
    private static Villager gunner;
    private static ItemStack issued, stick;
    private static int triggers, cycles, posts, paid, admitted;
    static int requests, searches;
    private static final List<EntityKineticBullet> joins = new ArrayList<>();
    private static long lastTick;

    public static boolean isGunner(LivingEntity entity) {
        return gunner != null && entity == gunner;
    }

    // TaCZ uses elapsed time for draw. Pace only this short-lived server fixture.
    @SubscribeEvent
    public static void pace(ServerTickEvent.Pre event) {
        if (gunner == null || !(event.getServer() instanceof GameTestServer server)
                || gunner.level().getServer() != server) return;
        long remaining = 50_000_000L - (System.nanoTime() - lastTick);
        if (remaining > 0) LockSupport.parkNanos(remaining);
        lastTick = System.nanoTime();
    }

    public static void capture(GunFirePostEvent post, int distance, boolean quiet) {
        if (isGunner(post.getShooter()) && post.getLogicalSide() == LogicalSide.SERVER) {
            ShotListener.capture(post, distance, quiet);
        }
    }

    @SubscribeEvent
    public static void trigger(GunShootEvent e) {
        if (isGunner(e.getShooter()) && e.getLogicalSide() == LogicalSide.SERVER) triggers++;
    }

    @SubscribeEvent
    public static void cycle(GunFireEvent e) {
        if (isGunner(e.getShooter()) && e.getLogicalSide() == LogicalSide.SERVER) cycles++;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent e) {
        if (gunner != null && e.getLevel() == gunner.level() && e.getEntity() instanceof EntityKineticBullet b
                && b.getOwner() == gunner) joins.add(b);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void post(GunFirePostEvent e) {
        if (!isGunner(e.getShooter()) || e.getLogicalSide() != LogicalSide.SERVER) return;
        posts++;
        ShotListener.audit.observe(e, true, requests, ShotListener.staffRequests);
        if (e.getGunItemStack() == issued && equipped() && rounds() == 2 && cycles == 1) paid++;
        // Join is cancellable and precedes the server's UUID check. Require both lookups.
        var level = (ServerLevel) gunner.level();
        var ids = new HashSet<UUID>();
        for (var b : joins) {
            if (!b.isRemoved() && b.getOwner() == gunner && ids.add(b.getUUID())
                    && level.getEntity(b.getId()) == b && level.getEntity(b.getUUID()) == b) admitted++;
        }
    }

    private static boolean equipped() {
        return gunner.getOffhandItem() == issued && gunner.getMainHandItem() == stick && stick.is(Items.STICK);
    }

    private static int rounds() {
        var gun = IGun.getIGunOrNull(issued);
        return gun.getCurrentAmmoCount(issued) + (gun.hasBulletInBarrel(issued) ? 1 : 0);
    }

    @GameTest(template = "hearing", timeoutTicks = 300)
    @PrefixGameTestTemplate(false)
    public static void npcHearing(GameTestHelper h) {
        var level = h.getLevel();
        String name = System.getProperty("afterfall.shot");
        boolean chamber = "glock_17".equals(name);
        h.assertTrue((chamber || "aa12".equals(name)) && level.getServer() instanceof GameTestServer
                && level.players().isEmpty() && !AfterfallConfig.ALPHA1_OUTBREAK.get()
                && !AfterfallConfig.PERSONNEL.get(), "expected a clean NPC trial");
        for (int x = 0; x <= 22; x++) for (int z = 0; z <= 12; z++) {
            h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            h.setBlock(new BlockPos(x, 4, z), Blocks.STONE);
            if (x == 0 || x == 22 || z == 0 || z == 12 || x == 11 && z >= 3 && z <= 9) {
                for (int y = 1; y <= 3; y++) h.setBlock(new BlockPos(x, y, z), Blocks.STONE);
            }
        }
        var bell = new BlockPos(18, 1, 3);
        h.setBlock(bell, Blocks.BELL);
        var medic = h.spawn(Responder.Role.MEDIC.type.get(), 18, 1, 4);
        medic.station(h.absolutePos(bell));
        gunner = h.spawn(EntityType.VILLAGER, 17, 1, 6);
        gunner.setNoAi(true);
        var group = new ArrayList<Husk>();
        for (int z : new int[]{4, 5, 7, 8}) {
            var mob = h.spawn(EntityType.HUSK, 5, 1, z);
            mob.targetSelector.removeAllGoals(goal -> true);
            mob.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal);
            mob.setPersistenceRequired();
            group.add(mob);
        }
        var id = ResourceLocation.fromNamespaceAndPath("tacz", name);
        issued = GunItemBuilder.create().setId(id).setFireMode(FireMode.SEMI)
                .setAmmoCount(chamber ? 2 : 3).setAmmoInBarrel(chamber)
                .putAllVirtualAttachment(DefaultGunAttachments.defaults(id)).build(level.registryAccess());
        var gun = IGun.getIGunOrNull(issued);
        h.assertTrue(gun != null && id.equals(gun.getGunId(issued)) && gun.getFireMode(issued) == FireMode.SEMI
                && !gun.useDummyAmmo(issued) && !gun.useInventoryAmmo(issued)
                && gun.hasBulletInBarrel(issued) == chamber && rounds() == 3, "invalid initial loadout");
        stick = new ItemStack(Items.STICK);
        gunner.setItemSlot(EquipmentSlot.MAINHAND, stick);
        gunner.setItemSlot(EquipmentSlot.OFFHAND, issued);
        var operator = IGunOperator.fromLivingEntity(gunner);
        operator.initialData();
        operator.draw(gunner::getOffhandItem);
        h.runAfterDelay(61, () -> fire(h, operator, medic, group, name, chamber ? 1 : 10));
    }

    private static void fire(GameTestHelper h, IGunOperator operator, Responder medic, List<Husk> group,
                             String name, int expected) {
        var level = h.getLevel();
        h.assertTrue(equipped() && rounds() == 3 && triggers == 0 && cycles == 0 && joins.isEmpty()
                && posts == 0 && requests == 0 && ShotListener.staffRequests == 0 && !medic.alerted()
                && group.stream().allMatch(m -> m.onGround() && m.getTarget() == null
                && m.getNavigation().isDone() && !m.hasLineOfSight(gunner)), "firing lane not quiet");
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        boolean scheduled = false;
        try {
            var data = RegionalOutbreak.get(level);
            var district = medic.district();
            var before = data.report(level.getSeed(), district);
            h.assertTrue(medic.onDuty(), "medic unavailable");
            var result = operator.shoot(() -> 0F, () -> -90F);
            if (result == ShootResult.IS_DRAWING || result == ShootResult.COOL_DOWN) {
                h.runAfterDelay(2, () -> fire(h, operator, medic, group, name, expected));
                return;
            }
            LogUtils.getLogger().info("AF_PULL gun={} result={} triggers={} cycles={} posts={} rounds={}",
                    name, result, triggers, cycles, posts, rounds());
            h.assertTrue(result == ShootResult.SUCCESS, "trigger rejected " + result);
            h.runAfterDelay(10, () -> {
                try {
                    LogUtils.getLogger().info("AF_AUDIT gun={} {} joins={} admitted={} paid={} paths={} staff={}",
                            name, ShotListener.audit.summary(), joins.size(), admitted, paid,
                            ShotListener.paths, ShotListener.alerted);
                    h.assertTrue(triggers == 1 && cycles == 1 && posts == 1 && paid == 1 && rounds() == 2
                            && equipped() && gunner.isAlive(), "trigger, debit or offhand mismatch");
                    h.assertTrue(joins.size() == expected && ShotListener.audit.matches(1, 1, requests,
                            ShotListener.staffRequests, admitted, expected), "projectile or hearing mismatch");
                    h.assertTrue(searches == 1 && ShotListener.staffSearches == 1 && ShotListener.paths == 4
                            && ShotListener.alerted == 1 && medic.alerted()
                            && before.equals(data.report(level.getSeed(), district)), "reaction or supply mismatch");
                    for (var mob : group) {
                        var path = mob.getNavigation().getPath();
                        h.assertTrue(mob.isAlive() && mob.getTarget() == null && path != null && path.canReach()
                                && path.getTarget().equals(gunner.blockPosition()), "missing investigation path");
                    }
                    LogUtils.getLogger().info("AF_SHOT PASS gun={} spent=1 projectiles={} paths=4 staff=1 requests=1/1 searches=1/1",
                            name, admitted);
                } finally {
                    disable();
                    group.forEach(Husk::discard);
                    medic.discard();
                    gunner.discard();
                    gunner = null;
                }
                h.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) disable();
        }
    }

    private static void disable() {
        AfterfallConfig.PERSONNEL.set(false);
        AfterfallConfig.ALPHA1_OUTBREAK.set(false);
    }
}
