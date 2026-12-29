package dev.afterfall;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/** Two bits per zone. Keep the original eleven slots in their existing integer on disk. */
final class KnellbackAnatomy {
    static final int RIGHT_FORK=6, LEFT_FORK=7, JAW=8, HEART=9, GUT=10;
    static final int RIGHT_LUNG=11, LEFT_LUNG=12, RIGHT_SAC=13, LEFT_SAC=14,
            NERVE=15, STOMACH=16, RESERVE=17, SPINE=18, COUNT=19;
    private static final String ORGANS="afterfall:knellback_organs_v1";
    private static final int BASE_BITS=22, BASE_MASK=(1<<BASE_BITS)-1;
    static final String KEY="afterfall:knellback_wounds_v1";
    private KnellbackAnatomy() {}

    static int leg(int side,int row) { return (side>0?3:0)+row+1; }
    static int fork(int side) { return side>0?LEFT_FORK:RIGHT_FORK; }
    static int lung(int side) { return side>0?LEFT_LUNG:RIGHT_LUNG; }
    static int sac(int side) { return side>0?LEFT_SAC:RIGHT_SAC; }
    static int stage(long mask,int slot) { return (int)(mask >>> (2*slot) & 3); }
    static boolean lost(long mask,int slot) { return stage(mask,slot)==2; }
    static long put(long mask,int slot,int value) {
        return (mask & ~(3L << (slot*2))) | ((long)(value&3) << (slot*2));
    }
    static long clean(long mask) {
        long out=0;
        for (int i=0;i<COUNT;i++) if (stage(mask,i)<3) out=put(out,i,stage(mask,i));
        return out;
    }
    static void write(CompoundTag tag,long mask) {
        tag.putInt(KEY,(int)mask & BASE_MASK);
        tag.putInt(ORGANS,(int)(mask >>> BASE_BITS));
    }

    static long read(CompoundTag tag) {
        return clean((tag.getInt(KEY)&BASE_MASK) | ((long)tag.getInt(ORGANS)<<BASE_BITS));
    }

    static int missing(long mask) {
        int n=0;
        for (int i=0;i<6;i++) if (lost(mask,i)) n++;
        return n;
    }

    // Project the impact on the body axes. The tips of the display forks are outside the hitbox.
    static int locate(Knellback beast,Vec3 hit) {
        Vec3 v=hit.subtract(beast.position());
        double x=v.dot(Vec3.directionFromRotation(0,beast.yBodyRot-90));
        double front=v.dot(Vec3.directionFromRotation(0,beast.yBodyRot));
        int side=x>0?1:-1;
        double center=switch(beast.state()) {
            case Knellback.WARN -> .85;
            case Knellback.RECOVER -> .51;
            case Knellback.RUSH -> .62;
            default -> .72;
        };
        double dy=v.y-center;
        // High midline shots split at the neck. The outer high band belongs to the forks.
        if (dy>=.38) {
            if (Math.abs(x)<.17) return front>.18?NERVE:SPINE;
            return fork(side);
        }
        if (dy<-.21 || Math.abs(x)>.47 && dy<-.065)
            return leg(side,front>.24?-1:front<-.24?1:0);
        if (front>.36 && Math.abs(x)<.24) return dy>.13?NERVE:JAW;
        if (front>.10 && Math.abs(x)>=.24) return dy>.145?sac(side):lung(side);
        if (front>.36) return JAW;
        if (front<-.12) {
            if (Math.abs(x)<.17 && dy>.16) return SPINE;
            if (front>-.37 && dy>.055) return RESERVE;
            if (front>-.37 || dy<-.005) return STOMACH;
            return GUT;
        }
        return HEART;
    }

    private static Vec3 entry(Knellback beast,DamageSource source) {
        Vec3 start,delta;
        if (source.getDirectEntity() instanceof Ballistics.Impact hit && hit.stoppedByPlate) return null;
        if (source.getDirectEntity() instanceof Projectile projectile) {
            start=projectile.position();
            delta=projectile.getDeltaMovement();
        } else if (source.getDirectEntity() instanceof Player player) {
            start=player.getEyePosition();
            delta=player.getLookAngle().scale(player.entityInteractionRange()+1);
        } else return null;
        var box=beast.getBoundingBox();
        return box.contains(start)?start:box.clip(start,start.add(delta)).orElse(null);
    }

    static long advance(long mask,int slot,float damage,boolean sharp) {
        if (!Float.isFinite(damage) || damage<2 || lost(mask,slot)) return mask;
        boolean severe=damage>=(slot<JAW?5:6) || stage(mask,slot)==1 && damage>=2.5;
        if (slot<JAW && !sharp) severe=false;
        return put(mask,slot,severe?2:1);
    }

    // NeoForge publishes final injury damage before the death event. A hit that destroys
    // the reserve itself therefore cannot consume it again to escape death.
    static void lastBeat(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity() instanceof Knellback k) || k.level().isClientSide
                || k.isRemoved() || !InfectedAnatomy.enabled() || lost(k.wounds(),RESERVE)) return;
        var src=event.getSource();
        if (src.is(DamageTypeTags.BYPASSES_INVULNERABILITY) || src.is(DamageTypeTags.BYPASSES_ARMOR)) return;
        if (!(src.getDirectEntity() instanceof LivingEntity || src.getDirectEntity() instanceof Projectile
                || src.is(DamageTypeTags.IS_EXPLOSION))) return;
        event.setCanceled(true);
        k.spendReserve();
    }

    static void damage(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof Knellback beast) || beast.level().isClientSide || !InfectedAnatomy.enabled()) return;
        var source=event.getSource();
        float amount=event.getNewDamage();
        if (amount<2 || !Float.isFinite(amount)) return;
        long mask=beast.wounds();
        if (source.is(DamageTypeTags.IS_EXPLOSION)) {
            if (amount<8) return;
            var origin=source.getSourcePosition();
            var gap=origin==null?Vec3.ZERO:origin.subtract(beast.position());
            int side=gap.dot(Vec3.directionFromRotation(0,beast.yBodyRot-90))>0?1:-1;
            int row=gap.dot(Vec3.directionFromRotation(0,beast.yBodyRot))>=0?-1:1;
            mask=put(mask,leg(side,row),2);
            if (amount>=12) mask=put(mask,leg(side,0),2);
            if (amount>=16) mask=put(put(mask,fork(side),2),row<0?HEART:GUT,2);
            if (amount>=14) mask=put(mask,row<0?lung(side):STOMACH,2);
            if (amount>=18) mask=put(mask,row<0?sac(side):SPINE,2);
            if (amount>=21) mask=put(mask,leg(-side,row),2);
        } else {
            if (source.is(DamageTypeTags.BYPASSES_ARMOR)) return;
            var hit=entry(beast,source);
            if (hit==null) return;
            mask=advance(mask,locate(beast,hit),amount,InfectedAnatomy.cutting(source));
        }
        if (mask!=beast.wounds()) beast.wounds(mask);
    }
}
