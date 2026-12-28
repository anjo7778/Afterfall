package dev.afterfall.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import static net.minecraft.util.Mth.*;

/** Client-only motion memory shared by players, survivors and the infected.
 * Simulated once per entity tick while the entity is being drawn, and interpolated
 * for every pass. Nothing here feeds back into movement, attacks or hit boxes. */
final class Motion {
    /** One interpolated channel, either eased toward a target or driven as a spring. */
    static final class Channel {
        float previous,value,velocity;
        void ease(float target,float rate){previous=value;value+=(target-value)*rate;}
        void approach(float target,float up,float down){
            previous=value;
            value=target>value?Math.min(target,value+up):Math.max(target,value-down);
        }
        // Semi-implicit Euler. Stable for the stiffness range used in this package.
        void spring(float target,float stiffness,float damping){
            previous=value;
            velocity=(velocity+(target-value)*stiffness)*damping;
            value+=velocity;
        }
        void snap(float v){previous=value=v;velocity=0;}
        float at(float t){return lerp(t,previous,value);}
    }

    /** Everything a tick needs, separated from the entity so the solver can be tested. */
    record Input(float forward,float side,float vertical,float bodyYaw,float headYaw,float pitch,
                 boolean ground,boolean crouch,boolean sprint,boolean alert,boolean hurt,boolean attack,int tick){}

    /** How one infected body has failed. Derived from the UUID, so every client agrees. */
    record Wreck(int weak,float limp,float pace,float hunch,float loll,int carriage,float nerves,float sway){
        static final Wreck NEUTRAL=new Wreck(1,.6f,1,0,0,0,0,1);
        static Wreck of(UUID id){
            long h=id.getMostSignificantBits()*0x9E3779B97F4A7C15L^id.getLeastSignificantBits();
            float[] r=new float[8];
            for(int i=0;i<8;i++){
                h=(h^h>>>30)*0xBF58476D1CE4E5B9L;
                h=(h^h>>>27)*0x94D049BB133111EBL;
                h^=h>>>31;
                r[i]=(h>>>40)/(float)(1<<24);
            }
            return new Wreck(r[0]<.5f?-1:1,.28f+.72f*r[1],.84f+.34f*r[2],.30f*r[3]*r[3],
                    (r[4]<.5f?-1:1)*(.08f+.34f*r[5]),(int)(r[6]*3.999f),.25f+.75f*r[7],.7f+.6f*r[2]);
        }
    }

    private static final WeakHashMap<LivingEntity,Motion> ALL=new WeakHashMap<>();
    // Beyond this range feet keep their gait but no longer probe the terrain.
    static final float NEAR=22,FAR=44;

    final Channel forward=new Channel(),side=new Channel(),move=new Channel(),run=new Channel(),crouch=new Channel(),
            air=new Channel(),fall=new Channel(),squash=new Channel(),lean=new Channel(),bank=new Channel(),
            turn=new Channel(),step=new Channel(),alert=new Channel(),gazeX=new Channel(),gazeY=new Channel(),
            jerk=new Channel(),jerkRoll=new Channel(),flinch=new Channel(),flinchTwist=new Channel(),stumble=new Channel(),
            tired=new Channel();
    final Channel[] height={new Channel(),new Channel()},pivot={new Channel(),new Channel()},lift={new Channel(),new Channel()};
    final ClothMotion.Chain hairSide=new ClothMotion.Chain(),hairBack=new ClothMotion.Chain(),hairLift=new ClothMotion.Chain();
    Wreck wreck=Wreck.NEUTRAL;
    private int noiseSeed;
    private double phase,lastPhase;
    private float bodyYaw,headYaw,lastForward,lastSide,lastVertical,impact;
    private final float[] footYaw=new float[2],stepFrom=new float[2];
    private final int[] stepTick={-1,-1};
    private boolean ready,wasGround=true,wasHurt,wasAttack,wasAlert;
    private int bite=-1,lastBite=-1,trip=-1,seen,tick;
    float partial,distance;

    static float cycle(float speed){return clamp(.75f+speed*7.4f,.75f,2.9f);}
    static float duty(float speed){return clamp(.66f-speed*1.15f,.335f,.66f);}

    /** Sidesteps are shorter and quicker. The stride shrinks with the lateral share of travel. */
    static float sidestep(float aside){return 1-.46f*aside*aside;}

    static Motion sample(LivingEntity e,float partial){
        var m=ALL.get(e);
        if(m==null){
            m=new Motion();
            if(e instanceof net.minecraft.world.entity.monster.Zombie)m.wreck=Wreck.of(e.getUUID());
            else m.noiseSeed=e.getUUID().hashCode();
            m.phase=m.lastPhase=(e.getId()*.381966)%1;
            ALL.put(e,m);
        }
        m.seen=e.tickCount;
        m.partial=clamp(partial,0,1);
        return m;
    }

    static void update(EntityTickEvent.Post event){
        if(!(event.getEntity() instanceof LivingEntity e) || !e.level().isClientSide)return;
        var m=ALL.get(e);
        if(m==null)return;
        if(e.isRemoved() || e.tickCount-m.seen>30 || e.tickCount<m.seen){ALL.remove(e);return;}
        double dx=e.getX()-e.xo,dz=e.getZ()-e.zo,dy=e.getY()-e.yo;
        if(dx*dx+dy*dy+dz*dz>4){
            // No previous velocity, arm sway or landing impulse survives a teleport.
            ALL.remove(e);
            m=sample(e,0);
            dx=dy=dz=0;
        }
        float yaw=e.yBodyRot*DEG_TO_RAD;
        boolean ground=e.onGround() || e.isInWaterOrBubble() || e.onClimbable()
                || e instanceof Player p && p.getAbilities().flying;
        // A hovering body drifts. It should not run on the air.
        if(e instanceof Player p && p.getAbilities().flying){dx*=.12;dz*=.12;}
        var camera=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        m.distance=(float)Math.sqrt(e.distanceToSqr(camera.x,camera.y,camera.z));
        if(e instanceof Player p)m.tired.ease(p.getFoodData().getFoodLevel()<=6 || p.getHealth()<p.getMaxHealth()*.3f?1:0,.05f);
        m.step(new Input((float)(dz*cos(yaw)-dx*sin(yaw)),(float)(dx*cos(yaw)+dz*sin(yaw)),(float)dy,
                e.yBodyRot,e.yHeadRot,e.getXRot(),ground,e.isCrouching() || (e instanceof net.minecraft.world.entity.npc.Villager && e.isShiftKeyDown()),e.isSprinting(),
                e instanceof Mob mob && mob.isAggressive(),e.hurtTime>0,e.getAttackAnim(1)>0,e.tickCount));
        m.probe(e);
    }

    void step(Input in){
        tick=in.tick;
        if(!ready){
            ready=true;
            bodyYaw=in.bodyYaw;headYaw=in.headYaw;
            footYaw[0]=footYaw[1]=in.bodyYaw;
            lastForward=in.forward;lastSide=in.side;lastVertical=in.vertical;wasGround=in.ground;
            wasAlert=in.alert;
        }
        float speed=sqrt(in.forward*in.forward+in.side*in.side);
        forward.ease(in.forward,.55f);
        side.ease(in.side,.55f);
        float pace=sqrt(forward.value*forward.value+side.value*side.value);
        move.ease(clamp(speed*13,0,1),speed*13>move.value?.42f:.30f);
        run.ease(in.sprint && speed>.05f?1:clamp((speed-.2f)*7,0,.55f),.22f);
        crouch.ease(in.crouch?1:0,.38f);
        air.approach(in.ground?0:1,.34f,.5f);
        fall.ease(clamp(in.vertical,-1.4f,.6f),.5f);

        // The gait advances by distance over ground. The supporting foot cannot skate.
        lastPhase=phase;
        phase+=speed/(cycle(pace)*wreck.pace*sidestep(pace<.004f?0:side.value/pace));

        // Landing loads the legs in proportion to the drop.
        if(in.ground && !wasGround){
            impact=clamp(-lastVertical*2.7f,0,2.2f);
            squash.velocity+=impact;
        }
        squash.spring(0,.21f,.66f);
        float push=clamp(in.forward-lastForward,-.16f,.16f);
        float cut=clamp(in.side-lastSide,-.16f,.16f);
        lean.spring(push*3.1f,.24f,.68f);
        float yawRate=clamp(wrapDegrees(in.bodyYaw-bodyYaw),-40,40);
        turn.ease(yawRate,.4f);
        // Lean into a turn and away from the outside foot of a sidestep. Positive is left.
        bank.spring(cut*1.6f-clamp(yawRate*.084f*speed,-.16f,.16f),.22f,.68f);

        // Turning on the spot: a planted foot keeps its heading until the hips have
        // wound past it, then steps across. Only one foot may leave the ground.
        boolean standing=speed<.02f && in.ground;
        for(int i=0;i<2;i++){
            lift[i].previous=lift[i].value;
            pivot[i].previous=pivot[i].value;
            float wound=wrapDegrees(in.bodyYaw-footYaw[i]);
            if(!standing){
                footYaw[i]=in.bodyYaw;stepTick[i]=-1;
            }else if(stepTick[i]>=0){
                float t=clamp((in.tick-stepTick[i])/4f,0,1);
                footYaw[i]=stepFrom[i]+wrapDegrees(in.bodyYaw-stepFrom[i])*t*t*(3-2*t);
                lift[i].value=sin(PI*t);
                if(t>=1)stepTick[i]=-1;
            }else if(stepTick[1-i]<0 && Math.abs(wound)>(i==(wound>0?0:1)?19:27)){
                stepTick[i]=in.tick;stepFrom[i]=footYaw[i];
            }
            if(stepTick[i]<0)lift[i].value*=.4f;
            pivot[i].value=standing?clamp(wrapDegrees(footYaw[i]-in.bodyYaw),-55,55)*DEG_TO_RAD:pivot[i].value*.5f;
        }

        // Hair hangs from the skull. It follows the acceleration of the head, not the hips.
        float headRate=clamp(wrapDegrees(in.headYaw-headYaw),-40,40);
        float sway=move.value*sin((float)(phase*2*Math.PI)),bounce=move.value*cos((float)(phase*4*Math.PI));
        hairSide.step(clamp(headRate*.088f-in.side*5.4f-cut*7+.42f*sway,-2.3f,2.3f),.86f);
        hairBack.step(clamp(in.forward*8.2f+push*9-in.pitch*.012f,-.9f,3.1f),.92f);
        hairLift.step(clamp(-in.vertical*3.9f+(in.vertical-lastVertical)*-2+bounce*(.24f+.42f*run.value),-1.1f,3.2f),.92f);

        // Eyes arrive before the head, then recentre as the neck catches up.
        float dart=noise(in.tick/27)*.10f;
        gazeX.ease(clamp(headRate*.05f+wrapDegrees(in.headYaw-in.bodyYaw)*.0035f+dart,-.30f,.30f),.55f);
        gazeY.ease(clamp(in.pitch*.0042f+noise(in.tick/27+91)*.04f,-.19f,.19f),.5f);

        injuries(in,speed);
        lastForward=in.forward;lastSide=in.side;lastVertical=in.vertical;
        bodyYaw=in.bodyYaw;headYaw=in.headYaw;
        wasGround=in.ground;wasHurt=in.hurt;wasAttack=in.attack;wasAlert=in.alert;
    }

    private void injuries(Input in,float speed){
        // Recognition is a hard stop of the head, then the body commits over half a second.
        if(in.alert && !wasAlert){jerk.velocity-=.19f;jerkRoll.velocity+=.13f*wreck.weak;}
        alert.approach(in.alert?1:0,.075f,.035f);
        int beat=in.tick/9;
        if(in.tick%9==0 && noise(beat*7+3)>1-.34f*wreck.nerves){
            jerk.velocity+=.11f*noise(beat+17)*wreck.nerves;
            jerkRoll.velocity+=.23f*noise(beat+29)*wreck.nerves;
        }
        if(in.hurt && !wasHurt){
            flinch.velocity+=.24f;
            flinchTwist.velocity+=noise(in.tick+5)>0?.21f:-.21f;
            jerk.velocity-=.13f;
        }
        flinch.spring(0,.17f,.69f);
        flinchTwist.spring(0,.17f,.69f);
        jerk.spring(0,.26f,.63f);
        jerkRoll.spring(0,.16f,.72f);
        if(trip<0 && speed>.03f && in.tick%20==0 && noise(in.tick/20+53)>.86f-.12f*wreck.limp)trip=0;
        else if(trip>=0 && ++trip>17)trip=-1;
        stumble.ease(trip<0?0:sin(PI*trip/17f),.6f);
        lastBite=bite;
        if(in.attack && !wasAttack)bite=0;
        else if(bite>=0 && ++bite>15)bite=-1;
    }

    // Repeatable per individual. Replaying a tick gives the same value on every pass.
    private float noise(int n){
        int h=noiseSeed^(n*374761393)^Float.floatToIntBits(wreck.loll)*668265263;
        h=(h^h>>>13)*1274126177;
        return ((h^h>>>16)&0xffff)/32767.5f-1;
    }

    /** Read the walkable surface below each foot. One small query per nearby entity and tick. */
    private void probe(LivingEntity e){
        boolean active=distance<NEAR && e.onGround() && !e.isPassenger() && !e.isSwimming();
        if(!active){
            for(var h:height)h.ease(0,.35f);
            return;
        }
        float scale=e.getScale()*RoxyModel.SCALE/16,yaw=e.yBodyRot*DEG_TO_RAD;
        var boxes=new ArrayList<AABB>();
        double x=e.getX(),y=e.getY(),z=e.getZ();
        for(var shape:e.level().getBlockCollisions(e,new AABB(x-.78,y-.6,z-.78,x+.78,y+.62,z+.78)))
            shape.forAllBoxes((a,b,c,d,f,g)->boxes.add(new AABB(a-x,b-y,c-z,d-x,f-y,g-z)));
        float speed=sqrt(forward.value*forward.value+side.value*side.value);
        float dirF=speed<.004f?1:forward.value/speed,dirS=speed<.004f?0:side.value/speed;
        var gait=wreck==Wreck.NEUTRAL?Stride.Walker.even(speed,0):UndeadGait.limp(wreck,speed,stumble.value);
        for(int i=0;i<2;i++){
            var sole=Stride.placement(gait,i,cyclePosition(i==0?-1:1,1),speed,dirF,dirS,move.value,pivot[i].value);
            float fx=sole.x()*scale,fz=-sole.z()*scale;
            height[i].ease(support(boxes,fx*cos(yaw)-fz*sin(yaw),fx*sin(yaw)+fz*cos(yaw)),.55f);
        }
    }
    /** Highest top within one step of the entity's own floor, sampled across the sole. */
    static float support(List<AABB> boxes,float x,float z){
        float best=-.56f;
        for(int i=0;i<boxes.size();i++){
            var b=boxes.get(i);
            if(x+.09f<b.minX || x-.09f>b.maxX || z+.09f<b.minZ || z-.09f>b.maxZ)continue;
            if(b.maxY<=.61 && b.maxY>best)best=(float)b.maxY;
        }
        return best<=-.56f?0:best;
    }

    /** Position within this leg's cycle. Zero is the moment of contact. */
    float cyclePosition(int side,float t){
        double p=lerp((double)t,lastPhase,phase)+(side<0?.5:0);
        return (float)(p-Math.floor(p));
    }
    float cyclePosition(int side){return cyclePosition(side,partial);}
    /** The same clock across two strides, for motions that alternate every other step. */
    float travel(int side){
        double p=lerp((double)partial,lastPhase,phase)+(side<0?.5:0);
        return (float)(p-2*Math.floor(p*.5));
    }
    float speed(){
        float f=forward.at(partial),s=side.at(partial);
        return sqrt(f*f+s*s);
    }
    /** Cosmetic grab that outlasts the short server swing. Negative when idle. */
    float bite(){
        if(bite<0)return -1;
        return clamp((lastBite<0?0:lerp(partial,lastBite,bite))/15f,0,1);
    }
    float at(Channel c){return c.at(partial);}
}
