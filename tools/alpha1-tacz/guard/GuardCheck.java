package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.util.time.GunTime;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.MoveThroughVillageGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** One integrated server. Cancel the first cycle and reuse the same soldier, listeners and loaded stack. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardCheck {
    private static final long START = System.nanoTime();
    private static final List<Husk> listeners = new ArrayList<>();
    private static boolean created;
    private static volatile boolean done;
    private static BlockPos observer;
    private static long setupTick;
    private static Responder guard, medic;
    private static ItemStack issued;
    private static IGunOperator operator;
    private static EntityKineticBullet bullet;
    private static GunFirePostEvent observed;
    private static int triggers, cycles, cancelled, posts, admitted;

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("AF_GUARD ERROR " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (System.nanoTime() - START > 300_000_000_000L) {
            LogUtils.getLogger().error("AF_GUARD ERROR session timeout");
            mc.stop();
            return;
        }
        if (mc.getOverlay() != null) return;
        if (!created && mc.screen instanceof TitleScreen title) {
            require(mc.level == null && mc.getSingleplayerServer() == null, "unexpected client");
            created = true;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings("Hearing", GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            LogUtils.getLogger().info("AF_GUARD CREATE flat survival");
            mc.createWorldOpenFlows().createFreshLevel("Hearing", settings, new WorldOptions(7211L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (done && mc.level != null) {
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.stop();
        }
    }

    @SubscribeEvent
    public static void pull(GunShootEvent e) {
        if (e.getLogicalSide() == LogicalSide.SERVER && e.getShooter() == guard) triggers++;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void cycle(GunFireEvent e) {
        if (e.getLogicalSide() != LogicalSide.SERVER || e.getShooter() != guard) return;
        if (++cycles == 1) {
            e.setCanceled(true);
            cancelled++;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent e) {
        if (guard == null || e.getLevel() != guard.level() || !(e.getEntity() instanceof EntityKineticBullet b)) return;
        require(bullet == null && b.getOwner() == guard, "extra or unrelated projectile");
        bullet = b;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void post(GunFirePostEvent e) {
        if (e.getLogicalSide() != LogicalSide.SERVER || e.getShooter() != guard) return;
        observed = e;
        posts++;
        var level = (ServerLevel) guard.level();
        require(bullet != null && !bullet.isRemoved() && bullet.getOwner() == guard
                && level.getEntity(bullet.getId()) == bullet && level.getEntity(bullet.getUUID()) == bullet,
                "projectile was not admitted");
        admitted++;
        require(e.getGunItemStack() == issued && GuardRoute.rounds(issued) == 2, "debit mismatch");
        ShotListener.audit.observe(e, true, NpcShot.requests, ShotListener.staffRequests);
    }

    private static void setup(ServerLevel level, ServerPlayer player) {
        var mods = ModList.get();
        require(mods.isLoaded("tacz") && !mods.isLoaded("zombieawareness")
                && !mods.isLoaded("pointblank") && Responder.enabled(), "wrong ownership");
        observer = player.blockPosition();
        var base = observer.offset(-21, -1, -6);
        // Keep the stationary Survival owner behind the outer wall.
        for (int x = 0; x <= 22; x++) for (int z = 0; z <= 12; z++) for (int y = 0; y <= 4; y++) {
            var pos = base.offset(x, y, z);
            require(level.hasChunkAt(pos), "arena unloaded");
            boolean wall = y == 0 || y == 4 || x == 0 || x == 22 || z == 0 || z == 12 || x == 20
                    || (x == 11 && z >= 3 && z <= 9);
            level.setBlock(pos, (wall ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
        }
        var bell = base.offset(17, 1, 3);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(base.offset(17, 1, 6).getBottomCenter());
        issued = GunItemBuilder.create().setId(ResourceLocation.fromNamespaceAndPath("tacz", "aug"))
                .setFireMode(FireMode.SEMI).setAmmoCount(2).setAmmoInBarrel(true).build();
        guard.setItemSlot(EquipmentSlot.MAINHAND, issued);
        require(level.addFreshEntity(guard) && !GuardRoute.eligible(guard, issued), "off duty accepted");
        guard.station(bell);
        guard.setItemSlot(EquipmentSlot.MAINHAND, issued);
        medic = Responder.Role.MEDIC.type.get().create(level);
        medic.moveTo(base.offset(18, 1, 4).getBottomCenter());
        medic.station(bell);
        require(level.addFreshEntity(medic) && !NpcShot.isGunner(guard)
                && GuardRoute.eligible(guard, issued) && !GuardRoute.eligible(guard, issued.copy()),
                "fixture registration, wrong hand or duty gate");
        for (int z : new int[]{5, 7}) {
            var mob = EntityType.HUSK.create(level);
            mob.moveTo(base.offset(5, 1, z).getBottomCenter());
            mob.setPersistenceRequired();
            // Exclude vanilla AbstractVillager targeting and independent patrols.
            mob.targetSelector.removeAllGoals(goal -> true);
            mob.goalSelector.removeAllGoals(goal -> goal instanceof RandomStrollGoal || goal instanceof MoveThroughVillageGoal);
            require(level.addFreshEntity(mob), "listener absent");
            listeners.add(mob);
        }
        operator = IGunOperator.fromLivingEntity(guard);
        operator.initialData();
        operator.draw(guard::getMainHandItem);
        setupTick = level.getGameTime();
        LogUtils.getLogger().info("AF_GUARD READY soldier=true registered=false mainHand=aug external=false");
    }

    private static void silent(int pulls) {
        require(triggers == pulls && cycles == pulls && cancelled == pulls && posts == 0 && bullet == null
                && GuardRoute.rounds(issued) == 3 && !medic.alerted() && !guard.alerted()
                && ShotListener.audit.matches(0, 0, NpcShot.requests, ShotListener.staffRequests, admitted, 0)
                && NpcShot.searches == 0 && ShotListener.staffSearches == 0 && ShotListener.paths == 0
                && ShotListener.alerted == 0 && listeners.stream().allMatch(m -> m.getNavigation().isDone()
                && !m.hasLineOfSight(guard)), "side effect before paid shot");
    }

    private static void fire() {
        require(operator.getCacheProperty() != null && operator.needCheckAmmo() && operator.consumesAmmoOrNot(),
                "operator not ready or unlimited ammo");
        var result = operator.shoot(() -> -90f, () -> 0f, GunTime.nowMillis() - operator.getDataHolder().baseTimestamp);
        require(result == ShootResult.SUCCESS, "trigger refused " + result);
    }

    private static void verify() {
        require(triggers == 2 && cycles == 2 && cancelled == 1 && posts == 1 && admitted == 1
                && GuardRoute.rounds(issued) == 2 && medic.alerted() && !guard.alerted()
                && ShotListener.audit.matches(1, 1, NpcShot.requests, ShotListener.staffRequests, admitted, 1)
                && NpcShot.searches == 1 && ShotListener.staffSearches == 1
                && ShotListener.paths == listeners.size() && ShotListener.alerted == 1, ShotListener.audit.summary());
        for (var mob : listeners) {
            var path = mob.getNavigation().getPath();
            require(path != null && path.canReach() && path.getTarget().equals(guard.blockPosition()), "wrong path");
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (done) return;
        var server = event.getServer();
        var level = server.overworld();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        require(!server.isDedicatedServer() && !server.isPublished() && level.players().size() == 1
                && player.isAlive() && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && level.getSeed() == 7211L, "wrong session");
        if (guard == null) {
            if (player.tickCount >= 40 && player.onGround()) setup(level, player);
            return;
        }
        long tick = level.getGameTime() - setupTick;
        require(observer.equals(player.blockPosition()) && guard.onDuty() && medic.onDuty()
                && !NpcShot.isGunner(guard) && guard.getMainHandItem() == issued && guard.getTarget() == null
                && listeners.stream().allMatch(m -> m.isAlive() && m.getTarget() == null && !m.hasLineOfSight(player)),
                "owner moved, equipment changed, duty lost or combat");
        if (tick == 100) {
            silent(0);
            fire();
            silent(1);
        } else if (tick == 120) {
            silent(1);
            LogUtils.getLogger().info("AF_GUARD CANCEL ticks=20 rounds=3/3 posts=0 joins=0 requests=0/0");
            fire();
            LogUtils.getLogger().info("AF_GUARD PAID rounds=3/{} posts={} admitted={} paths={} alerts={} {}",
                    GuardRoute.rounds(issued), posts, admitted, ShotListener.paths, ShotListener.alerted,
                    ShotListener.audit.summary());
            verify();
            // Retry both entry points using the original object. No second bus post, sound or ammunition edit.
            NpcShot.capture(observed, 64, false);
            ShotListener.hear(observed);
            verify();
            LogUtils.getLogger().info("AF_GUARD REPLAY requests={}/{} searches={}/{}", NpcShot.requests,
                    ShotListener.staffRequests, NpcShot.searches, ShotListener.staffSearches);
        } else if (tick == 130) {
            verify();
            LogUtils.getLogger().info("AF_GUARD PASS cancelled=1 paid=1 paths=2 medic=1 self=0");
            done = true;
        }
    }
}
