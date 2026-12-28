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
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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

/** One synthetic grant, two openings of the same world. The stationary owner never fires. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GuardPairCheck {
    private static final String WORLD = "GuardPair";
    private static final ResourceLocation AUG = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static final long START = System.nanoTime();
    private enum Stage { TITLE, START, DRAW, RELOAD, READY, SETTLE, QUIT, CLOSING, REOPEN, DONE }
    private static volatile Stage stage = Stage.TITLE;
    private static final boolean BIND_ONLY = Boolean.getBoolean("afterfall.busyFirstBind");
    private static int preparations, deferred, feeding, finishing;
    private static int visit = 1, ticks, init, draw, reload, pulls, posts, lookups;
    private static boolean busyDenied;
    private static Responder guard;
    private static UUID owner;
    private static BlockPos bell, observer;
    private static ItemStack issued, savedGun, savedAmmo;
    private static EntityKineticBullet bullet;
    private static PreparedGuns guns;

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("AF_PAIR ERROR " + reason + " visit=" + visit + " stage=" + stage);
    }

    // Count calls at the sole TaCZ boundary. Neither the grant nor the fire path prepares a gun.
    private static final PreparedGuns.Access COUNTED = new PreparedGuns.Access() {
        public Object operator(Responder r) { return PreparedGuns.TACZ.operator(r); }
        public Object data(Responder r) { return PreparedGuns.TACZ.data(r); }
        public void initialData(Responder r) {
            check(r == guard && ++init == (BIND_ONLY ? preparations : visit), "reinitialized");
            PreparedGuns.TACZ.initialData(r);
        }
        public void draw(Responder r) {
            check(r == guard && ++draw == (BIND_ONLY ? preparations : visit), "redrawn");
            PreparedGuns.TACZ.draw(r);
        }
    };

    private static final SoldierFire.Authority GRANT = new SoldierFire.Authority() {
        public UUID ownerOf(Responder r, ItemStack stack) {
            return r == guard && stack == issued ? owner : null;
        }
        public boolean preparedFor(Responder r, ItemStack stack) {
            lookups++;
            return guns.preparedFor(r, stack);
        }
    };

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
            mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(7213L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (stage == Stage.QUIT) {
            stage = Stage.CLOSING;
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            if (BIND_ONLY) {
                stage = Stage.DONE;
                LogUtils.getLogger().info("AF_PAIR PASS no-fire binding init={} draw={} reload={}", init, draw, reload);
                mc.stop();
                return;
            }
            if (visit == 2) {
                stage = Stage.DONE;
                LogUtils.getLogger().info("AF_PAIR PASS openings=2 init={} draw={} reload={} paid={} requests={}/{}",
                        init, draw, reload, posts, NpcShot.requests, ShotListener.staffRequests);
                mc.stop();
                return;
            }
            mc.setScreen(new TitleScreen());
            stage = Stage.REOPEN;
        } else if (stage == Stage.REOPEN && mc.screen instanceof TitleScreen && mc.getSingleplayerServer() == null) {
            visit++;
            ticks = 0;
            stage = Stage.START;
            mc.createWorldOpenFlows().openWorld(WORLD, () -> check(false, "reopen failed"));
        }
    }

    private static void bind(ServerLevel level, ServerPlayer player) {
        if (visit == 1) {
            owner = player.getUUID();
            observer = player.blockPosition();
            bell = observer.offset(7, 0, 0);
            level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
            guard = Responder.Role.SOLDIER.type.get().create(level);
            guard.moveTo(bell.offset(0, 0, 3).getBottomCenter());
            guard.station(bell);
            var data = TimelessAPI.getCommonGunIndex(AUG).orElseThrow().getGunData();
            issued = GunItemBuilder.create().setId(AUG).setFireMode(FireMode.SEMI)
                    .setAmmoCount(BIND_ONLY ? 2 : 30).setAmmoInBarrel(true).build();
            guard.setItemSlot(EquipmentSlot.MAINHAND, issued);
            guard.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(data.getAmmoId()).setCount(BIND_ONLY ? 28 : 1).build());
            check(data.getAmmoAmount() == 30 && level.addFreshEntity(guard), "issue failed");
        } else {
            if (!(level.getEntity(guard.getUUID()) instanceof Responder back)) return;
            var oldActor = guard;
            var oldGun = issued;
            guard = back;
            issued = back.getMainHandItem();
            check(guard != oldActor && issued != oldGun && owner.equals(player.getUUID()) && guard.assignedTo(bell)
                    && ItemStack.matches(savedGun, issued) && ItemStack.matches(savedAmmo, guard.getOffhandItem()),
                    "restored issue mismatch");
            check(SoldierFire.tryShoot(oldActor, oldGun, GRANT, 80f, 0f).isEmpty()
                    && SoldierFire.tryShoot(guard, oldGun, GRANT, 80f, 0f).isEmpty(), "accepted stale reference");
            LogUtils.getLogger().info("AF_PAIR REJOIN sameUuid=true oldReferences=denied gun=30 reserve=1");
        }
        check(guard.onDuty() && GuardRoute.eligible(guard, issued) && !NpcShot.isGunner(guard)
                && GuardRoute.rounds(issued) == (BIND_ONLY ? 3 : 32 - visit)
                && guard.getOffhandItem().getCount() == (BIND_ONLY ? 28 : 1),
                "wrong starting actor or ammunition");
        // Scope the table to this immutable issue and this server. No cross-thread equipment listeners.
        guns = new PreparedGuns(COUNTED);
        if (!BIND_ONLY) {
            int before = lookups;
            check(SoldierFire.tryShoot(guard, issued, GRANT, 80f, 0f).isEmpty() && lookups == before + 1
                    && pulls == visit - 1 && posts == pulls && init == pulls && draw == pulls, "unprepared trigger");
        }
        check(prepareWhenIdle() && guns.preparedFor(guard, issued) && guns.size() == 1, "prepare failed");
        ticks = 0;
        stage = Stage.DRAW;
    }

    // Both fixture paths consult the native state before entering the sole owner, including on an empty cache.
    private static boolean prepareWhenIdle() {
        var level = (ServerLevel) guard.level();
        if (!level.getServer().isSameThread() || !level.isPositionEntityTicking(guard.blockPosition())
                || level.getEntity(guard.getUUID()) != guard || level.getEntity(guard.getId()) != guard
                || !guard.onDuty() || guard.getMainHandItem() != issued) return false;
        if (IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading()) return false;
        preparations++;
        return guns.prepare(guard, issued);
    }

    // No hide/unhide or reload-adapter simulation. Start first-shot binding with no preparation record
    // while the very same operator and gun are feeding. Never invoke the trigger in this variant.
    private static void busyBinding(ServerLevel level, ServerPlayer player) {
        var op = IGunOperator.fromLivingEntity(guard);
        var state = op.getSynReloadState().getStateType();
        check(!Boolean.getBoolean("afterfall.soldierFire") && pulls == 0 && posts == 0 && bullet == null
                && NpcShot.requests == 0 && ShotListener.staffRequests == 0, "unexpected firing activity");
        check(observer.equals(player.blockPosition()) && owner.equals(player.getUUID()) && guard.onDuty()
                && level.isPositionEntityTicking(guard.blockPosition()) && level.getEntity(guard.getId()) == guard
                && level.getEntity(guard.getUUID()) == guard
                && guard.getTarget() == null && guard.getMainHandItem() == issued
                && GuardRoute.rounds(issued) + guard.getOffhandItem().getCount() == 31, "issue changed");
        if (stage == Stage.DRAW) {
            if (ticks < 100) return;
            check(preparations == 1 && init == 1 && draw == 1 && !state.isReloading()
                    && guns.preparedFor(guard, issued) && op.getCacheProperty() != null, "initial preparation");
            stage = Stage.RELOAD;
            ticks = 0;
            op.reload();
        } else if (stage == Stage.RELOAD) {
            if (state.isReloading()) {
                if (deferred == 0) {
                    // Drop the fixture's unregistered table only. No change to TaCZ, ammo or equipment.
                    check(reload == 1 && guard.getOffhandItem().getCount() == 28, "missed feeding");
                    guns = new PreparedGuns(COUNTED);
                }
                check(!GRANT.preparedFor(guard, issued) && !prepareWhenIdle() && guns.size() == 0
                        && preparations == 1 && init == 1 && draw == 1 && reload == 1, "busy preparation");
                deferred++;
                if (state.name().endsWith("_FEEDING")) feeding++;
                if (state.name().endsWith("_FINISHING")) finishing++;
                return;
            }
            if (deferred == 0) return;
            check(feeding > 0 && finishing > 0 && reload == 1 && GuardRoute.rounds(issued) == 31
                    && guard.getOffhandItem().isEmpty(), "reload interrupted or transition missed");
            LogUtils.getLogger().info("AF_PAIR DEFER ticks={} feeding={} finishing={} callsWhileBusy=0", deferred, feeding, finishing);
            ticks = 0;
            stage = Stage.SETTLE;
        } else if (stage == Stage.SETTLE) {
            check(!state.isReloading() && reload == 1 && guard.getOffhandItem().isEmpty(), "reload restarted");
            if (ticks == 1) {
                check(!GRANT.preparedFor(guard, issued) && prepareWhenIdle(), "idle binding failed");
            }
            check(GRANT.preparedFor(guard, issued) && preparations == 2 && init == 2 && draw == 2, "binding count");
            if (ticks < 100) return;
            check(op.getCacheProperty() != null && GuardRoute.rounds(issued) == 31, "final cache or rounds");
            LogUtils.getLogger().info("AF_PAIR IDLE initial=1 afterReload=1 reloads=1 total=31 triggers=0");
            guns = null;
            stage = Stage.QUIT;
        }
    }

    @SubscribeEvent
    public static void reloading(GunReloadEvent e) {
        if (e.getLogicalSide() == LogicalSide.SERVER)
            check((BIND_ONLY || visit == 2) && e.getEntity() == guard && ++reload == 1, "unexpected reload");
    }

    @SubscribeEvent
    public static void pull(GunShootEvent e) {
        if (e.getLogicalSide() == LogicalSide.SERVER)
            check(e.getShooter() == guard && ++pulls == visit && stage == Stage.READY, "unexpected pull");
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent e) {
        if (e.getLevel() instanceof ServerLevel && e.getEntity() instanceof EntityKineticBullet b) {
            check(bullet == null && b.getOwner() == guard, "extra or foreign bullet");
            bullet = b;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void paid(GunFirePostEvent e) {
        if (e.getLogicalSide() != LogicalSide.SERVER) return;
        var level = (ServerLevel) guard.level();
        check(++posts == visit && e.getShooter() == guard && e.getGunItemStack() == issued
                && GuardRoute.rounds(issued) == 30 && bullet != null && !bullet.isRemoved() && bullet.getOwner() == guard
                && level.getEntity(bullet.getId()) == bullet && level.getEntity(bullet.getUUID()) == bullet,
                "post, debit or admitted projectile mismatch");
        ShotListener.audit.observe(e, true, NpcShot.requests, ShotListener.staffRequests);
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        var now = stage;
        if (now.ordinal() < Stage.START.ordinal() || now.ordinal() > Stage.SETTLE.ordinal()) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty()) return;
        var player = level.players().getFirst();
        check(level.getSeed() == 7213L && level.players().size() == 1 && !player.hasPermissions(1)
                && ++ticks < 500, "world or deadline");
        if (stage == Stage.START) {
            if (player.tickCount >= 60 && player.onGround()) bind(level, player);
            return;
        }
        if (BIND_ONLY) {
            busyBinding(level, player);
            return;
        }
        check(observer.equals(player.blockPosition()) && guard.onDuty() && guard.getTarget() == null
                && guns.preparedFor(guard, issued) && draw == visit && init == visit, "binding lost");
        int rounds = GuardRoute.rounds(issued);
        check(rounds + guard.getOffhandItem().getCount() + posts == 32, "round balance");
        var op = IGunOperator.fromLivingEntity(guard);
        boolean busy = op.getSynReloadState().getStateType().isReloading();
        if (stage == Stage.DRAW && ticks >= 100) {
            check(!busy && op.getCacheProperty() != null, "native draw");
            ticks = 0;
            stage = visit == 1 ? Stage.READY : Stage.RELOAD;
            if (visit == 2) op.reload();
        } else if (stage == Stage.RELOAD) {
            // The live binding was checked above. Never re-prepare from the reload observer.
            if (busy && !busyDenied) {
                int before = lookups;
                check(rounds > 0 && reload == 1 && op.getCacheProperty() != null
                        && SoldierFire.tryShoot(guard, issued, GRANT, 80f, 0f).isEmpty()
                        && lookups == before + 1 && pulls == 1 && posts == 1, "busy trigger");
                busyDenied = true;
            }
            if (busy || !guard.getOffhandItem().isEmpty()) return;
            check(busyDenied && rounds == 31, "missed native reload");
            LogUtils.getLogger().info("AF_PAIR RELOAD busy=denied init=1 draw=1 reload=1 gun=31 reserve=0");
            ticks = 0;
            stage = Stage.READY;
        } else if (stage == Stage.READY && ticks >= 20) {
            int before = lookups;
            check(!busy && rounds == 31 && reload == visit - 1 && pulls == visit - 1 && posts == pulls, "not ready");
            check(SoldierFire.tryShoot(guard, issued, GRANT, 80f, 0f).orElseThrow() == ShootResult.SUCCESS
                    && lookups == before + 1, "first shot refused");
            ticks = 0;
            stage = Stage.SETTLE;
        } else if (stage == Stage.SETTLE && ticks >= 20) {
            check(pulls == visit && posts == visit && rounds == 30 && reload == visit - 1
                    && ShotListener.audit.matches(visit, visit, NpcShot.requests, ShotListener.staffRequests, posts, visit)
                    && NpcShot.searches == visit && ShotListener.staffSearches == visit, ShotListener.audit.summary());
            savedGun = issued.copy();
            savedAmmo = guard.getOffhandItem().copy();
            LogUtils.getLogger().info("AF_PAIR SHOT visit={} init={} draw={} spent={} gun=30 reserve={} {}",
                    visit, init, draw, posts, savedAmmo.getCount(), ShotListener.audit.summary());
            bullet = null;
            guns = null;
            stage = Stage.QUIT;
        }
    }
}
