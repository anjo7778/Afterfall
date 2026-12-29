package dev.afterfall;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import dev.afterfall.AfterfallRagdoll.Point;
import static dev.afterfall.AfterfallRagdoll.link;
import static dev.afterfall.InfectedAnatomy.Part.*;

/** Shoulder, elbow, carpus and pad in front. Hip, stifle, hock and pad behind. */
final class HoundRig {
    private final AfterfallRagdoll body;
    private final Leg[] limbs=new Leg[4];
    private final int fall;
    private float y=10,oldY=y,velocity,tilt,oldTilt,bank,oldBank;
    HoundRig(AfterfallRagdoll body,int mask) {
        this.body=body;
        fall=LEFT_ARM.destroyed(mask) || LEFT_LEG.destroyed(mask)?1:-1;
        for(int s=-1;s<=1;s+=2) for(int row=-1;row<=1;row+=2)
            if (!part(s,row).destroyed(mask)) limbs[index(s,row)]=new Leg(s,row);
    }
    static InfectedAnatomy.Part part(int s,int row) {
        return row<0?(s>0?LEFT_ARM:RIGHT_ARM):(s>0?LEFT_LEG:RIGHT_LEG);
    }
    private static int index(int s,int row) { return (s>0?2:0)+(row>0?1:0); }
    Leg leg(int s,int row) { return limbs[index(s,row)]; }
    float height(float t) { return Mth.lerp(t,oldY,y); }
    float roll(float t) { return Mth.lerp(t,oldBank,bank); }
    float pitch(float t) { return Mth.lerp(t,oldTilt,tilt); }
    Vec3 joint(int s,int row,float t) {
        return new Vec3(s*3.56,1,row*7).xRot(-pitch(t)).zRot(-roll(t)).add(0,height(t),0);
    }
    void rest() {
        y=oldY=17.95F;
        velocity=tilt=oldTilt=0;
        bank=oldBank=fall*1.24F;
        for (var l:limbs) if(l!=null) l.reset();
    }
    double tick(float grip) {
        oldY=y; oldTilt=tilt; oldBank=bank;
        float floor=17.95F-grip*2.74F;
        velocity=Math.min(3,velocity+.68F);
        y+=velocity;
        if (y>floor) { y=floor; velocity=velocity>.9F?-velocity*.18F:0; }
        bank=Mth.lerp(.24F,bank,fall*(1.24F-.54F*grip));
        tilt=Mth.lerp(.32F,tilt,-.29F*grip);
        double motion=Math.abs(y-oldY)+Math.abs(bank-oldBank)+Math.abs(tilt-oldTilt);
        for (var l:limbs) if (l!=null) motion+=l.solve(grip);
        return motion;
    }
    final class Leg {
        final Point root,knee,hock,paw;
        final int s,row;
        Leg(int side,int row) {
            this.s=side; this.row=row;
            root=body.new Point(joint(s,row,1),Vec3.ZERO,1);
            knee=body.new Point(new Vec3(s*4.6,16,row*5),new Vec3(s*.34,0,row*.15),1.62);
            hock=body.new Point(new Vec3(s*4.8,19.6,row*8),Vec3.ZERO,1.21);
            paw=body.new Point(new Vec3(s*5,22.56,row*8-1),Vec3.ZERO,1.14);
        }
        private Vec3 target(double reach,double z) {
            return new Vec3(-fall*reach+s*2.49,21.3+s*fall*.88,z);
        }
        void reset() {
            root.place(joint(s,row,1));
            knee.place(target(5,row*5.5));
            hock.place(target(9,row*9.6));
            paw.place(target(13.5,row*11));
            constrain();
            knee.place(knee.next); hock.place(hock.next); paw.place(paw.next);
        }
        private void limit(Point p) {
            if (p.next.y>24-p.radius) p.next=new Vec3(p.next.x,24-p.radius,p.next.z);
        }
        private void constrain() {
            for(int i=0;i<10;i++) {
                link(root,knee,Vec3.ZERO,row<0?5.84:6.39,0);
                link(knee,hock,Vec3.ZERO,row<0?5.2:5.72,.34);
                link(hock,paw,Vec3.ZERO,row<0?3.9:4.58,.47);
                limit(knee); limit(hock); limit(paw);
            }
        }
        double solve(float grip) {
            root.place(joint(s,row,1));
            knee.predict(); hock.predict(); paw.predict();
            knee.spring(target(5,row*5.5+grip),.23);
            hock.spring(target(9,row*9.6+grip*2),.14);
            paw.spring(target(13.5,row*11+grip*4),.085);
            constrain();
            return knee.commit()+hock.commit()+paw.commit();
        }
    }
}
