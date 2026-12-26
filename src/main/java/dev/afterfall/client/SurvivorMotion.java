package dev.afterfall.client;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.client.model.geom.ModelPart;
import static net.minecraft.util.Mth.*;

/** Travel is distance-driven. A hand can carry a weapon without resetting the feet. */
final class SurvivorMotion {
    private SurvivorMotion(){}
    private static final float LEG=1+RoxyModel.LEG_EXTRA/12;
    // Vertical reach of the two-link leg, including the downhill corner of the sole.
    static float sole(float thigh,float knee){
        float down=LEG*(6+6.03f*cos(knee));
        float tip=LEG*cos(thigh)*sin(knee)+sin(thigh)*cos(knee);
        return down*cos(thigh)-6.03f*sin(thigh)*sin(knee)+Math.max(3.46f*tip,-2.02f*tip);
    }
    static float leg(ModelPart thigh,int side,float phase,float move,float run,float lateral,
                     float forward,float crouch,float air){
        var knee=thigh.getChild("knee");
        float across=side*cos(phase);
        float passing=Math.max(0,side*sin(phase));
        float lift=passing*passing;
        float arc=(.52f+.13f*run)*move*(1-.43f*crouch);
        float bend=.068f+1.02f*crouch+move*(.58f+.36f*run)*lift;
        float x=arc*across*forward-.393f*bend;
        float z=-side*(.057f+.057f*crouch)+arc*across*lateral;
        bend=lerp(air,bend,side<0?.95f:.48f);
        x=lerp(air,x,side<0?-.78f:.09f);
        thigh.xRot=x;
        thigh.yRot=side*(.045f+.065f*crouch);
        thigh.zRot=z;
        knee.xRot=bend;
        knee.zRot=-z*.69f;
        float planted=24+RoxyModel.LEG_EXTRA-sole(x,bend);
        float rise=move*lift*(.43f+.76f*run);
        thigh.y=lerp(air,clamp(planted-rise,10.46f,13.74f),12);
        thigh.z=crouch*1.18f;
        return thigh.y;
    }

    static void apply(RoxyModel<?> m,LivingEntity owner,float stride,float speed,float age,float idle){
        if(m.riding || owner.isSwimming() || owner.isFallFlying() || owner.isSleeping() || owner.isAutoSpinAttack())return;
        float sneak=m.crouching || owner.isCrouching()?1:0;
        float air=owner.onGround() || owner.isInWaterOrBubble() || owner.onClimbable() ||
            owner instanceof Player p && p.getAbilities().flying?0:1;
        float move=clamp(speed*1.51f,0,1);
        float run=owner.isSprinting()?move:0;
        float phase=stride*.6662f;
        float yaw=owner.yBodyRot*DEG_TO_RAD;
        float dx=(float)(owner.getX()-owner.xo),dz=(float)(owner.getZ()-owner.zo);
        float length=sqrt(dx*dx+dz*dz);
        float forward=length<.002f?1:(dz*cos(yaw)-dx*sin(yaw))/length;
        float lateral=length<.002f?0:(dx*cos(yaw)+dz*sin(yaw))/length;
        float hip=12;
        if(move>.012f || sneak>0 || air>0){
            float a=leg(m.leftLeg,1,phase,move,run,lateral,forward,sneak,air);
            float b=leg(m.rightLeg,-1,phase,move,run,lateral,forward,sneak,air);
            hip=(a+b)*.5f;
        }
        float swing=cos(phase)*move;
        float lean=.044f*move+.132f*run+.34f*sneak+.091f*air;
        float shift=.045f*move*sin(phase+.22f);
        float breath=.043f*sin(age*.104f);
        m.body.xRot=lean;
        m.body.zRot=shift-.078f*lateral*move;
        m.body.yRot+=.134f*swing;
        m.body.y=12-12*cos(lean)+(hip-12)*.55f+.88f*sneak+breath;
        m.body.z=sneak*1.18f-12*sin(lean);
        m.head.y=m.body.y;
        m.head.z=m.body.z;
        m.head.zRot=lerp(move,-.049f,.019f*sin(phase-.38f));
        m.head.xRot+=.023f*move*sin(phase*2);
        if(owner instanceof Player){
            m.head.xRot=clamp(m.head.xRot,-.96f,.86f);
            m.head.yRot=clamp(m.head.yRot,-1.18f,1.18f);
        }
        for(int side:new int[]{-1,1}){
            var arm=side<0?m.rightArm:m.leftArm;
            var lower=arm.getChild("elbow");
            float wave=swing*side;
            arm.z=m.body.z-5*side*sin(m.body.yRot);
            arm.y=m.body.y+2+side*shift*3.5f;
            if(!Grip.stack(owner,side<0?HumanoidArm.RIGHT:HumanoidArm.LEFT).isEmpty())continue;
            float relax=side<0?idle:0;
            arm.xRot=.091f+.28f*run-wave*(.38f+.37f*run)-.16f*sneak-.29f*air;
            arm.zRot=-side*(.16f+.071f*run+.23f*air+.18f*relax);
            arm.yRot=-.086f*side;
            lower.xRot=-.24f-.18f*relax-.19f*move-.78f*run+.12f*wave-.26f*air;
            lower.zRot=-.9f*relax;
        }
    }

    // Only the swinging side follows the slash. Allow a short wind-up before extension.
    static void strike(ModelPart arm,int side,float time){
        if(time<=0 || time>=1)return;
        var elbow=arm.getChild("elbow");
        float wind=sin(PI*clamp(time/.31f,0,1));
        float cut=sin(PI*clamp((time-.15f)/.85f,0,1));
        float sweep=sin(PI*clamp((time-.34f)/.66f,0,1));
        arm.xRot-=.82f*wind+1.26f*cut;
        arm.yRot+=side*(.62f*sweep-.39f*wind);
        arm.zRot-=side*(.42f*wind+.12f*cut);
        elbow.xRot=lerp(cut,elbow.xRot,-.12f);
    }
}
