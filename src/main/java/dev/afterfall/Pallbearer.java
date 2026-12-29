package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import java.util.Comparator;
import static dev.afterfall.InfectedAnatomy.Part.*;

/** A scavenger with a home, no sound listener, no pursuit goal and no living prey. */
final class Pallbearer extends Monster {
    static final String WOUNDS_KEY="afterfall:pallbearer_wounds_v1";
    private static final String HOME="afterfall:pallbearer_home";
    private static final EntityDataAccessor<Integer> WOUNDS=SynchedEntityData.defineId(Pallbearer.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Byte> STATE=SynchedEntityData.defineId(Pallbearer.class,EntityDataSerializers.BYTE);
    static final byte IDLE=0, SEEK=1, STOOP=2, HAUL=3, WARN=4, LAY=5;
    private BlockPos home;
    private Remains focus;
    private int heldTicks,delay,warning,dormant,searchTicks,settling;
    private Player warned;
    int lastClientWounds=-1;

    Pallbearer(EntityType<? extends Pallbearer> type,Level level) { super(type,level); }
    @Override protected void registerGoals() { goalSelector.addGoal(0,new FloatGoal(this)); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(WOUNDS,0);
        b.define(STATE,IDLE);
    }
    int wounds() { return entityData.get(WOUNDS); }
    byte state() { return entityData.get(STATE); }
    BlockPos home() { return home; }
    boolean owns(Remains body) { return focus==body && state()==HAUL; }
    boolean canCarry() {
        return isAlive() && !isRemoved() && !isNoAi() && !isPassenger()
                && InfectedAnatomy.arms(wounds())>0 && !SPINE.destroyed(wounds())
                && !BRAIN.destroyed(wounds()) && !(LEFT_LEG.destroyed(wounds()) && RIGHT_LEG.destroyed(wounds()));
    }
    void wounds(int mask) {
        entityData.set(WOUNDS,InfectedAnatomy.clean(mask));
        if (!level().isClientSide && !canCarry()) release(false);
    }
    static boolean encounters() {
        return AfterfallConfig.PALLBEARER_ENCOUNTERS.get() && FieldRescue.enabled() && AfterfallConfig.CORPSE_SECONDS.get()>0;
    }
    static boolean habitat(ServerLevel level,BlockPos pos) {
        if (!encounters() || level.dimension()!=Level.OVERWORLD || !level.isNight() || !level.canSeeSky(pos)
                || OutbreakCalendar.day(level.getDayTime())<21) return false;
        var box=new AABB(pos);
        return !level.hasNearbyAlivePlayer(pos.getCenter().x,pos.getY(),pos.getCenter().z,36)
                && level.getEntitiesOfClass(Survivor.class,box.inflate(40)).isEmpty()
                && level.getEntitiesOfClass(Pallbearer.class,box.inflate(80)).isEmpty();
    }

    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        if (home!=null) tag.putLong(HOME,home.asLong());
        tag.putInt(WOUNDS_KEY,dormant!=0?dormant:wounds());
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        home=tag.contains(HOME)?BlockPos.of(tag.getLong(HOME)):null;
        int mask=InfectedAnatomy.clean(tag.getInt(WOUNDS_KEY));
        dormant=InfectedAnatomy.enabled()?0:mask;
        wounds(dormant==0?mask:0);
    }

    // Use the humanoid injury slots but project impacts onto this creature's forward head
    // and long arms. Its head, outer arms and shoulder hump overlap vertically.
    static InfectedAnatomy.Part zone(Pallbearer p,Vec3 hit) {
        Vec3 v=hit.subtract(p.position());
        var front=Vec3.directionFromRotation(0,p.yBodyRot);
        double x=v.dot(new Vec3(front.z,0,-front.x)), y=v.y;
        double depth=v.dot(front);
        if (y<.91) return x>0?LEFT_LEG:RIGHT_LEG;
        if (Math.abs(x)>.405 && y<2.46) return x>0?LEFT_ARM:RIGHT_ARM;
        if (depth<-.14 && Math.abs(x)<.25) return SPINE;
        if (y>1.96 && depth>.12) return y>2.19?BRAIN:JAW;
        if (y>2.36) return SPINE;
        if (y<1.47) return GUT;
        if (Math.abs(x)<.13 && y<1.87) return HEART;
        return x>0?LEFT_LUNG:RIGHT_LUNG;
    }
    static void hit(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof Pallbearer p) || p.level().isClientSide || event.getNewDamage()<=0) return;
        p.release(false);
        p.delay=55;
        var src=event.getSource();
        float damage=event.getNewDamage();
        if (!InfectedAnatomy.enabled() || !Float.isFinite(damage) || damage<2) return;
        if (src.is(DamageTypeTags.IS_EXPLOSION)) {
            p.wounds(InfectedAnatomy.blast(p,src,damage,p.wounds()));
            return;
        }
        if (src.is(DamageTypeTags.BYPASSES_ARMOR) || src.getDirectEntity() instanceof Ballistics.Impact b && b.stoppedByPlate) return;
        Vec3 start,delta;
        if (src.getDirectEntity() instanceof Projectile shot) {
            start=shot.position(); delta=shot.getDeltaMovement();
        } else if (src.getDirectEntity() instanceof Player player) {
            start=player.getEyePosition(); delta=player.getLookAngle().scale(player.entityInteractionRange()+1);
        } else return;
        var box=p.getBoundingBox();
        var at=box.contains(start)?start:box.clip(start,start.add(delta)).orElse(null);
        if (at!=null) p.wounds(InfectedAnatomy.advance(p.wounds(),zone(p,at),damage,InfectedAnatomy.cutting(src)));
    }

    void release(boolean delivered) {
        if (focus!=null) focus.putDown(this,delivered);
        focus=null;
        heldTicks=searchTicks=settling=0;
        delay=delivered?32:24;
        getNavigation().stop();
        entityData.set(STATE,delivered?LAY:IDLE);
        warned=null;
        warning=0;
    }
    private boolean defend() {
        Player closest=null;
        if (distanceToSqr(home.getCenter())<=16) {
            for (var player:level().players()) {
                if (!player.isAlive() || player.isCreative() || player.isSpectator() || FieldRescue.down(player)
                        || player.distanceToSqr(home.getCenter())>9 || distanceToSqr(player)>9 || !hasLineOfSight(player)) continue;
                if (closest==null || distanceToSqr(player)<distanceToSqr(closest)) closest=player;
            }
        }
        if (closest!=null && !level().getEntitiesOfClass(Remains.class,new AABB(home).inflate(2.8),Remains::deposited).isEmpty()) {
            getNavigation().stop();
            // Facing the player makes the open hands and jaw visible from either approach.
            float bearing=(float)Math.toDegrees(Math.atan2(getX()-closest.getX(),closest.getZ()-getZ()));
            setYRot(net.minecraft.util.Mth.approachDegrees(getYRot(),bearing,14));
            setYBodyRot(getYRot());
            getLookControl().setLookAt(closest,25,20);
            if (closest!=warned) {
                warned=closest;
                warning=40;
                entityData.set(STATE,WARN);
                playSound(SoundEvents.IRON_GOLEM_REPAIR,.75F,.52F);
            }
            if (--warning<=0 && distanceToSqr(closest)<=4) {
                swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                doHurtTarget(closest);
                release(false);
                delay=60;
            }
            return true;
        }
        if (warned!=null) release(false);
        return false;
    }

    private double pace() {
        double scale=LEFT_LEG.destroyed(wounds()) || RIGHT_LEG.destroyed(wounds())?.5:1;
        if (LEFT_LUNG.destroyed(wounds()) || RIGHT_LUNG.destroyed(wounds()) || HEART.destroyed(wounds())) scale*=.72;
        return scale;
    }
    // A wide mob can finish its path a whole node short. Steer the last few steps
    // on clear ground without enlarging either the grip range or the nest radius.
    private void approach(Vec3 target,double speed,int elapsed) {
        if (distanceToSqr(target)<12.25 && Math.abs(getY()-target.y)<.65 && !horizontalCollision
                && FieldOps.clear(level(),position().add(0,.48,0),target.add(0,.48,0),this)) {
            getNavigation().stop();
            getMoveControl().setWantedPosition(target.x,target.y,target.z,speed);
        } else if (elapsed==1 || elapsed%10==0) {
            getNavigation().moveTo(target.x,target.y,target.z,speed);
        }
    }

    private void deliver(Vec3 den) {
        // The body trails the hand by about a block and a half. Walk past the
        // marker until the body itself reaches the pile. Never snap a body over a wall.
        double gap=focus.distanceToSqr(den);
        if (distanceToSqr(den)<2.56 && gap<7.84) {
            Vec3 through=den.subtract(focus.position()).multiply(1,0,1).normalize();
            Vec3 step=den.add(through.scale(.95));
            if (gap<.86 || ++settling>64 || horizontalCollision
                    || !level().noCollision(this,getBoundingBox().move(step.subtract(position())))) {
                release(true);
                playSound(SoundEvents.ROOTED_DIRT_FALL,.8F,.68F);
            } else approach(step,.68*pace(),heldTicks);
        } else approach(den,.68*pace(),heldTicks);
    }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide) return;
        if (home==null) home=blockPosition().immutable();
        if (!canCarry() || !FieldRescue.enabled() || AfterfallConfig.CORPSE_SECONDS.get()==0) {
            if (focus!=null || state()!=IDLE) release(false);
            return;
        }
        if (delay>0) {
            if (--delay==0) entityData.set(STATE,IDLE);
            return;
        }
        Vec3 den=Vec3.atBottomCenterOf(home);
        if (focus==null) {
            if (defend()) return;
            if (tickCount%12!=0) {
                if (distanceToSqr(den)>2.25 && distanceToSqr(den)<12.25) approach(den,.72*pace(),tickCount);
                return;
            }
            var box=new AABB(home);
            if (level().getEntitiesOfClass(Remains.class,box.inflate(2.8),Remains::deposited).size()<3) {
                focus=level().getEntitiesOfClass(Remains.class,box.inflate(15,3,15),
                        r->r.availableTo(this) && r.distanceToSqr(den)<225 && r.distanceToSqr(den)>4
                                && distanceToSqr(r)<324 && hasLineOfSight(r)).stream()
                        .min(Comparator.comparingDouble(r->distanceToSqr(r))).orElse(null);
            }
            if (focus==null) {
                if (distanceToSqr(den)>2.25 && distanceToSqr(den)<576) approach(den,.72*pace(),1);
                return;
            }
            entityData.set(STATE,SEEK);
        }
        if (state()==HAUL) {
            if (!focus.carriedBy(this) || ++heldTicks>360 || distanceToSqr(den)>400) {
                release(false);
            } else deliver(den);
            return;
        }
        if (!focus.availableTo(this) || ++searchTicks>280 || distanceToSqr(den)>400) {
            release(false);
        } else if (distanceToSqr(focus)<=2.25 && hasLineOfSight(focus)) {
            getNavigation().stop();
            getLookControl().setLookAt(focus,24,20);
            entityData.set(STATE,STOOP);
            if (++heldTicks>=16) {
                if (!focus.collect(this)) { release(false); return; }
                entityData.set(STATE,HAUL);
                heldTicks=0;
                playSound(SoundEvents.CHAIN_STEP,.8F,.62F);
            }
        } else {
            heldTicks=0;
            entityData.set(STATE,SEEK);
            approach(focus.position(),.92*pace(),searchTicks);
        }
    }
}
