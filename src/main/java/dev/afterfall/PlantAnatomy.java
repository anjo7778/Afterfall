package dev.afterfall;

import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

/** Local +Z points out of the crown. Shared by the renderer, projectiles and server hit tests. */
final class PlantAnatomy {
    static final double HEIGHT=1.49, EXIT=.84;
    static final int LAUNCHER=0;
    static Vec3 bore(ColonyPlant p,double depth) {
        return new Vec3(0,HEIGHT-depth*Math.sin(p.tilt()),depth*Math.cos(p.tilt()));
    }
    static final int DISK=12, STEM=13, BULB=14, ROOT=15, COUNT=21;
    static final int MASK=(1<<COUNT)-1, ROOTS=63<<ROOT;
    static Vec3 center(ColonyPlant p,int part) {
        if (part>=ROOT) {
            double a=(part-ROOT+.5)*Math.PI/3;
            return new Vec3(.65*Math.sin(a),.14,.65*Math.cos(a));
        }
        if (part==BULB) return new Vec3(0,.32,.29);
        if (part==STEM) return new Vec3(0,p.sun()?1.05:.8,0);
        if (part==DISK) return new Vec3(0,2.02,.23);
        if (!p.sun()) return switch(part) {
            case LAUNCHER -> bore(p,.27);
            case 1 -> new Vec3(.515,.95,-.06);
            default -> new Vec3(-.515,.95,-.06);
        };
        double a=part*Math.PI/6;
        return new Vec3(.64*Math.sin(a),2.02+.64*Math.cos(a),.12);
    }
    static Vec3 world(ColonyPlant p,Vec3 pos) {
        var front=Vec3.directionFromRotation(0,p.yBodyRot);
        return p.position().add(BloomAnatomy.left(front).scale(pos.x)).add(0,pos.y,0).add(front.scale(pos.z));
    }
    static int trace(ColonyPlant p,Vec3 origin,Vec3 direction) {
        var front=Vec3.directionFromRotation(0,p.yBodyRot);
        var ray=new BloomAnatomy.Ray(BloomAnatomy.local(origin.subtract(p.position()),front),BloomAnatomy.local(direction,front));
        ray.part=-1;
        ray.sphere(BULB,center(p,BULB),.184);
        for(int i=ROOT;i<COUNT;i++) if (!p.lost(i)) {
            var point=center(p,i);
            ray.sphere(i,point,.155);
            ray.sphere(i,point.scale(.74).add(0,.1,0),.13);
        }
        if (!p.lost(STEM)) {
            for(double y=.5;y<(p.sun()?1.95:1.15);y+=.18) ray.sphere(STEM,new Vec3(0,y,0),.175);
            if (p.sun() && !p.lost(DISK)) {
                ray.sphere(DISK,center(p,DISK),.365);
                ray.sphere(DISK,new Vec3(0,2.02,-.05),.32);
            }
            for(int i=0;i<(p.sun()?12:3);i++) if (!p.lost(i)) {
                var point=center(p,i);
                if (p.sun()) {
                    var hub=new Vec3(0,2.02,0);
                    for (double t:new double[]{.69,1,1.23})
                        ray.sphere(i,hub.lerp(point,t),.154);
                } else if (i==LAUNCHER) {
                    ray.sphere(i,bore(p,-.19),.30);
                    ray.sphere(i,bore(p,.08),.36);
                    ray.sphere(i,bore(p,.39),.28);
                    ray.sphere(i,bore(p,.66),.226);
                } else {
                    for (int k=-1;k<=1;k++)
                        ray.sphere(i,point.add(.064*k*(i==1?1:-1),k*.13,k*.04),.148);
                }
            }
        }
        return ray.part;
    }
    static void hit(LivingDamageEvent.Post e) {
        if (!(e.getEntity() instanceof ColonyPlant p) || p.level().isClientSide || p.isRemoved()) return;
        float power=e.getNewDamage();
        var src=e.getSource();
        if (!Float.isFinite(power) || power<2 || src.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        int mask=p.wounds();
        if (src.is(DamageTypeTags.IS_EXPLOSION)) {
            int n=p.sun()?12:3;
            int i=p.getRandom().nextInt(n);
            mask|=1<<i | 1<<(ROOT+i%6);
            if (power>=5) mask|=1<<((i+1)%n);
            if (power>=9) mask|=1<<STEM;
        } else if (InfectedAnatomy.cutting(src)) {
            Vec3 start,dir;
            if (src.getDirectEntity() instanceof Projectile shot) {
                if (shot instanceof Ballistics.Impact b && b.stoppedByPlate) return;
                start=shot.position(); dir=shot.getDeltaMovement();
            } else if (src.getDirectEntity() instanceof Player player) {
                start=player.getEyePosition(); dir=player.getLookAngle().scale(player.entityInteractionRange()+1);
            } else return;
            if (dir.lengthSqr()<1e-8 || !(p.getBoundingBox().contains(start)
                    || p.getBoundingBox().clip(start,start.add(dir)).isPresent())) return;
            int part=trace(p,start,dir);
            if (part>=0) mask|=1<<part;
        }
        if (mask==p.wounds()) return;
        p.injured(mask);
        p.playSound(p.lost(BULB) || p.lost(DISK)?SoundEvents.SLIME_BLOCK_BREAK:SoundEvents.MOSS_BREAK,1.4F,.68F);
    }
}
