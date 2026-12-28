package dev.afterfall.client;

import net.minecraft.client.model.geom.ModelPart;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static net.minecraft.util.Mth.*;

/** Foot placement and two-bone inverse kinematics for the articulated rig.
 * Lengths are model pixels. Down is positive Y and forward is negative Z. */
final class Stride {
    private Stride(){}
    static final float LEG=1+RoxyModel.LEG_EXTRA/12;
    static final float FLOOR=24+RoxyModel.LEG_EXTRA, HIP=12, HIP_WIDTH=1.96f;
    static final float ANKLE=4.1f;                       // joint height inside the unscaled calf
    static final float THIGH=6*LEG, SHIN=ANKLE*LEG, FOOT=(6.03f-ANKLE)*LEG;
    static final float TOE=2.5f, HEEL=1.7f, REACH=.988f*(THIGH+SHIN);

    /** along: travel ahead of the hip. pitch: positive raises the heel. grip: 1 while it bears weight. */
    record Foot(float along,float lift,float pitch,float grip){}

    static float ease(float t){t=clamp(t,0,1);return t*t*(3-2*t);}

    static Foot path(float u,float speed,float scale){return path(u,speed,scale,Motion.duty(speed),1,1);}
    /**
     * During stance the foot moves back by exactly the distance the body covers, so
     * it holds one point on the ground. duty is the fraction of the cycle in contact.
     */
    static Foot path(float u,float speed,float scale,float duty,float clearance,float roll){
        float span=Motion.cycle(speed)*scale*duty*16;
        float ahead=.41f,gait=clamp(speed*6.2f,0,1),fast=clamp((speed-.13f)*8,0,1);
        if(u<duty){
            float t=u/duty;
            float strike=-.33f*gait*(1-fast*.62f)*(1-ease(t/.2f));
            float off=(.50f+.46f*fast)*gait*ease((t-.62f)/.38f);
            return new Foot(span*(ahead-t),0,(strike+off)*roll,1);
        }
        float t=(u-duty)/(1-duty);
        // Leave and arrive with the ground's own speed for a clean transfer.
        float slope=-(1-duty)/duty;
        float t2=t*t,t3=t2*t;
        float progress=(t3-2*t2+t)*slope+(3*t2-2*t3)+(t3-t2)*slope;
        float arc=(float)Math.pow(sin(PI*(float)Math.pow(t,.82f)),1.25f);
        float pitch=lerp(ease(t*1.12f),(.50f+.46f*fast)*gait+.42f*fast*sin(PI*Math.min(1,t*1.6f)),-.33f*gait*(1-fast*.62f));
        return new Foot(span*(ahead-1+progress),(1.15f*gait+3.7f*fast)*arc*clearance,pitch*roll,1-ease(Math.min(t,1-t)*5));
    }

    /** Ankle position for a sole pitched about its heel or its toe. Writes (z, height above ground). */
    static void roll(float pitch,Vector3f out){
        float pivot=pitch>0?TOE:-HEEL;
        float s=sin(pitch),c=cos(pitch);
        out.set(0,FOOT*c+pivot*s,-pivot-FOOT*s+pivot*c);
    }

    /** Solve hip and knee so the ankle reaches a target relative to the hip. Returns the leg extension. */
    static float solve(ModelPart leg,float x,float y,float z,float yaw,float footPitch,ModelPart foot){
        float d=clamp(sqrt(x*x+y*y+z*z),4.2f,THIGH+SHIN-.02f),length=sqrt(x*x+y*y+z*z);
        if(length>1e-4f){x*=d/length;y*=d/length;z*=d/length;}
        float bend=PI-(float)Math.acos(clamp((THIGH*THIGH+SHIN*SHIN-d*d)/(2*THIGH*SHIN),-1,1));
        float lag=(float)Math.atan2(SHIN*sin(bend),THIGH+SHIN*cos(bend));
        float s=clamp(z/(d*cos(yaw)),-.985f,.985f),c=sqrt(1-s*s);
        float swing=(float)Math.asin(s);
        leg.yRot=yaw;
        leg.zRot=(float)(Math.atan2(y,x)-Math.atan2(c,s*sin(yaw)));
        leg.xRot=swing-lag;
        var knee=leg.getChild("knee");
        knee.setRotation(bend,0,0);
        if(foot!=null)foot.setRotation(clamp(footPitch-leg.xRot-bend,-1.05f,1.05f),0,clamp(-leg.zRot,-.42f,.42f));
        return d/(THIGH+SHIN);
    }

    /** Left and right values for the parts of a gait that an injury can change. */
    record Walker(float[] duty,float[] clearance,float[] roll,float[] splay,float pace,float drop,float width){
        static Walker even(float speed,float drop){
            float d=Motion.duty(speed);
            return new Walker(new float[]{d,d},new float[]{1,1},new float[]{1,1},new float[]{.10f,.10f},1,drop,1);
        }
    }

    // Both rendering and terrain queries use this point before the heel/toe roll.
    record Placement(Foot path,float x,float z){}
    static Placement placement(Walker w,int i,float phase,float speed,float ahead,float aside,float move,float turned){
        int s=i==0?-1:1;
        var f=path(phase,speed,w.pace*Motion.sidestep(aside)/RoxyModel.SCALE,w.duty[i],w.clearance[i],w.roll[i]);
        float restX=s*2.95f*w.width,restZ=s<0?-.72f:.55f;
        float px=restX*cos(turned)+restZ*sin(turned),pz=restZ*cos(turned)-restX*sin(turned);
        float x=lerp(move,px,s*(1.75f*w.width+3*Math.abs(aside))+f.along()*aside);
        // Legs pass each other during a sidestep, they do not cross through.
        return new Placement(f,s*Math.max(.9f,s*x),lerp(move,pz,-f.along()*ahead));
    }

    /**
     * Plant both feet, then lower the pelvis until the loaded legs reach the ground.
     * Leaves the hips in out. floor is the walking surface in model space.
     */
    static void walk(RoxyModel<?> m,Motion mo,Walker w,float floor,float age,Vector3f out){
        float speed=mo.speed(),move=mo.at(mo.move),run=mo.at(mo.run),crouch=mo.at(mo.crouch),air=mo.at(mo.air);
        float ahead=speed<.004f?1:mo.forward.at(mo.partial)/speed,aside=speed<.004f?0:mo.side.at(mo.partial)/speed;
        float left=cos(2*PI*mo.cyclePosition(1));
        float pelvis=move*(.10f+.09f*run)*left*ahead;
        float shift=.62f*move*(1-.45f*run)*cos(2*PI*(mo.cyclePosition(1)-w.duty[1]*.5f))+.42f*(1-move)*sin(age*.019f);
        var ankle=new Vector3f();
        float[] x=new float[2],y=new float[2],z=new float[2],pitch=new float[2],yaw=new float[2];
        float hip=HIP+.32f+w.drop+3.3f*crouch+.45f*run+1.75f*mo.at(mo.squash);
        // Low through mid-stance, high as the body leaves the ground.
        hip+=(.18f*move+.62f*run)*cos(4*PI*(mo.cyclePosition(1)-w.duty[1]*.5f));
        float backs=1.7f*crouch;
        for(int i=0;i<2;i++){
            int s=i==0?-1:1;
            float turned=mo.at(mo.pivot[i]);
            var sole=placement(w,i,mo.cyclePosition(s),speed,ahead,aside,move,turned);
            var f=sole.path();
            pitch[i]=f.pitch()*move*ahead;
            x[i]=sole.x();
            roll(pitch[i],ankle);
            z[i]=sole.z()+ankle.z;
            float ground=floor-mo.at(mo.height[i])*16/RoxyModel.SCALE;
            y[i]=ground-ankle.y-f.lift()*move-1.5f*mo.at(mo.lift[i]);
            yaw[i]=-s*lerp(move,w.splay[i]+.06f,w.splay[i]*.5f)+turned;
            float grip=lerp(move,1,f.grip())*(1-air);
            float hx=s*HIP_WIDTH*cos(pelvis)+shift,hz=backs-s*HIP_WIDTH*sin(pelvis);
            float dx=x[i]-hx,dz=z[i]-hz;
            float need=y[i]-sqrt(Math.max(20,REACH*REACH-dx*dx-dz*dz));
            hip+=Math.max(0,need-hip)*grip;
        }
        float rise=ease(mo.at(mo.fall)*2.6f+.18f);
        for(int i=0;i<2;i++){
            int s=i==0?-1:1;
            var leg=s<0?m.rightLeg:m.leftLeg;
            leg.x=s*HIP_WIDTH*cos(pelvis)+shift;
            leg.y=hip;
            leg.z=backs-s*HIP_WIDTH*sin(pelvis);
            float dx=x[i]-leg.x,dy=y[i]-hip,dz=z[i]-leg.z,p=pitch[i];
            if(air>0){
                // Drive one knee on the way up, then let both feet search for the ground.
                boolean lead=s>0;
                float ax=s*.5f,ay=lerp(rise,lead?12.4f:11.5f,lead?9.2f:12.2f);
                float az=lerp(rise,lead?-2.6f:2.9f,lead?-5.4f:4.9f)*(.55f+.45f*Math.max(move,.35f));
                dx=lerp(air,dx,ax);dy=lerp(air,dy,ay);dz=lerp(air,dz,az);
                p=lerp(air,p,lerp(rise,lead?.18f:.52f,lead?.42f:.98f));
            }
            solve(leg,dx,dy,dz,yaw[i],p,m.feet[i]);
        }
        out.set(shift,hip,backs);
    }

    /** Rotate a torso-mounted joint with the trunk, so shoulders and neck never drift off it. */
    static void attach(ModelPart part,ModelPart body,float x,float y,float z,Matrix4f work,Vector3f point){
        work.identity().rotateZYX(body.zRot,body.yRot,body.xRot);
        work.transformPosition(point.set(x,y,z));
        part.x=body.x+point.x;part.y=body.y+point.y;part.z=body.z+point.z;
    }
    /** Place the trunk so that its base stays on the pelvis. */
    static void seat(ModelPart body,float hipX,float hipY,float hipZ,Matrix4f work,Vector3f point){
        work.identity().rotateZYX(body.zRot,body.yRot,body.xRot);
        work.transformPosition(point.set(0,HIP,0));
        body.x=hipX-point.x;body.y=hipY-point.y;body.z=hipZ-point.z;
    }
}
