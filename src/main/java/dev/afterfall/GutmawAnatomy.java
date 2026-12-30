package dev.afterfall;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/** Coordinates are measured in blocks relative to the trap, +Z towards its prey. */
final class GutmawAnatomy {
    static final int LEFT=0, RIGHT=1, TONGUE=2, GUT=3, SAC_L=4, SAC_R=5, HEART=6, ROOT=7, COUNT=13;
    static final int GLANDS=(1<<SAC_L)|(1<<SAC_R), MASK=(1<<COUNT)-1;
    static final int DISABLING=(1<<LEFT)|(1<<RIGHT)|(1<<GUT)|(1<<HEART);
    static final Vec3 THROAT=new Vec3(0,1.46,.21);
    static Vec3 center(int part,float open) {
        if (part>=ROOT) {
            double a=(part-ROOT+.5)*Math.PI/3;
            return new Vec3(.91*Math.sin(a),.17,.91*Math.cos(a));
        }
        return switch(part) {
            case LEFT,RIGHT -> new Vec3((part==LEFT?1:-1)*(.315+.53*open),1.72,.59-.26*open);
            case TONGUE -> new Vec3(0,1.39,.66);
            case SAC_L,SAC_R -> new Vec3(part==SAC_L?.86:-.86,.77,.41);
            case HEART -> new Vec3(0,.43,.58);
            default -> new Vec3(0,.93,.36);
        };
    }
    static Vec3 world(Gutmaw g,Vec3 v) {
        var front=Vec3.directionFromRotation(0,g.yBodyRot);
        return g.position().add(BloomAnatomy.left(front).scale(v.x)).add(0,v.y,0).add(front.scale(v.z));
    }
    static Vec3 tongue(Vec3 tip,double f) {
        return THROAT.lerp(tip,f).add(0,-Math.sin(Math.PI*f)*Math.min(.25,tip.z*.085),0);
    }
    static int trace(Gutmaw g,Vec3 from,Vec3 dir) {
        var front=Vec3.directionFromRotation(0,g.yBodyRot);
        var ray=new BloomAnatomy.Ray(BloomAnatomy.local(from.subtract(g.position()),front),BloomAnatomy.local(dir,front));
        ray.part=-1;
        float open=g.openness(0);
        if (!g.lost(TONGUE)) {
            Vec3 tip=g.tip(1);
            for(int i=0;i<=24;i++) ray.sphere(TONGUE,tongue(tip,i/24.0),i>=22?.143:.105);
        }
        for(int i=0;i<COUNT;i++) {
            if (i==TONGUE || g.lost(i)) continue;
            Vec3 pos=center(i,open);
            if (i<=RIGHT) {
                for(int k=-2;k<=2;k++) {
                    double bend=k*k*.037;
                    ray.sphere(i,pos.add((i==LEFT?-1:1)*bend,k*.244,-bend),.239);
                    ray.sphere(i,pos.add(0,k*.216,-.37),.234);
                }
            } else if (i>=ROOT) {
                ray.sphere(i,pos,.186);
                ray.sphere(i,pos.multiply(.7,1.86,.7),.175);
            } else if (i==GUT) {
                ray.sphere(i,pos,.31);
                for(int s:new int[]{-1,1}) ray.sphere(i,pos.add(s*.32,0,-.16),.28);
            } else ray.sphere(i,pos,i==HEART?.188:.211);
        }
        return ray.part;
    }
    static void hit(LivingDamageEvent.Post event) {
        if (!(event.getEntity() instanceof Gutmaw g) || g.level().isClientSide || g.isRemoved()) return;
        float power=event.getNewDamage();
        var src=event.getSource();
        if (!Float.isFinite(power) || power<2 || src.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        int mask=g.wounds();
        if (src.is(DamageTypeTags.IS_EXPLOSION)) {
            int side=g.getRandom().nextInt(2);
            mask|=1<<(ROOT+g.getRandom().nextInt(6));
            if (power>=5) mask|=1<<(SAC_L+side);
            if (power>=9) mask|=1<<TONGUE | 1<<side;
            if (power>=14) mask|=1<<GUT;
        } else if (InfectedAnatomy.cutting(src)) {
            Vec3 from,dir;
            if (src.getDirectEntity() instanceof Projectile p) {
                if (p instanceof Ballistics.Impact b && b.stoppedByPlate) return;
                from=p.position(); dir=p.getDeltaMovement();
            } else if (src.getDirectEntity() instanceof Player p) {
                from=p.getEyePosition(); dir=p.getLookAngle().scale(p.entityInteractionRange()+1);
            } else return;
            if (dir.lengthSqr()<1e-8 || !(g.getBoundingBox().contains(from)
                    || g.getBoundingBox().clip(from,from.add(dir)).isPresent())) return;
            int id=trace(g,from,dir);
            if (id>=0) mask|=1<<id;
        }
        if (mask==g.wounds()) return;
        int parts=mask^g.wounds();
        g.injure(mask);
        g.playSound((parts&3)!=0?SoundEvents.BONE_BLOCK_BREAK:SoundEvents.SLIME_BLOCK_BREAK,1.33F,.57F);
    }
}
