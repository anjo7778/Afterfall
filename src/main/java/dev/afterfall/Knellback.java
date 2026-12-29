package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.VanillaGameEvent;

/** Blind ambush predator. A noise supplies one fixed destination and never a live target. */
final class Knellback extends Monster {
    static final byte REST = 0, WARN = 1, RUSH = 2, RECOVER = 3;
    static final int WINDUP = 30, BURST = 46, REST_TIME = 100;
    private static final EntityDataAccessor<Byte> STATE = SynchedEntityData.defineId(Knellback.class, EntityDataSerializers.BYTE);
    private int remaining;
    private Vec3 mark;

    Knellback(EntityType<? extends Knellback> type, Level level) { super(type, level); }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(STATE, REST);
    }

    byte state() { return entityData.get(STATE); }

    static boolean habitat(ServerLevel level, BlockPos pos) {
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get() || !AfterfallConfig.KNELLBACK_ENCOUNTERS.get()
                || level.dimension() != Level.OVERWORLD || !level.isNight()
                || OutbreakCalendar.day(level.getDayTime()) < 35 || !level.canSeeSky(pos)) return false;
        Vec3 center = pos.getCenter();
        if (level.hasNearbyAlivePlayer(center.x, center.y, center.z, 48)) return false;
        return level.getEntitiesOfClass(Survivor.class, new AABB(pos).inflate(48)).isEmpty()
                && level.getEntitiesOfClass(Knellback.class, new AABB(pos).inflate(96)).isEmpty();
    }

    private static boolean vulnerable(Player player) {
        return player.isAlive() && !player.isSpectator() && !player.isCreative() && !FieldRescue.down(player);
    }

    static void onNoise(VanillaGameEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level)) return;
        var sound = event.getVanillaEvent();
        var cause = event.getCause();
        int radius;
        if (sound.equals(GameEvent.PROJECTILE_LAND) && cause instanceof Projectile shot
                && shot.getOwner() instanceof Player owner && vulnerable(owner)) {
            radius = 12;
        } else if (cause instanceof Player player && vulnerable(player)) {
            if (sound.equals(GameEvent.PROJECTILE_SHOOT)) radius = 16;
            else if (sound.equals(GameEvent.STEP) && player.isSprinting() && !player.isShiftKeyDown()) radius = 7;
            else if (sound.equals(GameEvent.HIT_GROUND) && player.fallDistance > 2) radius = 9;
            else return;
        } else return;
        var point = event.getEventPosition();
        for (var hunter : level.getEntitiesOfClass(Knellback.class, new AABB(point, point).inflate(radius))) {
            if (hunter.state() != REST || hunter.distanceToSqr(point) > radius * radius) continue;
            if (FieldOps.clear(level, hunter.getEyePosition(), point.add(0, .15, 0), hunter))
                hunter.warn(point);
        }
    }

    private void warn(Vec3 point) {
        if (!isAlive() || isNoAi() || isPassenger() || state() != REST) return;
        mark = point;
        entityData.set(STATE, WARN);
        remaining = WINDUP;
        playSound(SoundEvents.AMETHYST_BLOCK_CHIME, 1.4F, .52F);
        playSound(SoundEvents.RAVAGER_ROAR, .65F, 1.45F);
    }

    private void recover() {
        getMoveControl().setWantedPosition(getX(), getY(), getZ(), 0);
        mark = null;
        entityData.set(STATE, RECOVER);
        remaining = REST_TIME;
    }

    // Contact only. Ambient villagers, equipment, workstations and other mobs cannot start a hunt.
    private Player touching() {
        for (var player : level().players()) {
            if (vulnerable(player) && distanceToSqr(player) <= 1.55 * 1.55 && hasLineOfSight(player)) return player;
        }
        return null;
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide || !isAlive() || isNoAi() || isPassenger()) return;
        switch (state()) {
            case REST -> {
                if (tickCount % 5 != 0) return;
                var contact = touching();
                if (contact != null) warn(contact.position());
            }
            case WARN -> {
                getLookControl().setLookAt(mark.x, mark.y, mark.z, 40, 25);
                if (--remaining > 0) return;
                entityData.set(STATE, RUSH);
                remaining = BURST;
                getMoveControl().setWantedPosition(mark.x, getY(), mark.z, 1.42);
            }
            case RUSH -> {
                var victim = touching();
                if (victim != null) {
                    swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                    doHurtTarget(victim);
                    recover();
                } else if (--remaining <= 0 || horizontalCollision || distanceToSqr(mark) < 1) {
                    recover();
                } else {
                    // Aim at the sound itself. A wide mob's navigation node can end short of contact.
                    getMoveControl().setWantedPosition(mark.x, getY(), mark.z, 1.42);
                }
            }
            case RECOVER -> {
                if (--remaining <= 0) entityData.set(STATE, REST);
            }
        }
    }
}
