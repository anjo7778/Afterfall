package dev.afterfall.client;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static net.minecraft.util.Mth.*;

/** Whole-body motion of a healthy survivor. The pelvis leads, the trunk answers it,
 * and the arms hang from the trunk. Held items replace only the arm that carries them. */
final class SurvivorMotion {
    private SurvivorMotion(){}
    private static final Matrix4f WORK=new Matrix4f();
    private static final Vector3f POINT=new Vector3f(),HIPS=new Vector3f();

    static boolean upright(LivingEntity e){
        return !e.isSwimming() && !e.isFallFlying() && !e.isSleeping() && !e.isAutoSpinAttack() && !e.isPassenger();
    }
    // The player renderer lowers a sneaking player by two pixels. Meet the real floor instead of sinking.
    static float floor(LivingEntity e){
        return Stride.FLOOR-(e instanceof AbstractClientPlayer && e.isCrouching()?2/RoxyModel.SCALE:0);
    }

    static void apply(RoxyModel<?> m,LivingEntity owner,Motion mo,float age,float idle){
        float speed=mo.speed(),move=mo.at(mo.move),run=mo.at(mo.run),crouch=mo.at(mo.crouch),air=mo.at(mo.air);
        float tired=mo.at(mo.tired),drop=.35f*tired;
        int state=dev.afterfall.SurvivorLife.flags(owner);
        float illness=(state&3)/3f;
        if((state&dev.afterfall.SurvivorLife.TIRED)!=0)tired=Math.max(tired,.85f);
        float limp=owner instanceof net.minecraft.world.entity.npc.Villager?
                Math.max(illness,Math.clamp(1-owner.getHealth()/owner.getMaxHealth(),0,1)):0;
        var walker=Stride.Walker.even(speed,drop+.4f*tired+.8f*limp);
        if(limp>0){
            int leg=owner.getId()&1;
            walker.clearance()[leg]*=1-.61f*limp;
            walker.roll()[leg]*=1-.6f*limp;
            walker.duty()[leg]=Math.min(.87f,walker.duty()[leg]+.12f*limp);
        }
        Stride.walk(m,mo,walker,floor(owner),age,HIPS);
        float left=cos(2*PI*(mo.cyclePosition(1)-.03f)),beat=cos(4*PI*(mo.cyclePosition(1)-.05f));
        float ahead=speed<.004f?1:mo.forward.at(mo.partial)/speed;
        float breath=sin(age*(.082f+.05f*run+.03f*tired)),hurt=mo.at(mo.flinch);
        float falling=air*Stride.ease(-mo.at(mo.fall)*2.2f);
        var body=m.body;
        body.xRot=.018f+.052f*move*ahead+.175f*run*ahead+.40f*crouch+.09f*air*(1-falling)-.05f*falling+.10f*tired
                +mo.at(mo.lean)*.55f+.13f*mo.at(mo.squash)+.020f*move*beat+.012f*breath-.55f*hurt;
        body.yRot=-(.105f+.10f*run)*move*left*ahead+.55f*mo.at(mo.flinchTwist)+.045f*idle;
        body.zRot=mo.at(mo.bank)+.034f*move*sin(2*PI*mo.cyclePosition(1))+.012f*(1-move)*sin(age*.019f)+.018f*idle;
        float stumble=limp*move*(float)Math.pow(Math.max(0,sin(age*.106f+owner.getId())),10);
        body.zRot+=limp*(.054f+.11f*move*left)+.13f*stumble;
        body.xRot+=.31f*stumble+.19f*illness;
        if((state&dev.afterfall.SurvivorLife.LEAN)!=0)body.zRot+=.14f;
        if((state&dev.afterfall.SurvivorLife.CARRY)!=0)body.xRot+=.23f;
        // The strike travels up from the hips before the arm is added.
        float swing=m.attackTime;
        if(swing>0 && !owner.isUsingItem()){
            int s=striking(owner)==HumanoidArm.LEFT?1:-1;
            float wind=sin(PI*clamp(swing/.31f,0,1)),cut=sin(PI*clamp((swing-.18f)/.82f,0,1));
            body.yRot+=s*(.42f*cut-.30f*wind);
            body.xRot+=.13f*cut-.05f*wind;
        }
        if(dev.afterfall.ArmedSurvivors.weapon(owner).getItem() instanceof mod.pbj.item.GunItem){
            body.yRot+=(owner.getMainArm()==HumanoidArm.RIGHT?1:-1)*(.30f-.12f*run);
            body.xRot+=.04f;
        }
        Stride.seat(body,HIPS.x,HIPS.y-.055f*breath,HIPS.z,WORK,POINT);
        var head=m.head;
        Stride.attach(head,body,0,0,0,WORK,POINT);
        // The neck cancels most of the trunk so the gaze stays level while the hips work.
        head.xRot+=.012f*move*beat+.03f*sin(age*.041f)*idle+.10f*tired-.42f*hurt+.05f*mo.at(mo.squash);
        head.zRot=-.040f*idle-.45f*mo.at(mo.bank)+.25f*mo.at(mo.flinchTwist)-.010f*move*left;
        head.yRot+=.045f*sin(age*.023f)*idle;
        head.xRot=clamp(head.xRot,-1.15f,1.05f);
        for(int side:new int[]{-1,1}){
            var arm=side<0?m.rightArm:m.leftArm;
            var lower=arm.getChild("elbow");
            Stride.attach(arm,body,5*side,2-.10f*breath*(1-move)-.25f*mo.at(mo.squash),0,WORK,POINT);
            if(!Grip.stack(owner,side<0?HumanoidArm.RIGHT:HumanoidArm.LEFT).isEmpty())continue;
            // Each arm opposes the leg on its own side and trails it slightly.
            float wave=cos(2*PI*(mo.cyclePosition(side)-.045f))*ahead,rest=side<0?idle:0;
            float follow=cos(2*PI*(mo.cyclePosition(side)-.13f))*ahead;
            arm.xRot=.05f+.16f*run+move*wave*(.40f+.42f*run)-.30f*crouch-.34f*falling+.20f*air*(1-falling)*side
                    +.4f*body.xRot*(1-crouch)-.5f*hurt+.10f*rest+.018f*breath*idle;
            arm.zRot=-side*(.135f+.03f*move+.06f*run+.17f*rest+.78f*falling+.22f*air+.25f*Math.abs(hurt)+.09f*mo.at(mo.squash)-.006f*breath)
                    +.5f*body.zRot;
            arm.yRot=side*(.05f+.30f*run)+body.yRot*.5f;
            lower.xRot=-.17f-.20f*move-.98f*run-.16f*move*Math.max(0,-follow)-.30f*crouch-.35f*air-.28f*rest-.5f*Math.max(0,hurt);
            lower.zRot=-.86f*rest;
            lower.yRot=0;
        }
    }
    static HumanoidArm striking(LivingEntity owner){
        return owner.swingingArm==net.minecraft.world.InteractionHand.OFF_HAND?owner.getMainArm().getOpposite():owner.getMainArm();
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
