package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.entity.EntityKineticBullet;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Disposable integrated client only. One explicit soldier shot, no player input or simulated hearing. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardPaidHearing {
    private static final String WORLD = "GuardPaidHearing";
    private static final ResourceLocation AUG = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("afterfall_paid_hearing", Comparator.comparingLong(ChunkPos::toLong));
    private static final long START = System.nanoTime();
    private enum Stage { TITLE, OPEN, LOAD, DRAW, LOAD_GUN, QUIET, FIRED, QUIT, DONE }
    private static volatile Stage stage = Stage.TITLE;
    private static Responder guard;
    private static ItemStack issued;
    private static Zombie listener;
    private static EntityKineticBullet bullet;
    private static GunFirePostEvent original;
    private static BlockPos bell, observer;
    private static ChunkPos chunk;
    private static UUID owner;
    private static net.minecraft.server.level.ServerPlayer observerPlayer;
    private static int observed, guardAge, listenerAge;
    private static Vec3 origin;
    private static PreparedGuns guns;
    private static KeptReloadWeapon kept;
    private static int age, ticks, reloads, pulls, fires, posts, requests, routes, legacy;
    private static boolean reloading;
    private static long shotTick = -1;

    private static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("AF_GH ERROR " + stage + " " + detail
                + " reloads=" + reloads + " pulls=" + pulls + " fires=" + fires + " posts=" + posts
                + " requests=" + requests + " routes=" + routes + " legacy=" + legacy);
    }

    private static void enter(Stage next) {
        ticks = 0;
        stage = next;
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        require(System.nanoTime() - START < 420_000_000_000L, "deadline");
        if (mc.getOverlay() != null) return;
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen title) {
            require("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                    && Boolean.getBoolean("afterfall.guardPaidCheck") && mc.level == null
                    && mc.getSingleplayerServer() == null, "wrong profile");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
            rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            enter(Stage.OPEN);
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7213L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (stage == Stage.QUIT) {
            stage = Stage.DONE;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            LogUtils.getLogger().info("AF_GH PASS reloads={} posts={} requests={} routes={} legacy={} observed={}",
                    reloads, posts, requests, routes, legacy, observed);
            mc.stop();
        }
    }

    // Synthetic permission for exactly one call. Only the actual Phase 5 adapter can prepare or reload.
    private static final SoldierFire.Authority GRANT = new SoldierFire.Authority() {
        public UUID ownerOf(Responder actor, ItemStack gun) {
            return stage == Stage.FIRED && pulls == 0 && actor == guard && gun == issued
                    && actor.assignedTo(bell) ? owner : null;
        }
        public boolean preparedFor(Responder actor, ItemStack gun) {
            return actor == guard && gun == issued && guns.preparedFor(actor, gun) && kept.ready(actor);
        }
    };

    private static GuardWeapon selected() {
        var found = GuardWeapon.of(guard).orElseThrow();
        require(GuardWeapon.KNOWN.size() == 1 && found == kept, "wrong adapter");
        return found;
    }

    private static void setup(ServerLevel level) {
        require(GuardWeapon.KNOWN.isEmpty() && AfterfallConfig.ALPHA5_LOGISTICS.get()
                && NativeHearing.owns(level) && !level.isDay(), "wrong owner or world");
        guns = new PreparedGuns(PreparedGuns.TACZ);
        kept = new KeptReloadWeapon(guns);
        GuardWeapon.KNOWN.add(kept);
        kept.listen();
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(bell.offset(0, 0, 3).getBottomCenter());
        guard.station(bell);
        var data = TimelessAPI.getCommonGunIndex(AUG).orElseThrow().getGunData();
        issued = GunItemBuilder.create().setId(AUG).setFireMode(FireMode.SEMI)
                .setAmmoCount(2).setAmmoInBarrel(true).build();
        guard.setItemSlot(EquipmentSlot.MAINHAND, issued);
        guard.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(28).build());
        require(level.addFreshEntity(guard) && guard.onDuty() && NativeHearing.source(guard)
                && selected().gun(guard).orElseThrow().capacity() == 30 && PaidNoise.rounds(issued) == 3, "issue");

        // Beyond the soldier's nine-block threat radius. Keep navigation and hearing live, remove independent goals.
        listener = EntityType.ZOMBIE.create(level);
        listener.setBaby(false);
        listener.goalSelector.removeAllGoals(g -> true);
        listener.targetSelector.removeAllGoals(g -> true);
        listener.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        listener.getAttribute(Attributes.FOLLOW_RANGE).setBaseValue(16);
        listener.setPersistenceRequired();
        listener.moveTo(bell.offset(11, 0, 3).getBottomCenter());
        require(level.addFreshEntity(listener) && kept.prepare(guard) && !kept.ready(guard), "preparation");
        enter(Stage.DRAW);
    }

    // Runner-only entry probes, installed before either listener can deduplicate or throttle a call.
    static void capture(GunFirePostEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        require(stage == Stage.FIRED && original == null && fires == 1 && event.getShooter() == guard
                && event.getGunItemStack() == issued, "extra or foreign capture");
        original = event;
    }

    static void report(ServerLevel world, Vec3 point, NativeHearing.Cue cue, int limit) {
        if (cue != NativeHearing.Cue.SHOT) {
            require(guard == null || point.distanceToSqr(guard.position()) > 32 * 32, "unrelated local noise");
            return;
        }
        require(++requests == 1 && stage == Stage.FIRED && world == guard.level()
                && original != null && point.equals(origin) && limit >= 11 && fires == 1 && posts == 0
                && world.getGameTime() == shotTick && PaidNoise.rounds(issued) == 30, "native report");
    }

    static void routed(Zombie mob) {
        require(++routes == 1 && mob == listener && requests == 1 && stage == Stage.FIRED, "unexpected route");
    }

    static void oldDispatch() {
        legacy++;
        require(false, "legacy dispatch");
    }

    @SubscribeEvent
    public static void reload(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER)
            require(stage == Stage.LOAD_GUN && event.getEntity() == guard && ++reloads == 1, "reload");
    }

    @SubscribeEvent
    public static void pull(GunShootEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER)
            require(stage == Stage.FIRED && event.getShooter() == guard && ++pulls == 1, "trigger");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void fire(GunFireEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        require(stage == Stage.FIRED && pulls == 1 && ++fires == 1 && !event.isCanceled()
                && event.getShooter() == guard && event.getGunItemStack() == issued
                && PaidNoise.rounds(issued) == 31 && requests == 0 && routes == 0, "pre-fire");
        shotTick = guard.level().getGameTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void projectile(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof EntityKineticBullet b) {
            require(stage == Stage.FIRED && bullet == null && b.getOwner() == guard, "foreign or extra projectile");
            bullet = b;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void paid(GunFirePostEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        require(stage == Stage.FIRED && event == original && ++posts == 1 && pulls == 1 && fires == 1
                && event.getShooter() == guard && event.getGunItemStack() == issued
                && guard.getMainHandItem() == issued && PaidNoise.rounds(issued) == 30, "post identity or debit");
        var world = (ServerLevel) guard.level();
        require(bullet != null && !bullet.isRemoved() && bullet.getOwner() == guard
                && world.getEntity(bullet.getId()) == bullet && world.getEntity(bullet.getUUID()) == bullet,
                "projectile admission");
        var search = NativeHearing.search(listener);
        require(world.getGameTime() == shotTick && requests == 1 && routes == 1 && legacy == 0
                && search != null && search.point().equals(origin) && listener.getNavigation().getPath() == search.path()
                && ((Investigation) listener.getNavigation()).afterfall$owns(), "native path ownership");
        LogUtils.getLogger().info("AF_GH SHOT spent=1 projectile=1 requests={} routes={} legacy={}", requests, routes, legacy);
    }

    // Match NativeHearing's loaded-region check before starting the quiet interval.
    private static boolean loaded(ServerLevel level) {
        int pad = (int) Math.ceil(listener.getAttributeValue(Attributes.FOLLOW_RANGE)) + 9;
        if (pad < 9 || pad > 64) return false;
        var at = listener.blockPosition();
        for (int x = (at.getX() - pad) >> 4; x <= (at.getX() + pad) >> 4; x++) {
            for (int z = (at.getZ() - pad) >> 4; z <= (at.getZ() + pad) >> 4; z++) {
                if (!level.getChunkSource().hasChunk(x, z)) return false;
            }
        }
        return true;
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (stage == Stage.TITLE || stage == Stage.QUIT || stage == Stage.DONE) return;
        var level = event.getServer().overworld();
        require(level.getSeed() == 7213L && ++age < 1300, "world or timeout");
        if (stage == Stage.OPEN && level.players().isEmpty()) return;
        require(level.players().size() == 1, "owner left or second player arrived");
        var player = level.players().getFirst();
        require(!player.hasPermissions(1), "owner");
        if (stage == Stage.OPEN) {
            if (player.tickCount < 60 || !player.onGround()) return;
            require(NativeHearing.source(player), "integrated survival");
            owner = player.getUUID();
            observerPlayer = player;
            observer = player.blockPosition();
            level.setDayTime(18000L);
            chunk = new ChunkPos(observer.offset(320, 0, 0));
            bell = new BlockPos(chunk.getMinBlockX() + 3, observer.getY(), chunk.getMinBlockZ() + 8);
            level.getChunkSource().addRegionTicket(TICKET, chunk, 2, chunk);
            enter(Stage.LOAD);
            return;
        }
        require(player == observerPlayer && owner.equals(player.getUUID()) && level.getEntity(owner) == player
                && NativeHearing.source(player) && observer.equals(player.blockPosition()), "owner unavailable or moved");
        if (stage == Stage.LOAD) {
            if (level.areEntitiesLoaded(chunk.toLong()) && level.isPositionEntityTicking(bell)) setup(level);
            return;
        }
        require(level.getEntity(guard.getUUID()) == guard && level.getEntity(guard.getId()) == guard
                && level.getEntity(listener.getUUID()) == listener && level.getEntity(listener.getId()) == listener
                && level.isPositionEntityTicking(guard.blockPosition()) && level.isPositionEntityTicking(listener.blockPosition())
                && !guard.isRemoved() && !listener.isRemoved(), "observed actors unloaded or replaced");
        if (stage == Stage.FIRED) {
            require(guard.tickCount == guardAge + 1 && listener.tickCount == listenerAge + 1
                    && loaded(level), "actor tick or chunk gap");
        }
        guardAge = guard.tickCount;
        listenerAge = listener.tickCount;
        ticks++;
        var op = IGunOperator.fromLivingEntity(guard);
        boolean busy = op.getSynReloadState().getStateType().isReloading();
        require(guard.onDuty() && guard.getTarget() == null && listener.isAlive() && listener.getTarget() == null
                && guard.getMainHandItem() == issued && selected() == kept && guns.size() == 1
                && guns.preparedFor(guard, issued) && (!busy || !kept.ready(guard)), "binding or combat");
        require(PaidNoise.rounds(issued) + guard.getOffhandItem().getCount() + posts == 31, "stock");
        if (stage == Stage.DRAW) {
            if (ticks >= 100 && kept.ready(guard) && op.getCacheProperty() != null) enter(Stage.LOAD_GUN);
        } else if (stage == Stage.LOAD_GUN) {
            reloading |= busy;
            if (!guard.getOffhandItem().isEmpty()) {
                selected().reload(guard);
            } else if (!busy && kept.ready(guard)) {
                require(reloading && reloads == 1 && PaidNoise.rounds(issued) == 31, "reload did not complete");
                enter(Stage.QUIET);
            }
        } else if (stage == Stage.QUIET) {
            require(requests == 0 && routes == 0 && legacy == 0 && pulls == 0 && fires == 0 && posts == 0
                    && bullet == null && original == null && listener.getNavigation().isDone() && NativeHearing.search(listener) == null,
                    "not quiet");
            if (!loaded(level)) {
                ticks = 0;
                return;
            }
            if (ticks < 65) return;
            origin = guard.position();
            require(NativeHearing.source(guard) && kept.ready(guard) && !busy && listener.onGround()
                    && Math.abs(listener.distanceToSqr(origin) - 121) < 0.01 && !level.isRainingAt(guard.blockPosition())
                    && NativeHearing.obstacles(level, listener, origin) == 0, "listener setup");
            LogUtils.getLogger().info("AF_GH READY adapters=1 rounds=31 quietTicks={}", ticks);
            enter(Stage.FIRED);
            require(SoldierFire.tryShoot(guard, issued, GRANT, 80f, 0f).orElseThrow() == ShootResult.SUCCESS, "trigger denied");
        } else if (stage == Stage.FIRED && posts == 1) {
            long elapsed = level.getGameTime() - shotTick;
            // A delayed TaCZ post can arrive earlier in this very server tick.
            if (elapsed == 0 && observed == 0) return;
            require(elapsed == observed + 1L, "gap after shot");
            if (++observed < 65) return;
            var nav = listener.getNavigation();
            var claim = (Investigation) nav;
            require(posts == 1 && requests == 1 && routes == 1 && legacy == 0 && reloads == 1
                    && PaidNoise.rounds(issued) == 30 && guard.getOffhandItem().isEmpty()
                    && NativeHearing.search(listener) == null && nav.isDone()
                    && !claim.afterfall$owns() && !claim.afterfall$pending(), "delayed duplicate or route");
            require(GuardWeapon.KNOWN.remove(kept) && GuardWeapon.KNOWN.isEmpty(), "adapter cleanup");
            kept.close();
            require(guns.size() == 0, "preparation leaked");
            level.getChunkSource().removeRegionTicket(TICKET, chunk, 2, chunk);
            enter(Stage.QUIT);
        }
    }
}
