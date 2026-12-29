package dev.afterfall;

import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/** Distinct from the humanoid injury mask. Stable two-bit slots in afterfall:knellback_wounds_v1. */
final class KnellbackAnatomy {
    static final int RIGHT_FORK=6, LEFT_FORK=7, JAW=8, HEART=9, GUT=10, COUNT=11;
    static final String KEY="afterfall:knellback_wounds_v1";
    private KnellbackAnatomy() {}

    static int leg(int side,int row) { return (side>0?3:0)+row+1; }
    static int fork(int side) { return side>0?LEFT_FORK:RIGHT_FORK; }
    static int stage(int mask,int slot) { return mask >> (2*slot) & 3; }
    static boolean lost(int mask,int slot) { return stage(mask,slot)==2; }
    static int put(int mask,int slot,int value) {
        return (mask & ~(3 << (slot*2))) | (value << (slot*2));
    }
    static int clean(int mask) {
        int out=0;
        for (int i=0;i<COUNT;i++) if (stage(mask,i)<3) out=put(out,i,stage(mask,i));
        return out;
    }
    static int missing(int mask) {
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
        if (v.y>=center+.38) return fork(side);
        if (v.y<center-.21 || Math.abs(x)>.45 && v.y<center+.27)
            return leg(side,front>.24?-1:front<-.24?1:0);
        if (front>.36) return JAW;
        return front<-.12?GUT:HEART;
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

    static int advance(int mask,int slot,float damage,boolean sharp) {
        if (!Float.isFinite(damage) || damage<2 || lost(mask,slot)) return mask;
        boolean severe=damage>=(slot<JAW?5:6) || stage(mask,slot)==1 && damage>=2.5;
        if (slot<JAW && !sharp) severe=false;
        return put(mask,slot,severe?2:1);
    }

    static void damage(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof Knellback beast) || beast.level().isClientSide || !InfectedAnatomy.enabled()) return;
        var source=event.getSource();
        float amount=event.getNewDamage();
        if (amount<2 || !Float.isFinite(amount)) return;
        int mask=beast.wounds();
        if (source.is(DamageTypeTags.IS_EXPLOSION)) {
            if (amount<8) return;
            var origin=source.getSourcePosition();
            var gap=origin==null?Vec3.ZERO:origin.subtract(beast.position());
            int side=gap.dot(Vec3.directionFromRotation(0,beast.yBodyRot-90))>0?1:-1;
            int row=gap.dot(Vec3.directionFromRotation(0,beast.yBodyRot))>=0?-1:1;
            mask=put(mask,leg(side,row),2);
            if (amount>=12) mask=put(mask,leg(side,0),2);
            if (amount>=16) mask=put(put(mask,fork(side),2),row<0?HEART:GUT,2);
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
