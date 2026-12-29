package dev.afterfall;

import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import static dev.afterfall.BloomAnatomy.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.DustParticleOptions;
import org.joml.Vector3f;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Rooted ambush monster. The server owns the pulse clock and all exposure decisions. */
final class Bloom extends Monster {
    static final int WARNING=40, END=140, RESET=280;
    static final double REACH=5;
    private static final EntityDataAccessor<Long> START=SynchedEntityData.defineId(Bloom.class,EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Integer> WOUNDS=SynchedEntityData.defineId(Bloom.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Long> PRIED=SynchedEntityData.defineId(Bloom.class,EntityDataSerializers.LONG);
    private static final String KEY="afterfall:BloomWounds";
    private int recovery;
    int lastClientWounds=-1;
    private static final WeakHashMap<LivingEntity,Long> lastPulse=new WeakHashMap<>();

    Bloom(EntityType<? extends Bloom> type,Level level) { super(type,level); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(START,-1L);
        b.define(WOUNDS,0);
        b.define(PRIED,-1L);
    }
    @Override protected SoundEvent getHurtSound(DamageSource src) { return SoundEvents.MOSS_BREAK; }
    @Override protected SoundEvent getDeathSound() { return SoundEvents.SPORE_BLOSSOM_BREAK; }
    @Override public boolean isPushable() { return false; }
    @Override public int getMaxSpawnClusterSize() { return 1; }

    int wounds() { return entityData.get(WOUNDS); }
    void wounds(int w) { entityData.set(WOUNDS,w&MASK); }
    boolean regenerates() { return AfterfallConfig.BLOOM_REGENERATION.get() && !lost(wounds(),HEART); }
    int sacs() { return pods(wounds()); }
    double radius() { return sacs()==0?0:REACH-(3-sacs()); }
    float opening(float partial) {
        int step=elapsed();
        float t=step+partial;
        float f=step<0?0:Mth.clamp(Math.min(t/WARNING,(END+19-t)/19F),0,1);
        long forced=entityData.get(PRIED);
        if (forced>=0) f=Math.max(f,Mth.clamp((level().getGameTime()-forced+partial)/10F,0,1));
        return f*f*(3-2*f);
    }
    boolean exposed() { return !lost(wounds(),HEART) && opening(0)>=.75F; }
    void struck() {
        recovery=40;
        updateCrown();
    }
    private void updateCrown() {
        boolean force=lost(wounds(),HEART) || Integer.bitCount(wounds()&255)>=2
                || sacs()==0 || getHealth()<=getMaxHealth()*.5F;
        if (force!=(entityData.get(PRIED)>=0))
            entityData.set(PRIED,force?level().getGameTime():-1L);
        if (sacs()==0 && elapsed()>=0) entityData.set(START,-1L);
    }
    @Override public void addAdditionalSaveData(CompoundTag tag) {
        super.addAdditionalSaveData(tag);
        tag.putInt(KEY,wounds());
        tag.putInt("afterfall:BloomRecovery",recovery);
    }
    @Override public void readAdditionalSaveData(CompoundTag tag) {
        super.readAdditionalSaveData(tag);
        wounds(tag.getInt(KEY));
        recovery=Mth.clamp(tag.getInt("afterfall:BloomRecovery"),0,40);
        updateCrown();
    }
    // Keep the fallen plant attached to its roots for twelve seconds. No second death or duplicate drops.
    @Override protected void tickDeath() {
        if (deathTime<239) deathTime++;
        else super.tickDeath();
    }
    private void recover() {
        updateCrown();
        if (exposed() && tickCount%20==0) playSound(SoundEvents.WARDEN_HEARTBEAT,.55F,1.24F);
        if (!regenerates() || getHealth()>=getMaxHealth() || isOnFire()) return;
        if (recovery>0 && --recovery>0) return;
        heal(2);
        recovery=20;
        if (level() instanceof ServerLevel s) s.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                getX(),getY()+1.1,getZ(),5,.32,.39,.32,.005);
    }

    static boolean habitat(ServerLevel level,BlockPos pos) {
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get() || !AfterfallConfig.BLOOM_ENCOUNTERS.get()
                || level.dimension()!=Level.OVERWORLD || OutbreakCalendar.day(level.getDayTime())<18) return false;
        return !level.hasNearbyAlivePlayer(pos.getX(),pos.getY(),pos.getZ(),32)
                && level.getEntitiesOfClass(Survivor.class,new AABB(pos).inflate(32)).isEmpty()
                && level.getEntitiesOfClass(Bloom.class,new AABB(pos).inflate(48)).isEmpty();
    }

    int elapsed() {
        long start=entityData.get(START);
        return start<0?-1:(int)(level().getGameTime()-start);
    }
    Vec3 vent() { return position().add(0,1.56,0); }
    boolean reaches(LivingEntity target,double radius) {
        if (target.level()!=level() || !target.isAlive() || target.isRemoved() || FieldRescue.down(target)
                || !(target instanceof Survivor || target instanceof Player p && !p.isCreative() && !p.isSpectator())) return false;
        Vec3 eye=target.getEyePosition();
        return eye.distanceToSqr(vent())<=radius*radius && FieldOps.clear(level(),vent(),eye,this);
    }
    private boolean sense() {
        boolean triggered=false;
        for (var e:level().getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(6),a->reaches(a,6))) {
            if (e instanceof ServerPlayer player)
                player.displayClientMessage(Component.translatable("message.afterfall.bloom.warn"),true);
            triggered=true;
        }
        return triggered;
    }
    void pulse() {
        if (level().isClientSide || !isAlive() || isRemoved() || sacs()==0) return;
        long time=level().getGameTime();
        for (var actor:level().getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(radius()),a->reaches(a,radius()))) {
            // Overlapping clouds count as one exposure per second for each person.
            Long previous=lastPulse.get(actor);
            if (previous!=null && time-previous<20) continue;
            lastPulse.put(actor,time);
            int left=GasMask.filter(actor);
            if (left<0) {
                actor.addEffect(new MobEffectInstance(MobEffects.WEAKNESS,20,0,false,false,true));
                actor.hurt(damageSources().magic(),2);
            }
            if (actor instanceof ServerPlayer player)
                player.displayClientMessage(Component.translatable("message.afterfall.bloom."+
                        (left<0?"hit":left==0?"empty":"safe"),left),true);
        }
    }
    private static final DustParticleOptions GOLD=new DustParticleOptions(new Vector3f(1,.74F,.12F),1.28F);
    private static final DustParticleOptions LIME=new DustParticleOptions(new Vector3f(.76F,.93F,.21F),1.23F);
    private static final DustParticleOptions HAZE=new DustParticleOptions(new Vector3f(.56F,.73F,.18F),2.11F);
    private void spores(int t) {
        if (t<0 || t>=END || sacs()==0) return;
        boolean active=t>=WARNING;
        for (int i=0;i<(active?4+4*sacs():2);i++) {
            double angle=random.nextDouble()*Math.PI*2;
            double distance=active?(i<5?radius()-.14:Math.sqrt(random.nextDouble())*radius()):.38+random.nextDouble()*.49;
            double height=active?(i<5?.23:random.nextDouble()*1.89+.23):1.58+random.nextDouble()*.94;
            double dx=Math.sin(angle),dz=Math.cos(angle);
            Vec3 at=position().add(distance*dx,height,distance*dz);
            if (active && !FieldOps.clear(level(),vent(),at,this)) continue;
            level().addParticle(!active || i%3==0?GOLD:i<5 || i%4==0?HAZE:LIME,at.x,at.y,at.z,dx*.034,.018,dz*.034);
        }
    }
    @Override public void tick() {
        super.tick();
        if (!isAlive()) return;
        if (level().isClientSide) { spores(elapsed()); return; }
        recover();
        int t=elapsed();
        if (isNoAi() || sacs()==0 || t>=RESET) {
            if (t>=0) entityData.set(START,-1L);
            return;
        }
        if (t<0) {
            if (tickCount%5==0 && sense()) {
                entityData.set(START,level().getGameTime());
                playSound(SoundEvents.SNIFFER_SNIFFING,1.5F,.57F);
            }
        } else if (t<WARNING) {
            if (t%10==0) playSound(SoundEvents.SPORE_BLOSSOM_HIT,1.4F,.62F+t*.027F);
        } else if (t<END && (t-WARNING)%20==0) {
            playSound(SoundEvents.FIRE_EXTINGUISH,.67F,t==WARNING?.62F:.86F);
            pulse();
        } else if (t==END) playSound(SoundEvents.AZALEA_BREAK,.85F,.69F);
    }
    @Override public void die(DamageSource src) {
        if (!dead && level() instanceof ServerLevel s) {
            entityData.set(START,-1L);
            s.sendParticles(ParticleTypes.CRIMSON_SPORE,getX(),getY()+1.6,getZ(),45,.51,.59,.51,.05);
        }
        super.die(src);
    }
}
