package dev.afterfall;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import dev.afterfall.AfterfallRagdoll.Point;
import static dev.afterfall.AfterfallRagdoll.link;
import static dev.afterfall.KnellbackAnatomy.*;

/** Six three-link legs with individual contacts. All coordinates are in the native model's pixels. */
final class KnellbackRig {
    final Leg[] legs=new Leg[6];
    private final AfterfallRagdoll owner;
    private final float lean;
    private float y=12.5F, oldY=y, pitch, oldPitch, roll, oldRoll, speed;

    KnellbackRig(AfterfallRagdoll body,long mask) {
        owner=body;
        int balance=0;
        for (int s:new int[]{-1,1}) for (int row=-1;row<=1;row++) {
            int slot=leg(s,row);
            if (lost(mask,slot)) balance+=s;
            else legs[slot]=new Leg(s,row);
        }
        lean=balance==0?.09F:Math.signum(balance)*.16F;
    }

    float height(float partial) { return Mth.lerp(partial,oldY,y); }
    float pitch(float partial) { return Mth.lerp(partial,oldPitch,pitch); }
    float roll(float partial) { return Mth.lerp(partial,oldRoll,roll); }

    // The renderer rotates around X and then Z in model space.
    Vec3 hip(int side,int row,float partial) {
        return new Vec3(side*4,0,row*6).xRot(-pitch(partial)).zRot(-roll(partial)).add(0,height(partial),0);
    }

    void rest() {
        y=oldY=19.1F;
        roll=oldRoll=lean;
        speed=pitch=oldPitch=0;
        for (var leg:legs) if (leg!=null) leg.reset();
    }

    double tick(float grip) {
        oldY=y;
        oldPitch=pitch;
        oldRoll=roll;
        float floor=19.1F-3.35F*grip;
        speed=Math.min(3,speed+.87F);
        y+=speed;
        if (y>floor) {
            y=floor;
            speed=speed>.95F?-speed*.24F:0;
        }
        pitch=Mth.lerp(.38F,pitch,-.32F*grip);
        roll=Mth.lerp(.34F,roll,lean*(1-.75F*grip));
        double motion=Math.abs(oldY-y)+Math.abs(oldPitch-pitch);
        for (var leg:legs) if (leg!=null) motion+=leg.solve(grip);
        return motion;
    }

    final class Leg {
        final int side,row;
        final Point root,knee,ankle,claw;
        final double upper,lower,tip;
        Leg(int s,int i) {
            side=s; row=i;
            double x=s*(i==0?14:10);
            double toe=x+s*(i<0?2.7:-1.3);
            root=owner.new Point(hip(s,i,1),Vec3.ZERO,1);
            knee=owner.new Point(new Vec3(x,y-(i<0?8:4),i*9),new Vec3(.47*s,.32,.14*i),2);
            ankle=owner.new Point(new Vec3(toe-s*2,19,i*13+2.4),Vec3.ZERO,1.2);
            claw=owner.new Point(new Vec3(toe,23,i*13),Vec3.ZERO,1);
            upper=knee.pos.distanceTo(root.pos);
            lower=knee.pos.distanceTo(ankle.pos);
            tip=ankle.pos.distanceTo(claw.pos);
        }
        void reset() {
            root.place(hip(side,row,1));
            knee.place(new Vec3(side*(row==0?14:11),16,row*10));
            ankle.place(new Vec3(side*12,21,row*15+6));
            claw.place(ankle.pos.add(side*2,2,-3));
            for (int i=0;i<12;i++) constrain();
            for (var p:java.util.List.of(knee,ankle,claw)) p.place(p.next);
        }
        void constrain() {
            link(root,knee,Vec3.ZERO,upper,0);
            link(knee,ankle,Vec3.ZERO,lower,.32);
            link(ankle,claw,Vec3.ZERO,tip,.46);
            limit(knee); limit(ankle); limit(claw);
        }
        private void limit(Point p) {
            var v=p.next;
            // Opposite legs cannot pass through the carapace or the floor.
            p.next=new Vec3(side*Math.max(5.75,side*v.x),Math.min(24-p.radius,v.y),v.z);
        }
        double solve(float grip) {
            root.place(hip(side,row,1));
            knee.predict(); ankle.predict(); claw.predict();
            knee.spring(new Vec3(side*(row==0?14:11),y-(row<0?4:2),row*10+grip*2),.19);
            double swept=row*13+7*grip;
            ankle.spring(new Vec3(side*(row==0?18:14),21,swept+4),.12);
            claw.spring(new Vec3(side*(row==0?20:16),23,swept),.067);
            for (int i=0;i<8;i++) constrain();
            return knee.commit()+ankle.commit()+claw.commit();
        }
    }
}
