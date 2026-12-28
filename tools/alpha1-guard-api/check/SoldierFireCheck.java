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
    private static long startTick;
    private static BlockPos observer;
    private static Responder guard, medic;
    private static ItemStack issued;
    private static UUID authorized;
    private static int permits, pulls, cycles, posts;
    private static EntityKineticBullet bullet;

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
        issued = GunItemBuilder.create().setId(ResourceLocation.fromNamespaceAndPath("tacz", "aug"))
                .setFireMode(FireMode.SEMI).setAmmoCount(2).setAmmoInBarrel(true).build();
        guard.setItemSlot(EquipmentSlot.MAINHAND, issued);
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
        require(SoldierFire.tryShoot(actor, stack, SoldierFireCheck::ownerOf, 80f, 0f).isEmpty(), "unexpected trigger");
    }

    private static void fire() {
        require(SoldierFire.tryShoot(guard, issued, SoldierFireCheck::ownerOf, 80f, 0f).orElseThrow()
                == ShootResult.SUCCESS, "native trigger refused");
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
                && GuardRoute.rounds(issued) == 2 && bullet != null && bullet.getOwner() == guard
                && !bullet.isRemoved() && level.getEntity(bullet.getUUID()) == bullet
                && level.getEntity(bullet.getId()) == bullet, "post without one spent and admitted round");
        ShotListener.audit.observe(event, true, NpcShot.requests, ShotListener.staffRequests);
    }

    private static void silent(int cancelled) {
        require(pulls == cancelled && cycles == cancelled && posts == 0 && bullet == null
                && GuardRoute.rounds(issued) == 3 && GuardRoute.rounds(medic.getMainHandItem()) == 3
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
            fire();
            silent(1);
        } else if (elapsed == 120) {
            silent(1);
            authorized = null;
            refused(guard, issued);
            silent(1);
            require(permits == 4, "revoked grant reused");
            LogUtils.getLogger().info("AF_ACCESS CANCEL revoked=true spent=0 bullets=0 requests=0/0");
            authorized = owner.getUUID();
            fire();
        } else if (elapsed == 140) {
            authorized = null;
            refused(guard, issued);
            System.clearProperty(FLAG);
            require(permits == 6 && pulls == 2 && cycles == 2 && posts == 1 && bullet != null
                    && GuardRoute.rounds(issued) == 2 && GuardRoute.rounds(medic.getMainHandItem()) == 3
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
