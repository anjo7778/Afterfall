package dev.afterfall.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static net.minecraft.util.Mth.*;

/** All geometry is relative to the interpolated entity origin (avoid large-world float error).
 * A visual constraint only. Server attack timing, reach and collision stay authoritative. */
final class WorldContact {
    static Matrix4f origin(float yaw,float scale){
        return new Matrix4f().translate(0,1.501f*scale,0).rotateY(PI-yaw*DEG_TO_RAD)
                .scale(-scale/16,-scale/16,scale/16);
    }
    static Matrix4f append(Matrix4f t,ModelPart part){
        return t.translate(part.x,part.y,part.z).rotateZYX(part.zRot,part.yRot,part.xRot);
    }
    static float depth(List<AABB> shapes,float x,float y,float z,float radius){
        float max=0;
        for(int i=0;i<shapes.size();i++){
            var box=shapes.get(i);
            double dx=Math.max(box.minX-x,x-box.maxX);
            double dy=Math.max(box.minY-y,y-box.maxY);
            double dz=Math.max(box.minZ-z,z-box.maxZ);
            max=Math.max(max,radius-(float)Math.max(dx,Math.max(dy,dz)));
        }
        return max;
    }
    private final List<AABB> nearby=new ArrayList<>();
    private final Matrix4f armSpace=new Matrix4f(),hand=new Matrix4f(),bone=new Matrix4f();
    private final Vector3f point=new Vector3f();
    private final float unit;
    private final Matrix4f root;
    WorldContact(Matrix4f root,float unit,List<AABB> boxes){
        this.root=root;this.unit=unit;nearby.addAll(boxes);
    }
    // Look along the centre, palm and outer knuckles in world space. Preserve
    // the crosshair and ease the viewmodel down before a close obstacle.
    static float camera(net.minecraft.client.player.LocalPlayer p,net.minecraft.world.entity.HumanoidArm side,Grip grip,float partial){
        var eye=p.getEyePosition(partial);
        var aim=p.getViewVector(partial);
        float yaw=p.getViewYRot(partial)*DEG_TO_RAD;
        int sign=side==net.minecraft.world.entity.HumanoidArm.RIGHT?-1:1;
        float reach=grip==null?.84f:switch(grip.kind){
            case BLADE,TRIDENT,TOOL,FISHING,BOW,CROSSBOW -> 1.39f;
            default -> 1.04f;
        };
        double best=reach;
        for(int i=0;i<3;i++){
            float lane=sign*i*.145f;
            var start=eye.add(cos(yaw)*lane,i==0?-.08:-.22,sin(yaw)*lane);
            var end=start.add(aim.scale(reach));
            var hit=p.level().clip(new net.minecraft.world.level.ClipContext(start,end,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
            if(hit.getType()!=net.minecraft.world.phys.HitResult.Type.MISS)
                best=Math.min(best,start.distanceTo(hit.getLocation()));
        }
        return proximity((float)best,reach);
    }
    static float proximity(float distance,float limit){
        float t=clamp((limit-distance)/(limit-.36f),0,1);
        return t*t*(3-2*t);
    }
    static WorldContact around(LivingEntity e,float partial,boolean player){
        if(e.isSleeping()||e.isPassenger()||e.isFallFlying()||e.isSwimming()||e.isSpectator())return null;
        var pos=e.getPosition(clamp(partial,0,1));
        float scale=e.getScale()*(player?.9375f:RoxyModel.SCALE);
        float range=(!e.getMainHandItem().isEmpty() || !e.getOffhandItem().isEmpty())?1.68f*scale:scale;
        var bounds=new AABB(pos.x-range,pos.y+.16*scale,pos.z-range,pos.x+range,pos.y+1.29*scale+range,pos.z+range);
        WorldContact contact=null;
        for(var shape:e.level().getBlockCollisions(e,bounds)){
            if(contact==null){
                var transform=origin(rotLerp(partial,e.yBodyRotO,e.yBodyRot),scale);
                if(!player)transform.translate(0,-RoxyModel.LEG_EXTRA,0);
                contact=new WorldContact(transform,scale/16,List.of());
            }
            var list=contact.nearby;
            shape.forAllBoxes((x,y,z,u,v,w)->list.add(new AABB(x-pos.x,y-pos.y,z-pos.z,u-pos.x,v-pos.y,w-pos.z)));
        }
        return contact;
    }
    private float sample(Matrix4f part,float x,float y,float z,float radius){
        part.transformPosition(point.set(x,y,z));
        return depth(nearby,point.x,point.y,point.z,radius*unit);
    }
    private float finger(int index,ModelPart digit){
        boolean thumb=index==4;
        append(bone.set(hand),digit);
        float hit=sample(bone,0,.43f,0,.43f);
        if(!thumb){
            append(bone,digit=digit.getChild("middle"));
            hit=Math.max(hit,sample(bone,0,.25f,0,.34f));
        }
        append(bone,digit.getChild("tip"));
        return Math.max(hit,sample(bone,0,thumb?.57f:.33f,0,.35f));
    }
    private float measure(ModelPart arm,Grip grip){
        ModelPart elbow=arm.getChild("elbow"),wrist=elbow.getChild("wrist");
        append(armSpace.set(root),arm);
        append(armSpace,elbow);
        append(hand.set(armSpace),wrist);
        float hit=sample(armSpace,0,1.9f,0,1.39f);
        hit=Math.max(hit,sample(hand,0,.79f,0,1.22f));
        for(int i=0;i<5;i++)hit=Math.max(hit,finger(i,wrist.getChild(FingerContact.DIGITS[i])));
        if(grip!=null)hit=Math.max(hit,itemDepth(grip.kind,arm.x<0?-1:1));
        return hit;
    }
    // Probe along the shaft and out to the rim. These dimensions use the
    // wrist's model units and the same handedness as Grip.draw.
    float itemDepth(Grip.Kind k,int side){
        float z=k.z,dir=-side;
        float radius=switch(k){
            case SHIELD -> 1.52f;case BLOCK -> 2.19f;case BOW,CROSSBOW -> 1.21f;default -> .86f;
        };
        float best=sample(hand,0,1.47f,z,radius);
        switch(k){
            case SHIELD -> {
                for(int i=-2;i<=2;i++)for(int j=-1;j<=1;j++)
                    best=Math.max(best,sample(hand,i*2.93f,k.y+1.51f,z+j*2.91f,1.26f));
            }
            case TOOL,BLADE,FISHING,ROD,TRIDENT -> {
                float size=switch(k){case TRIDENT -> 18;case FISHING -> 10;case ROD -> 8;default -> 11;};
                for(float x=1.58f;x<size+.64f;x+=1.58f)
                    best=Math.max(best,sample(hand,dir*x,k.y,z,k==Grip.Kind.TOOL && x>7?1.61f:.84f));
            }
            case BOW -> {
                for(int j=-4;j<=4;j++)
                    best=Math.max(best,sample(hand,j*1.72f,1.57f-.245f*j*j,z,.94f));
            }
            case CROSSBOW -> {
                for(int j=1;j<=6;j++)best=Math.max(best,sample(hand,0,j*1.68f,z,.95f));
                for(int j=-3;j<=3;j++)best=Math.max(best,sample(hand,j*1.73f,7.27f,z,1.07f));
            }
            default -> {}
        }
        return best;
    }
    // Project shoulder and head clearance onto the facing direction. Stop the
    // lean at the wall before resolving the two elbows independently.
    float forwardLimit(float x,float y,float reach){
        var a=root.transformPosition(new Vector3f(x,y,0));
        var b=root.transformPosition(new Vector3f(x,y,-reach));
        var from=new net.minecraft.world.phys.Vec3(a.x,a.y,a.z);
        var to=new net.minecraft.world.phys.Vec3(b.x,b.y,b.z);
        float limit=reach;
        for(var box:nearby){
            if(box.contains(from))return 0;
            var hit=box.clip(from,to);
            if(hit.isPresent())limit=Math.min(limit,(float)hit.get().distanceTo(from)/unit);
        }
        return limit;
    }
    void brace(RoxyModel<?> m){
        float gap=Math.min(forwardLimit(0,-3,13),Math.min(forwardLimit(-4,-3,13),forwardLimit(4,-3,13)));
        float retreat=Math.min(8,Math.max(0,5.89f-gap-m.head.z));
        if(retreat<=0)return;
        m.head.z+=retreat;
        m.body.z+=retreat;
        m.body.xRot-=(float)Math.asin(retreat/12);
        m.leftArm.z+=retreat*.86f;
        m.rightArm.z+=retreat*.86f;
    }
    // In a forward reach the palm should meet a tall surface vertically.
    // Solve the two-link chain in the shoulder plane before the collision pass.
    void plant(ModelPart arm,int sign){plant(arm,sign,0,false);}

    void plant(ModelPart arm,int sign,float slide,boolean player){
        if(!player && arm.xRot>-.71f)return;
        float x=arm.x+sign*.62f;
        float wall=forwardLimit(x,arm.y,13);
        if(wall>11 || Math.abs(wall-forwardLimit(x,arm.y-2.25f,13))>.24f)return;
        float span=wall+arm.z-1.39f;
        if(span>9.4f || span<1.45f)return;
        var elbow=arm.getChild("elbow");
        var palm=elbow.getChild("wrist");
        float t=clamp((9.4f-span)/2.55f,0,1);
        t=t*t*(3-2*t);
        float a=elbow.y,b=palm.y;
        // Solve to a vertical target on the plane. During a scrape, changing
        // the target height must not change the depth of the contact.
        float drop=clamp(slide,-2.8f,2.8f);
        float direction=(float)Math.atan2(drop,span);
        float d=clamp(sqrt(span*span+drop*drop),2.55f,a+b-.015f);
        float upper=(float)Math.acos(clamp((d*d+a*a-b*b)/(2*d*a),-1,1));
        float lower=(float)Math.acos(clamp((d*d+b*b-a*a)/(2*d*b),-1,1));
        arm.xRot=lerp(t,arm.xRot,upper+direction-PI*.5f);
        arm.yRot*=1-t;
        arm.zRot*=1-t;
        elbow.xRot=lerp(t,elbow.xRot,-upper-lower);
        elbow.zRot*=1-t;
        palm.xRot=lerp(t,palm.xRot,lower-direction-PI*.5f);
        palm.yRot*=1-t;
        palm.zRot*=1-t;
        for(int i=0;i<5;i++){
            var base=palm.getChild(FingerContact.DIGITS[i]);
            var joint=i==4?base:base.getChild("middle");
            base.xRot=lerp(t,base.xRot,i==4?.19f:.11f);
            joint.xRot=lerp(t,joint.xRot,.17f);
            var tip=joint.getChild("tip");
            tip.xRot=lerp(t,tip.xRot,.21f);
        }
    }

    // Free fingertips can wrap against an edge. Never disturb a solved item grip.
    private void curl(ModelPart wrist){
        for(int i=0;i<5;i++){
            var digit=wrist.getChild(FingerContact.DIGITS[i]);
            float best=finger(i,digit);
            if(best<=0)continue;
            var pad=i==4?digit.getChild("tip"):digit.getChild("middle");
            float x=digit.xRot,p=pad.xRot,bx=x,bp=p;
            for(int j=1;j<=8 && best>0;j++){
                digit.xRot=Math.min(1.27f,x+j*.105f);
                pad.xRot=Math.min(1.41f,p+j*.12f);
                float test=finger(i,digit);
                if(test<best){best=test;bx=digit.xRot;bp=pad.xRot;}
            }
            digit.xRot=bx;pad.xRot=bp;
        }
    }
    boolean fit(ModelPart arm,Grip grip,int side){
        var elbow=arm.getChild("elbow");
        float best=measure(arm,grip);
        if(best<=0)return false;
        if(grip==null){
            curl(elbow.getChild("wrist"));
            best=measure(arm,null);
            if(best<=0)return true;
        }
        float ax=arm.xRot,ex=elbow.xRot,az=arm.zRot,ay=arm.yRot;
        if(grip==null && ax<-.52f && forwardLimit(arm.x,arm.y+1,13)<12){
            // Bend at the elbow and keep the palm near the contact plane.
            for(int i=1;i<=35;i++){
                arm.xRot=ax+i*.042f;
                elbow.xRot=ex-i*.029f;
                if(measure(arm,null)<=0)return true;
            }
            arm.xRot=ax;elbow.xRot=ex;
        }
        float bx=ax,be=ex,bz=az,by=ay;
        // Choose the smallest clear redirection. Include high and low routes
        // so an arm can lift off a slab or retract from a wall.
        for(int i=1;i<=22 && best>0;i++){
            float t=i*.078f;
            for(int path=0;path<6;path++){
                arm.xRot=ax;elbow.xRot=ex;arm.zRot=az;arm.yRot=ay;
                switch(path){
                    case 0 -> {arm.xRot+=t;elbow.xRot-=t*.35f;}
                    case 1 -> {arm.xRot-=t*.68f;elbow.xRot-=t*.86f;}
                    case 2 -> {arm.zRot+=side*t*.63f;arm.yRot+=side*t*.36f;}
                    case 3 -> {arm.xRot+=t;elbow.xRot+=t*.28f;}
                    case 4 -> {arm.zRot-=side*t*.68f;arm.xRot-=t*.35f;}
                    default -> {arm.xRot=lerp(Math.min(1,t),ax,.11f);elbow.xRot=lerp(Math.min(1,t),ex,-.22f);}
                }
                float test=measure(arm,grip);
                if(test<best){best=test;bx=arm.xRot;be=elbow.xRot;bz=arm.zRot;by=arm.yRot;}
                if(best<=0)break;
            }
        }
        arm.xRot=bx;elbow.xRot=be;arm.zRot=bz;arm.yRot=by;
        return true;
    }
}
