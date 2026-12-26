package dev.afterfall.client;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.ZombifiedPiglin;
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
        m.head.z=m.head.y=m.body.z=m.body.y=0;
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
            // Only the passing foot lifts. Keep the supporting sole down on longer strides.
            if(m instanceof RoxyModel<?>){
                m.rightLeg.xRot=clamp(m.rightLeg.xRot,-.714f,.54f);
                m.leftLeg.xRot=clamp(m.leftLeg.xRot,-.58f,.54f);
                float floor=24+RoxyModel.LEG_EXTRA;
                m.rightLeg.y=clamp(floor-SurvivorMotion.sole(m.rightLeg.xRot,right.xRot)
                        -travel*lift*lift*(.83f+.45f*haste)-.37f*stumble,10.45f,13.9f);
                m.leftLeg.y=clamp(floor-SurvivorMotion.sole(m.leftLeg.xRot,left.xRot)-.36f*trip,10.67f,13.84f);
            }
            if(leftFree)m.leftArm.getChild("elbow").xRot=-.43f+.12f*reach+.235f*strike+.11f*drift-.11f*follow;
            if(rightFree)m.rightArm.getChild("elbow").xRot=-.19f-.18f*reach+.09f*stagger+.22f*strike-.13f*wind;
        }
    }
    private static final class Reach { float previous,value; }
    private static final java.util.WeakHashMap<Zombie,Reach> REACH=new java.util.WeakHashMap<>();
    static void tick(net.neoforged.neoforge.event.tick.EntityTickEvent.Post event){
        if(!(event.getEntity() instanceof Zombie z) || !z.level().isClientSide)return;
        var r=REACH.get(z);
        if(r==null){
            if(!z.isAggressive())return;
            REACH.put(z,r=new Reach());
        }
        r.previous=r.value;
        r.value=clamp(r.value+(z.isAggressive()?.185f:-.108f),0,1);
        if(r.value==0 && r.previous==0)REACH.remove(z);
    }
    static float reach(Zombie z,float partial){
        var r=REACH.get(z);
        if(r==null)return 0;
        float t=lerp(clamp(partial,0,1),r.previous,r.value);
        return t*t*(3-2*t);
    }
    static boolean free(net.minecraft.world.entity.LivingEntity mob,HumanoidArm side){
        return (mob.getMainArm()==side?mob.getMainHandItem():mob.getOffhandItem()).isEmpty();
    }
    public static void animate(HumanoidModel<?> model,Zombie mob,float stride,float speed,float age){
        if(!active(mob))return;
        pose(model,stride,speed,age+mob.getId()%23,reach(mob,age-mob.tickCount),model.attackTime,false,
            free(mob,HumanoidArm.LEFT),
            free(mob,HumanoidArm.RIGHT));
    }
}