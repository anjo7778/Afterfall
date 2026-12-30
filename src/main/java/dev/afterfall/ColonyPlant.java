package dev.afterfall;

import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import static dev.afterfall.PlantAnatomy.*;

final class ColonyPlant extends Monster {
    static final int WINDUP=12, PERIOD=30, PULSE=80, MAX_LIGHT=144, COST=12;
    private static final EntityDataAccessor<Integer> CUTS=integer(), LIGHT=integer();
    private static final EntityDataAccessor<Float> TILT=SynchedEntityData.defineId(ColonyPlant.class,EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Long> START=SynchedEntityData.defineId(ColonyPlant.class,EntityDataSerializers.LONG);
    private static EntityDataAccessor<Integer> integer() {
        return SynchedEntityData.defineId(ColonyPlant.class,EntityDataSerializers.INT);
    }
    private static final EntityDataAccessor<Long> SEVERED=SynchedEntityData.defineId(ColonyPlant.class,EntityDataSerializers.LONG);
    float severed(float partial) {
        long tick=entityData.get(SEVERED);
        return tick<0?1:Mth.clamp((level().getGameTime()-tick+partial)/16F,0,1);
    }
    private int stemDelay, wait;
    private final int[] regrowth=new int[3];
    private LivingEntity aim;
    private final LivingEntity[] patients=new LivingEntity[3];
    int lastClientWounds=-1;

    ColonyPlant(EntityType<? extends ColonyPlant> type,Level level) { super(type,level); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(SEVERED,-1L); b.define(CUTS,0); b.define(LIGHT,MAX_LIGHT/2); b.define(TILT,0F); b.define(START,-1L);
    }
    @Override protected SoundEvent getHurtSound(DamageSource src) { return SoundEvents.WET_GRASS_BREAK; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.AZALEA_BREAK; }
    @Override public boolean isPushable() { return false; }
    @Override protected void tickDeath() {
        if (deathTime<199) deathTime++;
        else super.tickDeath();
    }
    static boolean habitat(ServerLevel level,BlockPos pos) {
        return AfterfallConfig.ALPHA1_OUTBREAK.get() && AfterfallConfig.COLONY_PLANTS.get()
                && level.dimension()==Level.OVERWORLD && level.canSeeSky(pos)
                && OutbreakCalendar.day(level.getDayTime())>=18 && !level.hasNearbyAlivePlayer(pos.getX(),pos.getY(),pos.getZ(),32)
                && level.getEntitiesOfClass(Survivor.class,new AABB(pos).inflate(24)).isEmpty()
                && level.getEntitiesOfClass(Mob.class,new AABB(pos).inflate(18),e->e instanceof ColonyPlant || e instanceof Gutmaw).size()<4;
    }
    boolean sun() { return getType()==Population.SUNVEIL.get(); }
    int wounds() { return entityData.get(CUTS); }
    boolean lost(int part) { return (wounds() & (1<<part))!=0; }
    int petals() { return 12-Integer.bitCount(wounds()&4095); }
    int charge() { return entityData.get(LIGHT); }
    float tilt() { return entityData.get(TILT); }
    int interval() { return PERIOD+10*Integer.bitCount(wounds()&6); }
    int elapsed() {
        long t=entityData.get(START);
        return t<0?-1:(int)(level().getGameTime()-t);
    }
    boolean functional() { return isAlive() && !lost(STEM) && !lost(BULB) && !lost(sun()?DISK:LAUNCHER); }
    void injured(int mask) {
        int added=mask&~wounds();
        if ((added&(1<<STEM))!=0) entityData.set(SEVERED,level().getGameTime());
        entityData.set(CUTS,mask);
        if (!sun()) {
            for (int i=0;i<3;i++) if ((added & 1<<i)!=0) regrowth[i]=160;
            if ((added & 1<<STEM)!=0) stemDelay=200;
            if (wait>0) wait+=10*Integer.bitCount(added&6);
        }
        if (!functional()) cancel();
        if (lost(BULB) || (mask&ROOTS)==ROOTS) setHealth(0);
    }
    private void cancel() {
        aim=null;
        java.util.Arrays.fill(patients,null);
        entityData.set(START,-1L);
        entityData.set(TILT,0F);
    }
    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt("afterfall:PlantWounds",wounds());
        tag.putInt("afterfall:Daylight",charge());
        tag.putInt("afterfall:StalkDelay",stemDelay);
        if (!sun()) tag.putIntArray("afterfall:PodTimers",regrowth);
        tag.putInt("afterfall:PlantWait",wait);
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        entityData.set(CUTS,tag.getInt("afterfall:PlantWounds")&(sun()?MASK:MASK&~4092));
        if (tag.contains("afterfall:Daylight")) entityData.set(LIGHT,Mth.clamp(tag.getInt("afterfall:Daylight"),0,MAX_LIGHT));
        stemDelay=Mth.clamp(tag.getInt("afterfall:StalkDelay"),0,200);
        int[] timers=tag.getIntArray("afterfall:PodTimers");
        for (int i=0;i<3;i++) {
            int delay=i<timers.length?timers[i]:tag.getInt("afterfall:BudDelay");
            regrowth[i]=lost(i)?Mth.clamp(delay,1,160):0;
        }
        wait=Mth.clamp(tag.getInt("afterfall:PlantWait"),0,PULSE);
        cancel();
    }
    static boolean prey(LivingEntity e) {
        if (!e.isAlive() || e.isRemoved() || e.isSpectator() || e instanceof Bloom || e instanceof ColonyPlant || e instanceof Gutmaw
                || e instanceof Player p && p.isCreative()) return false;
        return (e instanceof Player || e instanceof Mob) && !FieldRescue.down(e);
    }
    private boolean inReach(LivingEntity e,double radius) {
        return e.level()==level() && distanceToSqr(e)<=radius*radius;
    }
    private static Vec3 chest(LivingEntity e) { return e.position().add(0,e.getBbHeight()*.56,0); }
    private Vec3 crown() { return position().add(0,sun()?2.02:HEIGHT,0); }
    private void turn(LivingEntity e) {
        float angle=(float)(Math.atan2(getZ()-e.getZ(),getX()-e.getX())*180/Math.PI+90);
        float rot=Mth.approachDegrees(getYRot(),angle,18);
        setYRot(rot); setYHeadRot(rot); setYBodyRot(rot);
    }
    private boolean targetable(LivingEntity e) {
        return prey(e) && inReach(e,16) && FieldOps.clear(level(),crown(),chest(e),this);
    }
    private void regrow() {
        if (lost(STEM)) {
            if (--stemDelay<=0) entityData.set(CUTS,wounds()&~(1<<STEM));
            return;
        }
        for (int i=0;i<3;i++) {
            if (lost(i) && --regrowth[i]<=0) entityData.set(CUTS,wounds()&~(1<<i));
        }
    }
    private void attack() {
        if (aim==null && wait==0 && tickCount%5==0) {
            aim=level().getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(16),this::targetable)
                    .stream().min(Comparator.comparingDouble(e->distanceToSqr(e))).orElse(null);
            if (aim==null) return;
            entityData.set(START,level().getGameTime());
            wait=interval();
        }
        if (aim==null) {
            if (elapsed()>WINDUP+9) cancel();
            return;
        }
        if (!targetable(aim)) { cancel(); return; }
        turn(aim);
        Vec3 to=chest(aim).subtract(crown());
        entityData.set(TILT,(float)Math.atan2(-to.y,to.horizontalDistance()));
        int t=elapsed();
        if (t<WINDUP && t%4==0) playSound(SoundEvents.BAMBOO_BREAK,1.15F,.82F+t*.066F);
        if (t>=WINDUP) {
            // Shorten the launch offset at point-blank range so the pea cannot start behind its victim.
            Vec3 start=crown().add(to.normalize().scale(Math.min(EXIT,to.length()*.66)));
            if (FieldOps.clear(level(),crown(),start,this) && FieldOps.clear(level(),start,chest(aim),this))
                SeedPod.fire(this,start,chest(aim));
            aim=null;
        }
    }
    void collect(boolean sunlight) {
        if (sunlight && !lost(DISK) && !lost(STEM))
            entityData.set(LIGHT,Math.min(MAX_LIGHT,charge()+petals()));
    }
    private boolean healable(LivingEntity e) {
        if (!e.isAlive() || e.isRemoved() || e.getHealth()>=e.getMaxHealth() || !inReach(e,12)) return false;
        if (!(e instanceof Gutmaw || e instanceof ColonyPlant p && !p.sun() || e instanceof Bloom b && !BloomAnatomy.lost(b.wounds(),BloomAnatomy.HEART))) return false;
        return FieldOps.clear(level(),crown(),chest(e),this);
    }
    int healColony() {
        if (!sun() || !functional() || charge()<COST || wait>0 || level().isClientSide) return 0;
        var targets=level().getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(12),this::healable);
        targets.sort(Comparator.comparingDouble(e->e.getHealth()/e.getMaxHealth()));
        int n=Math.min(3,targets.size());
        if (n==0) return 0;
        cancel();
        for(int i=0;i<n;i++) {
            patients[i]=targets.get(i);
            patients[i].heal(2);
        }
        entityData.set(LIGHT,charge()-COST);
        entityData.set(START,level().getGameTime());
        wait=PULSE;
        playSound(SoundEvents.AMETHYST_BLOCK_CHIME,1.35F,.65F);
        return n;
    }
    private static final DustParticleOptions GOLD=new DustParticleOptions(new Vector3f(1,.71F,.09F),.91F);
    private static final DustParticleOptions PALE=new DustParticleOptions(new Vector3f(1,.96F,.46F),.68F);
    private void flow(ServerLevel level) {
        int t=elapsed();
        if (t<0) return;
        if (t>=36) { cancel(); return; }
        if (patients[0]!=null) turn(patients[0]);
        for (var e:patients) {
            if (e==null || !e.isAlive() || !inReach(e,12)) continue;
            var start=crown().add(Vec3.directionFromRotation(0,yBodyRot).scale(.32));
            for(int k=0;k<3;k++) {
                double u=(t+k*.45)%18/18.0;
                var point=start.lerp(chest(e),u).add(0,Math.sin(Math.PI*u)*.54,0);
                level.sendParticles(k==1?PALE:GOLD,point.x,point.y,point.z,1,.025,.04,.02,.01);
            }
        }
    }
    @Override public void tick() {
        super.tick();
        if (!(level() instanceof ServerLevel server) || !isAlive()) return;
        if (wait>0) wait--;
        if (!sun()) regrow();
        if (isNoAi() || !functional()) { if (elapsed()>=0) cancel(); return; }
        if (sun()) {
            if (tickCount%80==0) collect(level().isDay() && !level().isRainingAt(blockPosition())
                    && level().canSeeSky(blockPosition().above(2)));
            if (tickCount%5==0) healColony();
            flow(server);
        } else attack();
    }
}
