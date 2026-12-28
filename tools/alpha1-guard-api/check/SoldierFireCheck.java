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

/** Fresh closed world. The stationary owner never fires. Only the isolated trial supplies authority. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class SoldierFireCheck {
    private static final String FLAG = "afterfall.soldierFire";
    private static final long START = System.nanoTime();
    private static boolean created;
    private static volatile boolean done;
    private static long startTick, loadedTick = -1;
    private static final ResourceLocation AUG = ResourceLocation.fromNamespaceAndPath("tacz", "aug");
    private static BlockPos observer;
    private static Responder guard, medic;
    private static ItemStack issued, prepared;
    private static int queries, reloads, total;
    private static boolean checkedBusy;
    private static UUID authorized;
    private static int permits, pulls, cycles, posts;
    private static EntityKineticBullet bullet;

    // This test owns one native draw. Only its read-only preparation answer is synthetic.
    private static final SoldierFire.Authority ACCESS = new SoldierFire.Authority() {
        @Override public UUID ownerOf(Responder actor, ItemStack stack) {
            return SoldierFireCheck.ownerOf(actor, stack);
        }

        @Override public boolean preparedFor(Responder actor, ItemStack stack) {
            require(actor == guard && stack == issued, "wrong preparation lookup");
            queries++;
            return stack == prepared;
        }
    };

    private static void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_ACCESS ERROR " + why);
    }

    @SubscribeEvent
    public static void client(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        require(System.nanoTime() - START < 300_000_000_000L, "timeout");
        if (mc.getOverlay() != null) return;
        if (!created && mc.screen instanceof TitleScreen title) {
            require(mc.level == null && mc.getSingleplayerServer() == null && System.getProperty(FLAG) == null, "profile");
            created = true;
            var rules = new GameRules();
            rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
            var settings = new LevelSettings("Access", GameType.SURVIVAL, false, Difficulty.NORMAL, false,
                    rules, WorldDataConfiguration.DEFAULT);
            mc.createWorldOpenFlows().createFreshLevel("Access", settings, new WorldOptions(7212L, false, false),
                    access -> access.registryOrThrow(Registries.WORLD_PRESET)
                            .getOrThrow(WorldPresets.FLAT).createWorldDimensions(), title);
        } else if (done && mc.level != null) {
            mc.level.disconnect();
            mc.disconnect(new TitleScreen());
            mc.stop();
        }
    }

    private static void setup(ServerLevel level, ServerPlayer owner) {
        observer = owner.blockPosition();
        var bell = observer.offset(7, 0, 0);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        guard = Responder.Role.SOLDIER.type.get().create(level);
        guard.moveTo(bell.offset(0, 0, 3).getBottomCenter());
        guard.station(bell);
        issued = GunItemBuilder.create().setId(AUG)
                .setFireMode(FireMode.SEMI).setAmmoCount(2).setAmmoInBarrel(true).build();
        guard.setItemSlot(EquipmentSlot.MAINHAND, issued);
        var data = TimelessAPI.getCommonGunIndex(AUG).orElseThrow().getGunData();
        total = data.getAmmoAmount() + 1;
        require(total == 31, "unexpected AUG capacity");
        guard.setItemSlot(EquipmentSlot.OFFHAND, AmmoItemBuilder.create().setId(data.getAmmoId())
                .setCount(total - 3).build());
        medic = Responder.Role.MEDIC.type.get().create(level);
        medic.moveTo(bell.offset(0, 0, -3).getBottomCenter());
        medic.station(bell);
        medic.setItemSlot(EquipmentSlot.MAINHAND, issued.copy());
        require(level.addFreshEntity(guard) && level.addFreshEntity(medic) && GuardRoute.eligible(guard, issued)
                && !NpcShot.isGunner(guard) && !NpcShot.isGunner(medic), "route prerequisites");
        var op = IGunOperator.fromLivingEntity(guard);
        op.initialData();
        op.draw(guard::getMainHandItem);
        startTick = level.getGameTime();
    }

    private static UUID ownerOf(Responder actor, ItemStack stack) {
        require(actor == guard && stack == issued, "looked up an unrelated actor or weapon");
        permits++;
        return authorized;
    }

    private static void refused(Responder actor, ItemStack stack) {
        require(SoldierFire.tryShoot(actor, stack, ACCESS, 80f, 0f).isEmpty(), "unexpected trigger");
    }

    private static void fire() {
        require(SoldierFire.tryShoot(guard, issued, ACCESS, 80f, 0f).orElseThrow()
                == ShootResult.SUCCESS, "native trigger refused");
    }

    @SubscribeEvent
    public static void reload(GunReloadEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER) {
            require(event.getEntity() == guard && ++reloads == 1, "foreign or repeated reload");
        }
    }

    @SubscribeEvent
    public static void pull(GunShootEvent event) {
        if (event.getLogicalSide() == LogicalSide.SERVER) {
            require(event.getShooter() == guard, "wrong trigger owner");
            pulls++;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void cycle(GunFireEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        require(event.getShooter() == guard && event.getGunItemStack() == issued, "wrong firing owner");
        if (++cycles == 1) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof EntityKineticBullet b) {
            require(guard != null && bullet == null && b.getOwner() == guard, "extra or foreign bullet");
            bullet = b;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void paid(GunFirePostEvent event) {
        if (event.getLogicalSide() != LogicalSide.SERVER) return;
        var level = (ServerLevel) guard.level();
        require(++posts == 1 && event.getShooter() == guard && event.getGunItemStack() == issued
                && GuardRoute.rounds(issued) == total - 1 && bullet != null && bullet.getOwner() == guard
                && !bullet.isRemoved() && level.getEntity(bullet.getUUID()) == bullet
                && level.getEntity(bullet.getId()) == bullet, "post without one spent and admitted round");
        ShotListener.audit.observe(event, true, NpcShot.requests, ShotListener.staffRequests);
    }

    private static void silent(int cancelled) {
        require(pulls == cancelled && cycles == cancelled && posts == 0 && bullet == null
                && GuardRoute.rounds(issued) + guard.getOffhandItem().getCount() == total
                && GuardRoute.rounds(medic.getMainHandItem()) == 3
                && !medic.alerted() && !guard.alerted()
                && ShotListener.audit.matches(0, 0, NpcShot.requests, ShotListener.staffRequests, 0, 0), "phantom fire");
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (done) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty()) return;
        var owner = level.players().getFirst();
        require(level.getSeed() == 7212L && !owner.hasPermissions(1) && level.players().size() == 1, "wrong world");
        if (guard == null) {
            if (owner.tickCount >= 40 && owner.onGround()) setup(level, owner);
            return;
        }
        require(observer.equals(owner.blockPosition()) && guard.onDuty() && medic.onDuty()
                && guard.getMainHandItem() == issued && guard.getTarget() == null, "trial changed");
        long elapsed = level.getGameTime() - startTick;
        if (elapsed == 100) {
            authorized = owner.getUUID();
            refused(guard, issued);
            System.setProperty(FLAG, "true");
            refused(medic, medic.getMainHandItem());
            refused(guard, issued.copy());
            guard.setNoAi(true);
            refused(guard, issued);
            guard.setNoAi(false);
            require(permits == 0, "preconditions bypassed");
            authorized = guard.getUUID();
            refused(guard, issued);
            authorized = null;
            refused(guard, issued);
            require(permits == 2, "missing authorization lookup");
            silent(0);
            LogUtils.getLogger().info("AF_ACCESS DENY disabled medic copy offDuty wrongOwner missing pulls=0");
            authorized = owner.getUUID();
            var op = IGunOperator.fromLivingEntity(guard);
            require(op.getCacheProperty() != null && op.needCheckAmmo() && op.consumesAmmoOrNot()
                    && !op.getSynReloadState().getStateType().isReloading() && GuardRoute.rounds(issued) == 3,
                    "preparation checks masked by native state");
            // A bare grant and a lookup with no exact record must both fail with a live, loaded gun.
            require(SoldierFire.tryShoot(guard, issued, SoldierFireCheck::ownerOf, 80f, 0f).isEmpty(),
                    "owner-only callback allowed a shot");
            refused(guard, issued);
            prepared = issued.copy();
            require(prepared != issued && ItemStack.matches(prepared, issued), "wrong copy control");
            refused(guard, issued);
            require(permits == 5 && queries == 2 && reloads == 0 && GuardRoute.rounds(issued) == 3,
                    "preparation not checked on every valid grant");
            silent(0);
            LogUtils.getLogger().info("AF_ACCESS PREPARE bare=denied absent=denied copy=denied liveRounds=3 pulls=0");
            prepared = issued;
            op.reload();
            return;
        }
        if (elapsed < 100) return;
        if (loadedTick < 0) {
            require(elapsed < 340, "native reload did not finish");
            silent(0);
            var op = IGunOperator.fromLivingEntity(guard);
            if (op.getSynReloadState().getStateType().isReloading()) {
                if (!checkedBusy) {
                    require(reloads == 1 && op.getCacheProperty() != null && GuardRoute.rounds(issued) > 0
                            && prepared == issued, "busy refusal masked by missing gun or preparation");
                    refused(guard, issued);
                    require(permits == 6 && queries == 3, "busy check missed the exact pair");
                    silent(0);
                    checkedBusy = true;
                }
                return;
            }
            if (!guard.getOffhandItem().isEmpty()) return;
            require(checkedBusy && reloads == 1 && GuardRoute.rounds(issued) == total, "reload or busy guard missing");
            loadedTick = level.getGameTime();
            return;
        }
        long sinceReload = level.getGameTime() - loadedTick;
        require(reloads == 1 && guard.getOffhandItem().isEmpty(), "unexpected resupply");
        if (sinceReload == 20) {
            // Same native cache and tick for a missing record and the valid first trigger.
            prepared = null;
            refused(guard, issued);
            silent(0);
            prepared = issued;
            fire();
            silent(1);
            require(permits == 8 && queries == 5, "stale preparation reused after reload");
            LogUtils.getLogger().info("AF_ACCESS RELOAD busy=denied reloads=1 total={} missingAfter=denied exact=trigger", total);
        } else if (sinceReload == 40) {
            silent(1);
            authorized = null;
            refused(guard, issued);
            silent(1);
            require(permits == 9 && queries == 5, "revoked grant reused");
            LogUtils.getLogger().info("AF_ACCESS CANCEL revoked=true spent=0 bullets=0 requests=0/0");
            authorized = owner.getUUID();
            fire();
        } else if (sinceReload == 60) {
            authorized = null;
            refused(guard, issued);
            System.clearProperty(FLAG);
            require(permits == 11 && queries == 6 && pulls == 2 && cycles == 2 && posts == 1 && bullet != null
                    && GuardRoute.rounds(issued) == total - 1 && GuardRoute.rounds(medic.getMainHandItem()) == 3
                    && !guard.alerted() && medic.alerted() && ShotListener.alerted == 1
                    && NpcShot.searches == 1 && ShotListener.staffSearches == 1
                    && ShotListener.audit.matches(1, 1, NpcShot.requests, ShotListener.staffRequests, 1, 1),
                    ShotListener.audit.summary());
            LogUtils.getLogger().info("AF_ACCESS PASS revokedAfterShot=true spent=1 admitted=1 requests=1/1 medic=1 self=0 {}",
                    ShotListener.audit.summary());
            done = true;
        }
    }
}
