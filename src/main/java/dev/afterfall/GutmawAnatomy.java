package dev.afterfall;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/** Coordinates are measured in blocks relative to the trap, +Z towards its prey. */
final class GutmawAnatomy {
    // Keep the original jaw bits so existing wounds survive upgrades.
    static final int UPPER=0, LOWER=1, TONGUE=2, GUT=3, SAC_L=4, SAC_R=5, HEART=6, ROOT=7, COUNT=13;
    static final int GLANDS=(1<<SAC_L)|(1<<SAC_R), MASK=(1<<COUNT)-1;
    static final int DISABLING=(1<<UPPER)|(1<<LOWER)|(1<<GUT)|(1<<HEART);
    static final Vec3 HINGE=new Vec3(0,2.78,-.245);
    static final Vec3 THROAT=HINGE.add(0,0,.29);
    static final Vec3 FOLDED=THROAT.add(0,-.045,.86);

    // All coordinates are in the plant's frame, including when it faces sideways.
    record Head(Vec3 pivot,float tilt) {
        Vec3 move(Vec3 rest) {
            Vec3 relative=rest.subtract(HINGE);
            double c=Math.cos(tilt),s=Math.sin(tilt);
            return pivot.add(relative.x,relative.y*c-relative.z*s,relative.z*c+relative.y*s);
        }
        Head towards(Head end,float f) {
            return new Head(pivot.lerp(end.pivot,f),tilt+(end.tilt-tilt)*f);
        }
    }
    static float ease(float f) {
        f=Math.max(0,Math.min(1,f));
        return f*f*(3-2*f);
    }
    static Vec3 gripPoint(int grip,float t) {
        if (grip==Gutmaw.UPRIGHT) {
            // Catch at the waist, lift clear of the ground, then draw the hips past the lip.
            float lean=ease(t/16), tuck=ease((t-18)/23);
            return HINGE.add(0,-.205+.24*lean,1.66-.25*lean-.65*tuck);
        }
        return HINGE.add(0,.025,1.34-ease(t/10)*.23-ease((t-14)/16)*.62);
    }
    static Head stroke(int phase,float t,double depth,double elevation,int grip) {
        Head ready=new Head(new Vec3(0,2.92,-.62),.17F);
        Head rest=new Head(HINGE,.055F);
        if (phase==Gutmaw.WARN) return rest.towards(ready,ease(t/20));
        Head strike=new Head(new Vec3(0,Math.max(1.35,Math.min(2.32,elevation+.61)),
                Math.min(1.11,Math.max(-.08,depth-.98))),.34F);
        if (phase==Gutmaw.LASH) return ready.towards(strike,ease(t/Gutmaw.STRIKE));
        Head bite=switch(grip) {
            case Gutmaw.UPRIGHT -> new Head(new Vec3(0,1.67,.41),.23F);
            case Gutmaw.LOW -> new Head(new Vec3(0,.99,.68),.22F);
            default -> new Head(new Vec3(0,1.94,.095),.32F);
        };
        if (phase==Gutmaw.REEL)
            return strike.towards(bite,ease(t/(float)Math.max(2,(depth-(grip!=Gutmaw.CHEW_ONLY?2:1.45))/.177)));
        if (phase==Gutmaw.GULP) {
            float up=ease(t/(grip==Gutmaw.UPRIGHT?30:23));
            return bite.towards(new Head(new Vec3(0,2.98,-.21),-.10F),up);
        }
        if (phase==Gutmaw.BITE) {
            float snap=1-Gutmaw.biteGap(t);
            return bite.towards(new Head(new Vec3(0,1.61,.39),.22F),snap);
        }
        return rest;
    }

    // Rotate the carapace and its damage volumes about the same rear hinge.
    static float pitch(int part,float open) {
        return part==UPPER ? -.015F-.56F*open : .01F+.30F*open;
    }
    private static Vec3 jawPoint(int part,float open,double x,double height,double depth) {
        double angle=pitch(part,open), c=Math.cos(angle), s=Math.sin(angle);
        double y=part==UPPER?height:-height;
        return HINGE.add(x/16,(y*c-depth*s)/16,(depth*c+y*s)/16);
    }
    static Vec3 center(int part,float open) {
        if (part>=ROOT) {
            double a=(part-ROOT+.5)*Math.PI/3;
            return new Vec3(.91*Math.sin(a),.17,.91*Math.cos(a));
        }
        return switch(part) {
            case UPPER,LOWER -> jawPoint(part,open,0,part==UPPER?6:4.52,11);
            case TONGUE -> FOLDED;
            case SAC_L,SAC_R -> new Vec3(part==SAC_L?.86:-.86,.77,.41);
            case HEART -> new Vec3(0,.43,.58);
            default -> new Vec3(0,.93,.36);
        };
    }
    static Vec3 world(Gutmaw g,Vec3 v) {
        var front=Vec3.directionFromRotation(0,g.yBodyRot);
        return g.position().add(BloomAnatomy.left(front).scale(v.x)).add(0,v.y,0).add(front.scale(v.z));
    }
    static Vec3 center(Gutmaw g,int part) {
        Vec3 p=center(part,g.openness(0));
        return part<=TONGUE?g.head(0).move(p):p;
    }
    static Vec3 tongue(Head head,Vec3 tip,double f) {
        // Clear the lower lip before wrapping down around close prey.
        Vec3 throat=head.move(THROAT), lip=head.move(FOLDED);
        if (tip.z<=lip.z+.02 && tip.y>=lip.y-.29) return throat.lerp(tip,f);
        double split=.86/(.86+lip.distanceTo(tip));
        if (f<=split) return throat.lerp(lip,f/split);
        double u=(f-split)/(1-split);
        return lip.lerp(tip,u).add(0,-Math.sin(Math.PI*u)*Math.min(.23,tip.z*.074),0);
    }
    static int trace(Gutmaw g,Vec3 from,Vec3 dir) {
        return ray(g,from,dir).part;
    }
    static BloomAnatomy.Ray ray(Gutmaw g,Vec3 from,Vec3 dir) {
        var front=Vec3.directionFromRotation(0,g.yBodyRot);
        var ray=new BloomAnatomy.Ray(BloomAnatomy.local(from.subtract(g.position()),front),BloomAnatomy.local(dir,front));
        ray.part=-1;
        float open=g.openness(0);
        Head head=g.head(0);
        if (!g.lost(TONGUE)) {
            Vec3 tip=g.tip(1);
            for(int i=0;i<=40;i++) ray.sphere(TONGUE,tongue(head,tip,i/40.0),i>=37?.143:.105);
        }
        for(int i=0;i<COUNT;i++) {
            if (i==TONGUE || g.lost(i)) continue;
            Vec3 pos=center(i,open);
            if (i<=LOWER) {
                // Cover the curved lip and flanks, leaving a real channel for tongue shots.
                boolean upper=i==UPPER;
                for(int k=-2;k<=2;k++) {
                    double x=k*4.65;
                    ray.sphere(i,head.move(jawPoint(i,open,x,upper?5.2:4.25,(upper?16:15)-k*k*.96)),upper?.245:.19);
                    ray.sphere(i,head.move(jawPoint(i,open,x,upper?5.7:4,6)),upper?.27:.205);
                    if (upper && Math.abs(k)<2) ray.sphere(i,head.move(jawPoint(i,open,x,9,8)),.208);
                }
            } else if (i>=ROOT) {
                ray.sphere(i,pos,.186);
                ray.sphere(i,pos.multiply(.7,1.86,.7),.175);
            } else if (i==GUT) {
                ray.sphere(i,pos,.31);
                for(int s:new int[]{-1,1}) ray.sphere(i,pos.add(s*.32,0,-.16),.28);
            } else ray.sphere(i,pos,i==HEART?.188:.211);
        }
        return ray;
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
            if (dir.lengthSqr()<1e-8) return;
            var ray=ray(g,from,dir);
            if (ray.best>dir.length() && !(g.getBoundingBox().contains(from)
                    || g.getBoundingBox().clip(from,from.add(dir)).isPresent())) return;
            int id=ray.part;
            if (id>=0) mask|=1<<id;
        }
        if (mask==g.wounds()) return;
        int parts=mask^g.wounds();
        g.injure(mask);
        g.playSound((parts&3)!=0?SoundEvents.BONE_BLOCK_BREAK:SoundEvents.SLIME_BLOCK_BREAK,1.33F,.57F);
    }
}
