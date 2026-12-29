package dev.afterfall;

import java.util.ArrayList;
import java.util.EnumSet;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class Tactics extends Goal {
    private static final float[] COVER_ANGLES={0,.8F,-.8F,1.55F,-1.55F};
    private final Survivor npc;
    private int volley;
    private int supplies, nextSearch, nextShot, until;
    private LivingEntity focus;
    private Vec3 refuge;

    Tactics(Survivor npc) {
        this.npc=npc;
        setFlags(EnumSet.of(Flag.MOVE,Flag.LOOK));
    }

    void save(CompoundTag tag) { tag.putInt("FieldStock",supplies); }
    void load(CompoundTag tag) { supplies=Math.clamp(tag.getInt("FieldStock"),0,64); }
    int stock() { return supplies; }

    InteractionResult supply(Player player,InteractionHand hand) {
        var held=player.getItemInHand(hand);
        if (!npc.squad.assigned() || !npc.squad.belongs(player) || player.isSpectator()) return InteractionResult.PASS;
        boolean guard=npc.role()==Survivor.GUARD;
        boolean bow=guard && held.is(Items.BOW) && npc.getMainHandItem().isEmpty();
        if (!bow && !(guard && held.is(Items.ARROW)) &&
                !(npc.role()==Survivor.MEDIC && held.is(Afterfall.BANDAGE.get()))) return InteractionResult.PASS;
        if (!player.level().isClientSide) {
            if (bow) {
                npc.setItemSlot(EquipmentSlot.MAINHAND,held.copyWithCount(1));
                npc.setDropChance(EquipmentSlot.MAINHAND,1);
                if (!player.isCreative()) held.shrink(1);
            } else {
                int count=Math.min(64-supplies,held.getCount());
                supplies+=count;
                if (!player.isCreative()) held.shrink(count);
            }
            player.displayClientMessage(Component.literal((guard?"Arrows / ":"Bandages / ")+supplies),true);
        }
        return InteractionResult.sidedSuccess(player.level().isClientSide);
    }

    @Override public boolean canUse() {
        if (!npc.squad.assigned() || Infection.offDuty(npc) || npc.tickCount<nextSearch || supplies==0) return false;
        nextSearch=npc.tickCount+10;
        var level=(ServerLevel)npc.level();
        if (npc.role()==Survivor.GUARD && npc.getMainHandItem().is(Items.BOW)) {
            // A more distant candidate cannot beat a visible one. Keep first-on-tie ordering.
            focus=null;
            double best=324;
            for (var z:level.getEntitiesOfClass(Infected.class,npc.getBoundingBox().inflate(18),Infected::isAlive)) {
                double distance=npc.distanceToSqr(z);
                if (distance<best && npc.hasLineOfSight(z)) {
                    best=distance;
                    focus=z;
                }
            }
            return focus!=null && best>9;
        }
        if (npc.role()==Survivor.MEDIC && !npc.isVehicle()) {
            focus=null;
            float lowest=Float.POSITIVE_INFINITY;
            for (var s:level.getEntitiesOfClass(Survivor.class,npc.getBoundingBox().inflate(10),
                    s -> s!=npc && s.isAlive() && !s.isPassenger() && npc.squad.same(s.squad))) {
                float health=s.getHealth();
                if (health<lowest && health<=s.getMaxHealth()*.5F && npc.hasLineOfSight(s)) {
                    lowest=health;
                    focus=s;
                }
            }
            return focus!=null;
        }
        return false;
    }

    @Override public boolean canContinueToUse() {
        return npc.squad.assigned() && !Infection.offDuty(npc) && focus!=null && focus.isAlive()
                && npc.tickCount<until && supplies>0 && npc.distanceToSqr(focus)<484
                && (focus instanceof Survivor patient ? npc.squad.same(patient.squad) &&
                (!patient.isPassenger() || patient.getVehicle()==npc) : npc.distanceToSqr(focus)>9 && npc.getMainHandItem().is(Items.BOW));
    }

    @Override public void start() {
        until=npc.tickCount+100;
        refuge=null;
        npc.getNavigation().stop();
    }

    @Override public void stop() {
        if (focus!=null && focus.getVehicle()==npc) focus.stopRiding();
        npc.getNavigation().stop();
        focus=null;
    }

    private Vec3 cover(LivingEntity danger) {
        var level=npc.level();
        Vec3 away=npc.position().subtract(danger.position()).multiply(1,0,1).normalize();
        for (float angle:COVER_ANGLES) {
            Vec3 point=npc.position().add(away.yRot(angle).scale(5));
            BlockPos pos=BlockPos.containing(point);
            if (level.hasChunkAt(pos) && level.getBlockState(pos).isAir() && level.getBlockState(pos.above()).isAir()
                    && level.getBlockState(pos.below()).isSolidRender(level,pos.below())
                    && !FieldOps.clear(level,danger.getEyePosition(),point.add(0,1.3,0),npc)) return point;
        }
        return null;
    }

    @Override public void tick() {
        if (focus==null) return;
        npc.getLookControl().setLookAt(focus,30,30);
        var level=(ServerLevel)npc.level();
        if (focus instanceof Survivor patient) {
            if (npc.distanceToSqr(patient)>4 && patient.getVehicle()!=npc) {
                npc.getNavigation().moveTo(patient,1.15);
                return;
            }
            if (patient.getVehicle()!=npc) {
                var threats=new ArrayList<Infected>(1);
                level.getEntities(EntityTypeTest.forClass(Infected.class),npc.getBoundingBox().inflate(9),
                        z -> z.isAlive() && npc.hasLineOfSight(z),threats,1);
                if (!threats.isEmpty()) {
                    refuge=cover(threats.getFirst());
                    if (refuge!=null && patient.startRiding(npc,true))
                        npc.getNavigation().moveTo(refuge.x,refuge.y,refuge.z,1);
                }
            }
            if (patient.getVehicle()==npc && refuge!=null && npc.distanceToSqr(refuge)>3 && until-npc.tickCount>20) return;
            if (patient.getVehicle()==npc) patient.stopRiding();
            if (patient.getHealth()<patient.getMaxHealth()) { patient.heal(6); supplies--; }
            until=0;
            return;
        }
        if (npc.tickCount<nextShot) return;
        nextShot=npc.tickCount+26;
        if (npc.getHealth()<npc.getMaxHealth()*.4 && refuge==null) {
            refuge=cover(focus);
            if (refuge!=null) { npc.getNavigation().moveTo(refuge.x,refuge.y,refuge.z,1.2); return; }
        }
        Vec3 from=npc.getEyePosition(),to=focus.getBoundingBox().getCenter();
        var obstruction=ProjectileUtil.getEntityHitResult(level,npc,from,to,new AABB(from,to).inflate(1),
                e -> e instanceof Survivor || e instanceof Player,.45F);
        if (obstruction!=null || !FieldOps.clear(level,from,to,npc)) {
            Vec3 side=to.subtract(from).multiply(1,0,1).normalize().yRot(npc.getId()%2==0?1.57F:-1.57F);
            npc.getNavigation().moveTo(npc.getX()+side.x*4,npc.getY(),npc.getZ()+side.z*4,1.1);
            return;
        }
        var arrow=new Arrow(level,npc,new ItemStack(Items.ARROW),npc.getMainHandItem());
        var delta=to.subtract(arrow.position());
        arrow.shoot(delta.x,delta.y+delta.horizontalDistance()*.07,delta.z,2.1F,1);
        arrow.pickup=AbstractArrow.Pickup.DISALLOWED;
        if (level.addFreshEntity(arrow)) {
            supplies--;
            if (focus instanceof Infected hostile && hostile.getTarget()!=null && supplies>0 && ++volley<3) nextShot=npc.tickCount+10;
            else volley=0;
            npc.getMainHandItem().hurtAndBreak(1,npc,EquipmentSlot.MAINHAND);
            npc.playSound(SoundEvents.ARROW_SHOOT,1,1);
            ZombieHearing.investigate(level,npc.position(),12);
        }
    }
}
