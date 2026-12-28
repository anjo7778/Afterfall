package dev.afterfall;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ShootResult;
import com.tacz.guns.api.event.common.GunFirePostEvent;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.builder.GunItemBuilder;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.config.common.GunConfig;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.event.GunSoundAngerEvent;
import com.tacz.guns.util.DefaultGunAttachments;
import com.tacz.guns.util.time.GunTime;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;

/** Stationary GameTest source. No client, additional subscriber or change to TaCZ targeting. */
final class PlayerCheck {
    private final GameTestHelper h;
    final ServerPlayer player;
    private final Responder medic;
    private final Witness free, busy;
    private final ItemStack issued;
    private final IGunOperator operator;
    private final IdentityHashMap<GunFirePostEvent, Boolean> posts = new IdentityHashMap<>();
    final ArrayList<EntityKineticBullet> bullets = new ArrayList<>();
    int pulls, cycles;

    // Count even repeated writes of the same target, independently of pathfinding.
    private static final class Witness extends Husk {
        int changes, nativeChanges;

        Witness(GameTestHelper h, int z) {
            super(EntityType.HUSK, h.getLevel());
            targetSelector.removeAllGoals(goal -> true);
            goalSelector.removeAllGoals(goal -> true);
            setPersistenceRequired();
            var pos = h.absolutePos(new BlockPos(5, 1, z));
            moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            h.assertTrue(h.getLevel().addFreshEntity(this), "failed to add witness");
        }

        @Override
        public void setTarget(LivingEntity target) {
            if (target != null) {
                changes++;
                if (StackWalker.getInstance().walk(frames -> frames.anyMatch(frame ->
                        frame.getClassName().equals(GunSoundAngerEvent.class.getName())))) nativeChanges++;
            }
            super.setTarget(target);
        }
    }

    PlayerCheck(GameTestHelper h, Responder medic) {
        this.h = h;
        this.medic = medic;
        // Mock login requests a TaCZ pack sync with no receiving client. This source only
        // supplies the server-side shooter and is never connected or added to the level.
        var level = h.getLevel();
        player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "TrialSource"),
                ClientInformation.createDefault());
        h.assertTrue(level.players().isEmpty() && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && !(player instanceof FakePlayer) && !player.isCreative() && !player.isSpectator()
                && !NpcShot.isGunner(player) && GunConfig.ENABLE_GUN_SOUND_ANGER.get(),
                "fixture excluded by native player rules");
        var pos = h.absolutePos(new BlockPos(17, 1, 6));
        // Initialize the entity bounds directly. ServerPlayer.moveTo synchronizes a connected client.
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        // The detached source never ticks. TaCZ interpolates the muzzle from both positions.
        player.xOld = player.getX();
        player.yOld = player.getY();
        player.zOld = player.getZ();
        player.setOnGround(true);
        free = new Witness(h, 5);
        busy = new Witness(h, 7);
        busy.setTarget(medic);
        var id = ResourceLocation.fromNamespaceAndPath("tacz", "m16a4");
        issued = GunItemBuilder.create().setId(id).setFireMode(FireMode.BURST)
                .setAmmoCount(7).setAmmoInBarrel(true)
                .putAllVirtualAttachment(DefaultGunAttachments.defaults(id)).build(h.getLevel().registryAccess());
        player.setItemInHand(InteractionHand.MAIN_HAND, issued);
        operator = IGunOperator.fromLivingEntity(player);
        operator.initialData();
        operator.draw(player::getMainHandItem);
    }

    private int rounds() {
        var gun = IGun.getIGunOrNull(issued);
        return gun.getCurrentAmmoCount(issued) + (gun.hasBulletInBarrel(issued) ? 1 : 0);
    }

    void fire() {
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        LogUtils.getLogger().info("AF_PLAYER ready rounds={} free={} busy={} eligible={}/{} cache={} loggedIn={}",
                rounds(), free.changes, busy.changes, free.canAttack(player), busy.canAttack(player),
                operator.getCacheProperty() != null, h.getLevel().players().size());
        check(0);
        h.assertTrue(free.canAttack(player) && busy.canAttack(player) && free.onGround() && busy.onGround()
                && !free.hasLineOfSight(player) && !busy.hasLineOfSight(player)
                && operator.getCacheProperty() != null, "missing eligible native control");
        var result = operator.shoot(() -> 0F, () -> -90F,
                GunTime.nowMillis() - operator.getDataHolder().baseTimestamp);
        h.assertTrue(result == ShootResult.SUCCESS, "player burst rejected " + result);
    }

    // Called by the existing LOWEST post observer only. Never forward this event.
    void observe(GunFirePostEvent event) {
        h.assertTrue(event.getGunItemStack() == issued && posts.put(event, true) == null,
                "duplicate post or unexpected gun");
        int n = posts.size();
        LogUtils.getLogger().info("AF_PLAYER round={} cycles={} roundsLeft={} native={} busyNative={} requests={}/{}",
                n, cycles, rounds(), free.nativeChanges, busy.nativeChanges, NpcShot.requests, ShotListener.staffRequests);
        check(n);
        var b = bullets.getLast();
        var level = h.getLevel();
        h.assertTrue(b.position().distanceToSqr(player.getEyePosition()) < 1.0E-6, "unexpected projectile origin");
        h.assertTrue(!b.isRemoved() && b.getOwner() == player && level.getEntity(b.getId()) == b
                && level.getEntity(b.getUUID()) == b, "missing player projectile");
    }

    private void check(int n) {
        int targets = n == 0 ? 0 : 1;
        h.assertTrue(h.getLevel().players().isEmpty() && player.connection == null, "unexpected player login");
        h.assertTrue(n <= 3 && pulls == targets && cycles == n && posts.size() == n && bullets.size() == n
                && rounds() == 8 - n && player.isAlive() && player.getMainHandItem() == issued
                && !NpcShot.isGunner(player), "player round accounting or equipment mismatch");
        h.assertTrue(free.isAlive() && busy.isAlive() && free.getTarget() == (n == 0 ? null : player)
                && free.changes == targets && free.nativeChanges == targets && busy.getTarget() == medic
                && busy.changes == 1 && busy.nativeChanges == 0, "target missing, repeated or stolen");
        h.assertTrue(ShotListener.audit.matches(0, 0, NpcShot.requests, ShotListener.staffRequests, 0, 0)
                && NpcShot.searches == 0 && ShotListener.staffSearches == 0 && ShotListener.paths == 0
                && ShotListener.alerted == 0 && medic.onDuty() && !medic.alerted()
                && free.getNavigation().isDone() && busy.getNavigation().isDone(), "duplicate Afterfall reaction");
    }

    void finish() {
        check(3);
        h.assertTrue(bullets.stream().map(EntityKineticBullet::getUUID).distinct().count() == 3,
                "duplicate projectile");
        LogUtils.getLogger().info("AF_SHOT PASS gun=player spent={} projectiles={} native={} busyNative={} requests={}/{} searches={}/{}",
                8 - rounds(), bullets.size(), free.nativeChanges, busy.nativeChanges, NpcShot.requests,
                ShotListener.staffRequests, NpcShot.searches, ShotListener.staffSearches);
    }

    void discard() {
        free.discard();
        busy.discard();
        medic.discard();
        player.discard();
    }
}
