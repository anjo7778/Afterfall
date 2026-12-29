package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.event.common.GunReloadEvent;
import com.tacz.guns.api.event.common.GunShootEvent;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.api.item.builder.AttachmentItemBuilder;
import com.tacz.guns.config.common.GunConfig;
import com.tacz.guns.resource.modifier.custom.SilenceModifier;
import com.tacz.guns.util.DefaultGunAttachments;
import com.tacz.guns.util.time.GunTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EquipmentSlot;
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
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Integrated single-player proof. Fixed server fixtures only. No input dispatch, sound playback or synthetic gun events. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class NativeCheck {
    private static final String WORLD = "NativeCheck";
    private static final long START = System.nanoTime();
    private enum Stage { TITLE, START, DRAW, WAIT, GLASS, BREAK, FOOT, QUIT, CLOSED }
    private enum Case {
        PLAYER_BURST(true, "m16a4", 3, 3), GUARD_PELLETS(false, "aa12", 1, 10),
        PLAYER_QUIET(true, "glock_17", 1, 1), GUARD_QUIET(false, "glock_17", 1, 1),
        PLAYER_EMPTY(true, "glock_17", 0, 0), GUARD_EMPTY(false, "glock_17", 0, 0),
        GUARD_CANCEL(false, "glock_17", 0, 0), PLAYER_CANCEL(true, "glock_17", 0, 0),
        RELOAD(false, "aug", 0, 0);
        final boolean player;
        final String id;
        final int debit, pellets;
        Case(boolean player, String id, int debit, int pellets) {
            this.player = player;
            this.id = id;
            this.debit = debit;
            this.pellets = pellets;
        }
        boolean quiet() { return this == PLAYER_QUIET || this == GUARD_QUIET; }
        boolean dry() { return this == PLAYER_EMPTY || this == GUARD_EMPTY; }
    }

    private static final boolean HIDDEN_ONLY = Boolean.getBoolean("afterfall.hiddenOnly");
    private static final boolean UNLOAD_ONLY = Boolean.getBoolean("afterfall.unloadOnly");
    private static final boolean BREAK_ONLY = Boolean.getBoolean("afterfall.breakOnly");
    private static final boolean FOOT_ONLY = Boolean.getBoolean("afterfall.footOnly");
    private static volatile Stage stage = Stage.TITLE;
    private static final EnumMap<NativeHearing.Cue, Integer> totals = new EnumMap<>(NativeHearing.Cue.class);
    private static final HashSet<UUID> bullets = new HashSet<>();
    private static final ArrayList<EntityKineticBullet> pending = new ArrayList<>();
    private static Responder guard;
    private static Husk listener, busy;
    private static BlockPos base;
    private static LivingEntity actor;
    private static ItemStack issued;
    private static int age, start, reports, joins, posts, reloads, rejected, playerPosts, npcPosts, routes, expired;
    private static boolean loading;
    private static Case sample;
    private static Vec3 origin;

    static void report(NativeHearing.Cue cue) { totals.merge(cue, 1, Integer::sum); }
    static int count(NativeHearing.Cue cue) { return totals.getOrDefault(cue, 0); }
    static int routeCount() { return routes; }
    static int expiryCount() { return expired; }
    private static boolean tracked(Zombie mob) {
        if (HIDDEN_ONLY) return HiddenProof.tracks(mob);
        return UNLOAD_ONLY ? UnloadProof.tracks(mob) : mob == listener;
    }
    static void routed(Zombie mob) { if (tracked(mob)) routes++; }
    static void expired(Zombie mob) { if (tracked(mob)) expired++; }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_NATIVE ERROR " + stage + " " + sample + " age=" + age + " " + reason);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        check(System.nanoTime() - START < 420_000_000_000L, "timeout");
        if (mc.getOverlay() != null) return;
        if (stage == Stage.TITLE && mc.screen instanceof TitleScreen title) {
            check(mc.level == null && mc.getSingleplayerServer() == null, "unexpected world");
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            stage = Stage.START;
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7221L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (stage == Stage.QUIT) {
            stage = Stage.CLOSED;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (HIDDEN_ONLY) {
                check(bullets.isEmpty() && count(NativeHearing.Cue.SHOT) == 0 && count(NativeHearing.Cue.BREAK) == 3
                        && routes == 2 && expired == 1, "unexpected same-instance totals");
                LogUtils.getLogger().info("AF_HIDDEN PASS shots=0 reports=3 routes=2 expired=1");
                mc.stop();
                return;
            }
            if (UNLOAD_ONLY) {
                check(bullets.isEmpty() && count(NativeHearing.Cue.SHOT) == 0 && count(NativeHearing.Cue.BREAK) == 3
                        && routes == 2 && expired == 1, "unexpected unload totals");
                LogUtils.getLogger().info("AF_UNLOAD PASS shots=0 reports=3 routes=2 expired=1");
                mc.stop();
                return;
            }
            if (BREAK_ONLY) {
                check(bullets.isEmpty() && count(NativeHearing.Cue.SHOT) == 0, "unexpected gunfire");
                LogUtils.getLogger().info("AF_BREAK PASS shots=0 routes={} expired={}", routes, expired);
                mc.stop();
                return;
            }
            if (FOOT_ONLY) {
                check(bullets.isEmpty() && count(NativeHearing.Cue.SHOT) == 0, "unexpected gunfire");
                LogUtils.getLogger().info("AF_FOOT PASS modes=3 shots=0 routes={} expired={}", routes, expired);
                mc.stop();
                return;
            }
            LogUtils.getLogger().info("AF_NATIVE PASS player={} npc={} spent={} projectiles={} reports={} routes={} expired={}",
                    playerPosts, npcPosts, playerPosts + npcPosts, bullets.size(), count(NativeHearing.Cue.SHOT), routes, expired);
            mc.stop();
        }
    }

    private static Husk witness(ServerLevel level, int z) {
        var husk = EntityType.HUSK.create(level);
        husk.goalSelector.removeAllGoals(g -> true);
        husk.targetSelector.removeAllGoals(g -> true);
        husk.moveTo(base.offset(FOOT_ONLY ? 9 : 10, 0, FOOT_ONLY ? z + 3 : z).getBottomCenter());
        husk.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0);
        husk.setPersistenceRequired();
        check(level.addFreshEntity(husk), "listener");
        return husk;
    }

    private static void setup(ServerLevel level, ServerPlayer player) {
        check(NativeHearing.owns(level) && NativeHearing.source(player), "not a connected integrated owner");
        // Disposable profile only. TaCZ otherwise assigns targets from its earlier player event.
        GunConfig.ENABLE_GUN_SOUND_ANGER.set(false);
        base = player.blockPosition();
        for (int z = -3; z <= 6; z++) for (int y = 0; y < 3; y++) {
            level.setBlockAndUpdate(base.offset(5, y, z), Blocks.STONE.defaultBlockState());
        }
        var bell = base.offset(-2, 0, 3);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(base.offset(FOOT_ONLY ? 0 : 1, 0, 3).getBottomCenter());
        guard.station(bell);
        check(level.addFreshEntity(guard) && guard.onDuty() && NativeHearing.source(guard), "duty");
        listener = witness(level, 0);
        busy = witness(level, -2);
        busy.setTarget(player);
        if (BREAK_ONLY) {
            age = 0;
            stage = Stage.BREAK;
            return;
        }
        if (FOOT_ONLY) {
            // Same armed soldier as the final phase of the full trial, with no trigger or reload.
            var aug = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
            guard.setItemSlot(EquipmentSlot.MAINHAND, GunItemBuilder.create().setId(aug).setFireMode(FireMode.SEMI)
                    .setAmmoCount(30).setAmmoInBarrel(true).build());
            var op = IGunOperator.fromLivingEntity(guard);
            op.initialData();
            op.draw(guard::getMainHandItem);
            age = 0;
            stage = Stage.FOOT;
        } else equip(player, Case.PLAYER_BURST);
    }

    private static void equip(ServerPlayer player, Case which) {
        sample = which;
        actor = sample.player ? player : guard;
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath("tacz", sample.id);
        var mode = sample == Case.PLAYER_BURST ? FireMode.BURST : FireMode.SEMI;
        var builder = GunItemBuilder.create().setId(id).setFireMode(mode)
                .setAmmoCount(sample.dry() ? 0 : sample == Case.RELOAD ? 2 : 7)
                .setAmmoInBarrel(!sample.dry()).putAllVirtualAttachment(DefaultGunAttachments.defaults(id));
        issued = builder.build(actor.level().registryAccess());
        var gun = IGun.getIGunOrNull(issued);
        check(gun != null && id.equals(gun.getGunId(issued)) && gun.getFireMode(issued) == mode, "wrong gun or mode");
        if (sample.quiet()) {
            var muzzle = TimelessAPI.getAllCommonAttachmentIndex().stream()
                    .filter(e -> e.getValue().getType() == AttachmentType.MUZZLE
                            && e.getValue().getData().getModifier().containsKey(SilenceModifier.ID))
                    .map(java.util.Map.Entry::getKey).sorted()
                    .filter(k -> gun.allowAttachment(issued, AttachmentItemBuilder.create().setId(k).build()))
                    .findFirst().orElseThrow(() -> new IllegalStateException("No compatible suppressor"));
            gun.installAttachment(actor.level().registryAccess(), issued, AttachmentItemBuilder.create().setId(muzzle).build());
            check(muzzle.equals(gun.getAttachmentId(issued, AttachmentType.MUZZLE)), "missing suppressor");
            LogUtils.getLogger().info("AF_NATIVE MUZZLE source={} id={}", sample, muzzle);
        }
        actor.setItemSlot(EquipmentSlot.MAINHAND, issued);
        if (sample == Case.RELOAD) {
            var data = TimelessAPI.getCommonGunIndex(id).orElseThrow().getGunData();
            actor.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(28).build());
        }
        start = PaidNoise.rounds(issued);
        joins = bullets.size();
        reports = count(NativeHearing.Cue.SHOT);
        posts = reloads = rejected = age = 0;
        var op = IGunOperator.fromLivingEntity(actor);
        op.initialData();
        op.draw(actor::getMainHandItem);
        stage = Stage.DRAW;
    }

    @SubscribeEvent
    public static void trigger(GunShootEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && sample == Case.GUARD_CANCEL && event.getShooter() == actor) {
            rejected++;
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void cycle(GunFireEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER && sample == Case.PLAYER_CANCEL && event.getShooter() == actor) {
            rejected++;
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void reload(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER) {
            check(sample == Case.RELOAD && actor == event.getEntity() && ++reloads == 1, "unexpected reload");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void bullet(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof EntityKineticBullet b) {
            check(stage == Stage.WAIT && b.getOwner() == actor && bullets.add(b.getUUID()), "foreign projectile");
            pending.add(b);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void paid(GunFirePostEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        var level = (ServerLevel) actor.level();
        check(event.getShooter() == actor && event.getGunItemStack() == issued && stage == Stage.WAIT
                && PaidNoise.rounds(issued) == start - ++posts && !pending.isEmpty(), "post identity or payment");
        for (var b : pending) check(b.getOwner() == actor && !b.isRemoved()
                && level.getEntity(b.getUUID()) == b && level.getEntity(b.getId()) == b, "unadmitted bullet");
        pending.clear();
        if (actor instanceof ServerPlayer) playerPosts++;
        else npcPosts++;
        // Redeliver the actual observation to this one consumer only. Never post an event to the bus.
        int seen = count(NativeHearing.Cue.SHOT);
        PaidNoise.hear(event);
        check(seen == reports + (sample.quiet() ? 0 : posts) && count(NativeHearing.Cue.SHOT) == seen,
                "missed, duplicate or suppressed sound " + seen);
    }

    private static void fire() {
        var op = IGunOperator.fromLivingEntity(actor);
        check(actor.getMainHandItem() == issued && op.getCacheProperty() != null
                && op.getSynDrawCoolDown() == 0 && PaidNoise.rounds(issued) == start, "draw");
        age = 0;
        stage = Stage.WAIT;
        origin = actor.position();
        if (sample == Case.RELOAD) {
            op.reload();
            return;
        }
        var result = op.shoot(() -> 80f, () -> 0f, GunTime.nowMillis() - op.getDataHolder().baseTimestamp);
        var expected = sample.dry() ? ShootResult.NO_AMMO
                : sample == Case.GUARD_CANCEL ? ShootResult.FORGE_EVENT_CANCEL : ShootResult.SUCCESS;
        check(result == expected, "unexpected result " + result);
    }

    private static void settle(ServerPlayer player) {
        boolean reloading = IGunOperator.fromLivingEntity(actor).getSynReloadState().getStateType().isReloading();
        loading |= reloading;
        var search = NativeHearing.search(listener);
        if (search != null) check(search.point().distanceToSqr(origin) < 0.1, "route moved from muzzle");
        if (age < 85 || reloading) return;
        int expected = sample.quiet() ? 0 : sample.debit;
        check(posts == sample.debit && pending.isEmpty() && bullets.size() - joins == sample.pellets
                && count(NativeHearing.Cue.SHOT) - reports == expected, "round, pellet or request mismatch");
        if (sample == Case.RELOAD) {
            check(reloads == 1 && loading && PaidNoise.rounds(issued) == 31 && actor.getOffhandItem().isEmpty(), "reload");
        } else {
            check(reloads == 0 && PaidNoise.rounds(issued) == start - posts
                    && rejected == (sample == Case.GUARD_CANCEL || sample == Case.PLAYER_CANCEL ? 1 : 0), "unexpected debit");
        }
        LogUtils.getLogger().info("AF_NATIVE CASE {} posts={} bullets={} noise={} rejected={} reloads={} routes={} expired={}",
                sample, posts, bullets.size() - joins, expected, rejected, reloads, routes, expired);
        if (sample == Case.PLAYER_BURST || sample == Case.GUARD_PELLETS) {
            int n = sample == Case.PLAYER_BURST ? 1 : 2;
            check(routes == n && expired == n && search == null && listener.getNavigation().isDone(), "route count or expiry");
        }
        if (sample != Case.RELOAD) {
            equip(player, Case.values()[sample.ordinal() + 1]);
        } else {
            check(routes == 2 && expired == 2 && playerPosts == 4 && npcPosts == 2, "unexpected hearing totals");
            stage = Stage.GLASS;
            age = 0;
        }
    }

    private static void glass(ServerLevel level, ServerPlayer player) {
        if (age == 1 || age == 81) {
            var at = base.offset(2, 0, age == 1 ? 0 : 3);
            int old = count(NativeHearing.Cue.GLASS);
            level.setBlockAndUpdate(at, Blocks.GLASS.defaultBlockState());
            check(level.destroyBlock(at, false, age == 1 ? player : guard)
                    && count(NativeHearing.Cue.GLASS) == old + 1, "glass break");
            var route = NativeHearing.search(listener);
            check(route != null && BlockPos.containing(route.point()).equals(at), "wrong last known block");
            origin = route.point();
        }
        if (age > 81 && age < 91) {
            guard.move(MoverType.SELF, new Vec3(-0.14, -0.08, 0));
            var route = NativeHearing.search(listener);
            check(route != null && route.point().equals(origin), "followed moving source");
        }
        if (age == 109) {
            check(expired == 4 && routes == 4 && NativeHearing.search(listener) == null, "stale glass route");
            LogUtils.getLogger().info("AF_NATIVE GLASS player=1 guard=1 fixed=true expired={}", expired);
            age = 0;
            stage = Stage.FOOT;
        }
    }

    private static void foot() {
        if (FOOT_ONLY) {
            if (FootProof.tick(age, guard, listener, routes, expired)) stage = Stage.QUIT;
            return;
        }
        // Physical NPC movement only. The owner stays at the spawn point throughout.
        if (age <= 36) {
            guard.setShiftKeyDown(age <= 12);
            guard.setSprinting(age > 24);
            FootProof.travel(guard, age > 12 && age <= 24 ? -0.18 : 0.18);
        } else if (age == 37) {
            FootProof.travel(guard, 0);
            guard.setSprinting(false);
        }
        if (age == 45) {
            int quiet = count(NativeHearing.Cue.SNEAK), walk = count(NativeHearing.Cue.WALK), run = count(NativeHearing.Cue.SPRINT);
            LogUtils.getLogger().info("AF_NATIVE FOOT sneak={} walk={} sprint={}", quiet, walk, run);
            check(quiet > 0 && walk > 0 && run > 0, "missing actual step");
            stage = Stage.QUIT;
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (stage == Stage.TITLE || stage == Stage.QUIT || stage == Stage.CLOSED) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        check(level.players().size() == 1 && level.getSeed() == 7221L && ++age < (UNLOAD_ONLY || HIDDEN_ONLY ? 1800 : BREAK_ONLY ? 700 : 450),
                "deadline or wrong world");
        if (HIDDEN_ONLY) {
            if (HiddenProof.tick(level, player)) stage = Stage.QUIT;
            return;
        }
        if (UNLOAD_ONLY) {
            if (UnloadProof.tick(level, player)) stage = Stage.QUIT;
            return;
        }
        if (stage == Stage.START) {
            if (player.tickCount >= 100 && player.onGround()) setup(level, player);
            return;
        }
        check(!GunConfig.ENABLE_GUN_SOUND_ANGER.get() && player.blockPosition().equals(base)
                && guard.onDuty() && listener.isAlive() && !listener.hasLineOfSight(player)
                && listener.getTarget() == null && busy.getTarget() == player && NativeHearing.search(busy) == null,
                "moved owner, lost duty, duplicate anger or overwritten combat");
        switch (stage) {
            case DRAW -> { if (age >= 90) fire(); }
            case WAIT -> settle(player);
            case GLASS -> glass(level, player);
            case BREAK -> { if (BreakProof.tick(age, level, player, guard, listener, base)) stage = Stage.QUIT; }
            case FOOT -> foot();
            default -> { }
        }
    }
}
