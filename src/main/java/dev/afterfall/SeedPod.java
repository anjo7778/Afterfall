package dev.afterfall;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A single pea with no homing. Clip each step to cover before considering living targets. */
final class SeedPod extends Projectile {
    SeedPod(EntityType<? extends SeedPod> type,Level level) { super(type,level); }
    @Override protected void defineSynchedData(SynchedEntityData.Builder builder) {}

    static void fire(ColonyPlant source,Vec3 start,Vec3 aim) {
        var pod=new SeedPod(Population.SEED_POD.get(),source.level());
        pod.setOwner(source);
        pod.setPos(start);
        pod.setDeltaMovement(aim.subtract(start).normalize().scale(.67));
        source.level().addFreshEntity(pod);
        source.playSound(SoundEvents.SLIME_BLOCK_HIT,1.5F,1.68F);
    }
    @Override public void tick() {
        super.tick();
        Vec3 start=position(), end=start.add(getDeltaMovement());
        if (level().isClientSide) {
            setPos(end);
            level().addParticle(ParticleTypes.SPORE_BLOSSOM_AIR,getX(),getY(),getZ(),0,0,0);
            return;
        }
        if (tickCount>26 || !level().hasChunkAt(blockPosition())) { discard(); return; }
        var block=level().clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,this));
        Vec3 nearest=block.getLocation();
        LivingEntity victim=null;
        for (var e:level().getEntitiesOfClass(LivingEntity.class,getBoundingBox().expandTowards(getDeltaMovement()).inflate(.16),
                ColonyPlant::prey)) {
            var box=e.getBoundingBox().inflate(.09);
            var point=box.contains(start)?start:box.clip(start,nearest).orElse(null);
            if (point!=null && point.distanceToSqr(start)<nearest.distanceToSqr(start)) {
                nearest=point;
                victim=e;
            }
        }
        setPos(nearest);
        if (victim!=null || block.getType()!=HitResult.Type.MISS) {
            if (victim!=null) victim.hurt(damageSources().thrown(this,getOwner()),2);
            var world=(net.minecraft.server.level.ServerLevel)level();
            world.sendParticles(ParticleTypes.ITEM_SLIME,getX(),getY(),getZ(),12,.13,.12,.13,.13);
            playSound(SoundEvents.SLIME_BLOCK_BREAK,.8F,1.55F);
            discard();
        }
    }
}
