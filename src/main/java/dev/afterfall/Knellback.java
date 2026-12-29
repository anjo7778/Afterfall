package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import static dev.afterfall.KnellbackAnatomy.*;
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
    private static final EntityDataAccessor<Long> WOUNDS=SynchedEntityData.defineId(Knellback.class,EntityDataSerializers.LONG);
    private static final ResourceLocation TRAUMA=ResourceLocation.fromNamespaceAndPath("afterfall","knellback_trauma");
    private long dormant;
    long lastClientWounds=-1;
    private int remaining;
    private Vec3 mark;

    Knellback(EntityType<? extends Knellback> type, Level level) { super(type, level); }

    @Override protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
    }

    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(STATE, REST);
        builder.define(WOUNDS,0L);
    }

    byte state() { return entityData.get(STATE); }

    long wounds() { return entityData.get(WOUNDS); }
    boolean crippled() { return missing(wounds())>=4; }
    double hearing() {
        double forks=1-.25*((lost(wounds(),LEFT_FORK)?1:0)+(lost(wounds(),RIGHT_FORK)?1:0));
        return forks*(1-.30*brokenSacs());
    }
    int brokenSacs() { return (lost(wounds(),LEFT_SAC)?1:0)+(lost(wounds(),RIGHT_SAC)?1:0); }
    int endurance() {
        int lungs=(lost(wounds(),LEFT_LUNG)?1:0)+(lost(wounds(),RIGHT_LUNG)?1:0);
        return lungs==0?BURST:lungs==1?27:12;
    }
    boolean misstep() {
        return lost(wounds(),NERVE) && state()==RUSH && tickCount%9<3;
    }
    int downtime() { return REST_TIME+(lost(wounds(),STOMACH)?50:0); }

    void spendReserve() {
        wounds(put(wounds(),RESERVE,2));
        setHealth(Math.min(5,getMaxHealth()));
        setDeltaMovement(0,getDeltaMovement().y,0);
        getNavigation().stop();
        recover();
        playSound(SoundEvents.WARDEN_HEARTBEAT,1.35F,.73F);
    }

    private static void apply(AttributeInstance attribute,double scale) {
        attribute.removeModifier(TRAUMA);
        if (scale!=1) attribute.addTransientModifier(new AttributeModifier(TRAUMA,scale-1,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    void wounds(long bits) {
        long mask=clean(bits);
        entityData.set(WOUNDS,mask);
        if (level().isClientSide) return;
        double mobility=(1-.12*missing(mask))*(lost(mask,HEART)?.75:1)*(lost(mask,SPINE)?.5:1);
        apply(getAttribute(Attributes.MOVEMENT_SPEED),mobility);
        apply(getAttribute(Attributes.ATTACK_DAMAGE),(lost(mask,JAW)?.4:1)*(lost(mask,GUT)?.7:1));
        if (crippled() && (state()==WARN || state()==RUSH)) recover();
        else if (state()==RUSH) remaining=Math.min(remaining,endurance());
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        KnellbackAnatomy.write(tag,dormant!=0?dormant:wounds());
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        long mask=KnellbackAnatomy.read(tag);
        dormant=InfectedAnatomy.enabled()?0:mask;
        wounds(dormant==0?mask:0);
    }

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
            double reach=radius*hunter.hearing();
            if (hunter.state() != REST || hunter.distanceToSqr(point) > reach * reach) continue;
            if (FieldOps.clear(level, hunter.getEyePosition(), point.add(0, .15, 0), hunter))
                hunter.warn(point);
        }
    }

    private void warn(Vec3 point) {
        if (!isAlive() || crippled() || isNoAi() || isPassenger() || state() != REST) return;
        mark = point;
        entityData.set(STATE, WARN);
        remaining = WINDUP;
        int sacs=brokenSacs();
        if (sacs<2) playSound(SoundEvents.AMETHYST_BLOCK_CHIME,1.4F-.61F*sacs,.52F-.12F*sacs);
        if (sacs==2) playSound(SoundEvents.BONE_BLOCK_HIT,.55F,.73F);
        else playSound(SoundEvents.RAVAGER_ROAR,.65F-.23F*sacs,1.45F-.26F*sacs);
    }

    private void recover() {
        getMoveControl().setWantedPosition(getX(), getY(), getZ(), 0);
        mark = null;
        entityData.set(STATE, RECOVER);
        remaining = downtime();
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
                remaining = endurance();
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
                } else if (misstep()) {
                    getMoveControl().setWantedPosition(getX(),getY(),getZ(),0);
                    setDeltaMovement(getDeltaMovement().multiply(.3,1,.3));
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
