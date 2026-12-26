package dev.afterfall.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import static net.minecraft.util.Mth.*;

/** Cosmetic, distance-driven gait. Keep the AI, hit box and melee timing authoritative. */
public final class UndeadGait {
    private UndeadGait(){}
    public static boolean active(Zombie mob){
        return !(mob instanceof ZombifiedPiglin) && !mob.isPassenger() && !mob.isSwimming()
                && !mob.isInWater() && !mob.isFallFlying() && !mob.isSleeping() && !mob.isUsingItem();
    }

    // Undo the offsets we own before vanilla poses the next mob on this renderer.
    public static void reset(HumanoidModel<?> m){
        m.head.zRot=m.body.zRot=m.body.xRot=0;
        m.head.x=m.body.x=m.head.z=m.head.y=m.body.z=m.body.y=0;
        m.leftArm.x=5;m.rightArm.x=-5;
        m.leftArm.y=m.rightArm.y=2;
        m.leftArm.z=m.rightArm.z=0;
        m.leftLeg.y=m.rightLeg.y=12;
    }

    // Wind up, snap forward, then take longer to recover.
    static float lunge(float t){
        float u=clamp(t<.39f?(t-.09f)/.30f:(1-t)/.61f,0,1);
        return u*u*(3-2*u);
    }
    static void pose(HumanoidModel<?> m,float stride,float speed,float age,boolean alert,
                     float attack,boolean jointed,boolean leftFree,boolean rightFree){
        pose(m,stride,speed,age,alert?1f:0f,attack,jointed,leftFree,rightFree);
    }
    static void pose(HumanoidModel<?> m,float stride,float speed,float age,float alert,
                     float attack,boolean jointed,boolean leftFree,boolean rightFree){
        float travel=clamp(speed*2.65f,0,1);
        float haste=clamp((speed-.39f)*1.74f,0,1);
        float time=stride*.642f;
        // Delay the short step, then catch up. Phase is continuous when speed changes.
        float phase=time+.34f*sin(time-.52f);
        float shift=sin(phase), step=cos(phase);
        float drag=Math.max(0,shift), plant=Math.max(0,-shift);
        float breath=sin(age*.087f), drift=sin(age*.132f+.7f);
        float strike=lunge(attack);
        float wind=attack<.25f?sin(attack*4*PI):0;
        float trip=travel*drag*drag*drag;
        float follow=sin(phase-.67f)*travel;
        float sway=sin(age*.063f+.82f)*sin(age*.17f);
        float drop=.24f*trip+.105f*sway*(1-travel);
        float tilt=.14f+travel*(.075f+.095f*haste)+strike*.16f+.018f*breath+.055f*trip-.051f*wind;
        float roll=.044f+travel*(.095f*shift+.034f*step)+.022f*drift;
        float bob=drop+travel*(.37f*plant-.32f*drag+.12f*cos(2*phase))+.07f*breath;
        // A weight transfer leads the dragging foot, followed by the shoulders and jaw.
        // The trailing heel catches on alternate short steps. The hips tip
        // first, the neck follows and the free arm swings wide to balance.
        float catchFoot=travel*(.5f+.5f*sin(phase*.5f))*(float)Math.pow(drag,5);
        float stumble=travel*(.5f+.5f*sin(phase*.5f-.31f))*(float)Math.pow(Math.max(0,sin(phase-.79f)),4);
        float shuffle=travel*plant*plant*(1-.48f*haste);
        float flinch=travel*Math.max(0,sin(phase*.5f-.86f));
        float impact=strike*strike;
        float recover=attack>.44f?sin((attack-.44f)*PI/.56f):0;
        roll+=.057f*shuffle-.042f*recover;
        tilt+=.045f*flinch+.064f*impact-.034f*recover;
        bob+=.27f*shuffle-.16f*flinch;
        tilt+=.088f*catchFoot-.049f*stumble;
        roll-=.064f*catchFoot+.086f*wind;
        bob+=.39f*catchFoot-.17f*stumble;
        m.body.xRot=tilt;
        m.body.zRot=roll;
        m.body.yRot+=travel*.125f*step+.097f*follow+strike*.18f;
        m.body.z=-12*sin(tilt);
        m.body.y=12*(1-cos(tilt))+bob;
        m.head.y=m.body.y+.34f+travel*.16f*sin(phase-.65f);
        m.head.z=m.body.z-.27f-.37f*strike+.32f*follow;
        m.head.zRot=.155f+.08f*sway-.114f*strike+.067f*drift+travel*.125f*sin(phase-.69f);
        m.head.xRot+=.128f+.096f*trip-.147f*strike+.04f*breath+travel*.058f*sin(phase*2-.45f);
        m.head.yRot+=.065f*sway+.087f*follow-.11f*impact;
        m.head.xRot+=.072f*shuffle+.11f*recover+.105f*stumble-.14f*wind;
        m.head.yRot+=.14f*catchFoot-.12f*stumble+.19f*wind-.11f*recover;
        m.head.zRot-=.079f*catchFoot+.057f*recover;
        m.hat.copyFrom(m.head);
        float reach=alert;
        float stagger=travel*step;
        m.leftArm.y=m.body.y+2.22f+roll*4;
        m.rightArm.y=m.body.y+2.22f-roll*4;
        m.leftArm.z=m.body.z+.46f*stagger-.56f*strike;
        m.rightArm.z=m.body.z-.46f*stagger+.28f*strike;
        if(leftFree){
            m.leftArm.xRot=-.85f-.42f*reach-.32f*strike+.12f*drift+.16f*stagger+.105f*follow+.17f*wind;
            m.leftArm.yRot=.1f+.07f*breath-.06f*stagger;
            m.leftArm.zRot=-.19f-.12f*reach+.071f*drift;
        }
        if(rightFree){
            m.rightArm.xRot=-.13f-.87f*reach-.57f*strike+.13f*breath-.28f*stagger+.138f*follow+.25f*wind;
            m.rightArm.yRot=-.12f-.06f*drift;
            m.rightArm.zRot=.22f+.07f*drift+.09f*stagger;
        }
        if(rightFree)m.rightArm.xRot+=.16f*shuffle+.19f*recover;
        if(leftFree)m.leftArm.zRot-=.083f*flinch+.088f*wind;
        if(rightFree){
            m.rightArm.xRot+=.19f*catchFoot-.29f*stumble;
            m.rightArm.yRot-=.18f*wind-.17f*impact+.08f*recover;
        }
        if(leftFree){
            m.leftArm.zRot-=.21f*catchFoot+.12f*recover;
            m.leftArm.xRot-=.18f*catchFoot-.095f*stumble;
        }
        float arc=travel*(.48f+.28f*haste);
        m.rightLeg.xRot=-step*arc-.09f;
        m.leftLeg.xRot=step*arc*.63f+.07f;
        m.rightLeg.y=12+Math.min(0,bob);
        m.leftLeg.y=12+Math.min(0,bob)*.53f;
        m.rightLeg.zRot=.05f;
        m.leftLeg.zRot=-.072f;
        if(jointed){
            var right=m.rightLeg.getChild("knee");
            var left=m.leftLeg.getChild("knee");
            float lift=Math.max(0,-sin(phase-.25f));
            right.xRot=.16f+travel*(.64f+.45f*haste)*lift*lift;
            left.xRot=.055f+travel*.15f*drag+.128f*trip+.185f*shuffle;
            m.rightLeg.y-=.34f*travel*lift;
            m.leftLeg.y-=.095f*trip;
            // Flexion is concentrated in the unloaded knee.
            right.xRot+=.12f*stumble+.26f*strike;
            left.xRot+=.028f*catchFoot+.14f*wind;
            m.rightLeg.y-=.32f*stumble;
            m.leftLeg.y-=.18f*wind;
            right.zRot=-.05f;
            left.zRot=.072f;
            m.rightLeg.xRot-=right.xRot*.49f;
            m.leftLeg.xRot-=left.xRot*.37f;
            if(leftFree)m.leftArm.getChild("elbow").xRot=-.43f+.12f*reach+.235f*strike+.11f*drift-.11f*follow;
            if(rightFree)m.rightArm.getChild("elbow").xRot=-.19f-.18f*reach+.09f*stagger+.22f*strike-.13f*wind;
        }
    }
    private static final Matrix4f WORK=new Matrix4f();
    private static final Vector3f POINT=new Vector3f(),HIPS=new Vector3f();

    /** Everything that makes one body different from the next. Runs in the frame where the left leg is lame. */
    static void individual(HumanoidModel<?> m,Motion mo,float age,boolean jointed,boolean leftFree,boolean rightFree){
        var w=mo.wreck;
        float alert=mo.at(mo.alert),calm=1-alert,trip=mo.at(mo.stumble);
        float roll=sin(age*.047f*w.sway()+w.loll()*9)*.05f*w.sway()*(1-mo.at(mo.move));
        m.body.xRot+=w.hunch()*(1-.35f*alert)+.34f*trip;
        m.body.zRot+=w.loll()*.16f+roll;
        m.body.yRot+=w.loll()*.22f*calm;
        // A broken neck stays broken, but pursuit lifts the face toward the target.
        m.head.zRot+=w.loll()*(1-.45f*alert);
        m.head.xRot+=w.hunch()*.42f*calm-.16f*alert-.22f*trip;
        var lame=m.leftArm;var sound=m.rightArm;
        switch(w.carriage()){
            case 1 -> { // The arm on the damaged side hangs and swings dead.
                if(leftFree){
                    lame.xRot=lerp(calm*.9f+.1f,lame.xRot,.10f+.5f*(m.body.xRot)+.16f*sin(age*.11f)*mo.at(mo.move));
                    lame.zRot=lerp(calm,lame.zRot,-.08f);
                    if(jointed)lame.getChild("elbow").xRot=lerp(calm,lame.getChild("elbow").xRot,-.10f);
                }
            }
            case 2 -> { // Forearms drawn up against the chest.
                float t=calm*.85f;
                if(leftFree){lame.xRot=lerp(t,lame.xRot,-.62f);lame.yRot=lerp(t,lame.yRot,.34f);if(jointed)lame.getChild("elbow").xRot=lerp(t,lame.getChild("elbow").xRot,-1.72f);}
                if(rightFree){sound.xRot=lerp(t,sound.xRot,-.34f);sound.yRot=lerp(t,sound.yRot,-.28f);if(jointed)sound.getChild("elbow").xRot=lerp(t,sound.getChild("elbow").xRot,-1.31f);}
            }
            case 3 -> { // Both arms trail behind a leading head.
                if(leftFree)lame.xRot=lerp(calm*.9f,lame.xRot,.46f);
                if(rightFree)sound.xRot=lerp(calm*.9f,sound.xRot,.62f);
                m.head.xRot-=.14f*calm;
            }
            default -> {}
        }
        if(leftFree){lame.xRot-=.74f*trip;lame.zRot-=.46f*trip;}
        if(rightFree){sound.xRot-=.98f*trip;sound.zRot+=.22f*trip;}
        // Impacts throw the trunk and leave the head behind.
        float hit=mo.at(mo.flinch),twist=mo.at(mo.flinchTwist);
        m.body.xRot-=.95f*hit;m.body.yRot+=twist;m.body.zRot+=.35f*twist;
        m.head.xRot+=.55f*hit+mo.at(mo.jerk);
        m.head.zRot+=mo.at(mo.jerkRoll)-.4f*twist;
        m.head.yRot+=.7f*mo.at(mo.jerkRoll);
        if(leftFree)lame.xRot-=.7f*hit;
        if(rightFree)sound.xRot-=.5f*hit;
        // Seize with both hands, haul the target in and drive the jaw forward.
        float t=mo.bite();
        if(t>=0){
            float seize=Stride.ease(t/.24f)*(1-Stride.ease((t-.62f)/.38f));
            float haul=Stride.ease((t-.26f)/.24f)*(1-Stride.ease((t-.68f)/.32f));
            m.body.xRot+=.20f*seize+.16f*haul;
            m.head.xRot+=-.38f*seize+.52f*haul;
            m.head.zRot+=.34f*haul*sin(t*31);
            if(leftFree){lame.xRot=lerp(seize,lame.xRot,-1.52f+.30f*haul);lame.yRot=lerp(seize,lame.yRot,.26f);lame.zRot*=1-seize;
                if(jointed)lame.getChild("elbow").xRot=lerp(seize,lame.getChild("elbow").xRot,-.12f-1.05f*haul);}
            if(rightFree){sound.xRot=lerp(seize,sound.xRot,-1.58f+.36f*haul);sound.yRot=lerp(seize,sound.yRot,-.26f);sound.zRot*=1-seize;
                if(jointed)sound.getChild("elbow").xRot=lerp(seize,sound.getChild("elbow").xRot,-.10f-1.16f*haul);}
        }
    }
    private static void flip(ModelPart a,ModelPart b){
        float x=a.xRot,y=a.yRot,z=a.zRot,oy=a.y,oz=a.z;
        a.xRot=b.xRot;a.yRot=-b.yRot;a.zRot=-b.zRot;a.y=b.y;a.z=b.z;
        b.xRot=x;b.yRot=-y;b.zRot=-z;b.y=oy;b.z=oz;
    }
    /** Exchange the two sides, so an injury can be on either leg without a second set of poses. */
    static void mirror(HumanoidModel<?> m,boolean jointed){
        flip(m.leftArm,m.rightArm);
        flip(m.leftLeg,m.rightLeg);
        if(jointed){
            flip(m.leftArm.getChild("elbow"),m.rightArm.getChild("elbow"));
            float x=m.leftLeg.getChild("knee").xRot;
            m.leftLeg.getChild("knee").xRot=m.rightLeg.getChild("knee").xRot;
            m.rightLeg.getChild("knee").xRot=x;
        }
        for(var p:new ModelPart[]{m.body,m.head}){p.yRot=-p.yRot;p.zRot=-p.zRot;}
    }
    /** Pose a body with its own injuries. The head's look direction is added after mirroring. */
    static void infected(HumanoidModel<?> m,Motion mo,float speed,float age,float attack,boolean jointed,boolean left,boolean right){
        int weak=mo.wreck.weak();
        float yaw=m.head.yRot,pitch=m.head.xRot;
        m.head.yRot=m.head.xRot=0;m.body.yRot=0;
        boolean lame=weak>0?left:right,sound=weak>0?right:left;
        // The lame foot passes at a quarter turn, whichever side it is on.
        float stride=2*PI*(mo.travel(weak)-.5f)/.642f;
        pose(m,stride,speed,age,Stride.ease(mo.at(mo.alert)),attack,jointed,lame,sound);
        individual(m,mo,age,jointed,lame,sound);
        if(weak<0)mirror(m,jointed);
        m.head.yRot=clamp(m.head.yRot+yaw,-1.35f,1.35f);
        m.head.xRot=clamp(m.head.xRot+pitch*.85f,-1.1f,1.1f);
        m.hat.copyFrom(m.head);
    }
    /** Lame legs take short, hurried contact and scrape through. The sound leg carries the time. */
    static Stride.Walker limp(Motion.Wreck w,float speed,float trip){
        float d=Motion.duty(speed),k=w.limp();
        int bad=w.weak()<0?0:1,good=1-bad;
        float[] duty=new float[2],clear=new float[2],roll=new float[2],splay=new float[2];
        duty[bad]=d*(1-.34f*k);duty[good]=Math.min(.80f,d*(1+.30f*k));
        clear[bad]=.42f*(1-k);clear[good]=1.35f;
        roll[bad]=.55f+.5f*k;roll[good]=.8f;
        splay[bad]=.16f+.42f*k;splay[good]=-.05f;
        return new Stride.Walker(duty,clear,roll,splay,w.pace(),.55f+w.hunch()*3+2.1f*trip,1.12f);
    }
    static void legs(RoxyModel<?> m,Motion mo,float age){
        Stride.walk(m,mo,limp(mo.wreck,mo.speed(),mo.at(mo.stumble)),Stride.FLOOR,age*1.7f,HIPS);
        // Hike the pelvis to clear a leg that will not bend.
        int bad=mo.wreck.weak();
        float hike=mo.at(mo.move)*mo.wreck.limp()*Math.max(0,sin(2*PI*(mo.travel(bad)-.5f)));
        m.body.zRot-=bad*.11f*hike;
        Stride.seat(m.body,HIPS.x,HIPS.y,HIPS.z,WORK,POINT);
        Stride.attach(m.head,m.body,0,.18f,-.25f,WORK,POINT);
        for(int s:new int[]{-1,1})
            Stride.attach(s<0?m.rightArm:m.leftArm,m.body,5*s,2.2f+(s==bad?.55f*mo.wreck.limp():0),0,WORK,POINT);
    }
    static boolean free(net.minecraft.world.entity.LivingEntity mob,HumanoidArm side){
        return (mob.getMainArm()==side?mob.getMainHandItem():mob.getOffhandItem()).isEmpty();
    }
    public static void animate(HumanoidModel<?> model,Zombie mob,float stride,float speed,float age){
        if(!active(mob))return;
        var mo=Motion.sample(mob,age-mob.tickCount);
        infected(model,mo,speed,age+mob.getId()%23,model.attackTime,false,free(mob,HumanoidArm.LEFT),free(mob,HumanoidArm.RIGHT));
    }
}
