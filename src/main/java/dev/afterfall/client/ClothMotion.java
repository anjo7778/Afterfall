package dev.afterfall.client;

import dev.afterfall.Comfort;
import dev.afterfall.RoxyWardrobe;
import java.util.WeakHashMap;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Client-only spring chains. Simulate once per entity tick, interpolate for each render pass. */
final class ClothMotion {
    static final class Chain {
        final float[] previous=new float[5],offset=new float[5],velocity=new float[5];
        void step(float drive,float weight){
            System.arraycopy(offset,0,previous,0,5);
            for(int pass=0;pass<4;pass++){
                for(int i=1;i<5;i++){
                    float bend=offset[i-1]-offset[i];
                    if(i<4)bend+=offset[i+1]-offset[i];
                    float force=(drive*(i*.25f)-offset[i])*.48f+bend*.74f;
                    velocity[i]=(velocity[i]+force*.25f/weight)*.885f;
                }
                for(int i=1;i<5;i++){
                    float next=offset[i]+velocity[i]*.25f;
                    offset[i]=Math.clamp(next,offset[i-1]-.95f,offset[i-1]+.95f);
                    if(next!=offset[i])velocity[i]*=.3f;
                }
            }
        }
        float sample(float t,float partial){
            float pos=Math.clamp(t,0,1)*4;
            int i=Math.min(3,(int)pos);
            return Mth.lerp(partial,Mth.lerp(pos-i,previous[i],previous[i+1]),
                    Mth.lerp(pos-i,offset[i],offset[i+1]));
        }
    }
    private static final WeakHashMap<LivingEntity,ClothMotion> ALL=new WeakHashMap<>();
    private final Chain tail=new Chain(),sway=new Chain(),lift=new Chain(),ties=new Chain(),twist=new Chain(),drape=new Chain(),tassel=new Chain();
    private float lastSpeed,lastVertical,lastYaw,partial,lastSide,lastHead;
    private Item layer;
    private int tick;
    static void update(EntityTickEvent.Post event){
        if(!(event.getEntity() instanceof LivingEntity e) || !e.level().isClientSide)return;
        var coat=RoxyWardrobe.Slot.COAT.get(e);
        if(coat.isEmpty()){ALL.remove(e);return;}
        double dx=e.getX()-e.xo,dz=e.getZ()-e.zo,dy=e.getY()-e.yo;
        if(dx*dx+dz*dz+dy*dy>4){ALL.remove(e);return;}
        var state=ALL.get(e);
        if(state==null || state.layer!=coat.getItem() || e.tickCount-state.tick>2){
            state=new ClothMotion();
            state.layer=coat.getItem();
            state.lastYaw=e.yBodyRot;
            state.lastHead=e.yHeadRot;
            ALL.put(e,state);
        }
        state.tick=e.tickCount;
        float yaw=e.yBodyRot*Mth.DEG_TO_RAD;
        float speed=(float)(dz*Mth.cos(yaw)-dx*Mth.sin(yaw));
        float lateral=(float)(dx*Mth.cos(yaw)+dz*Mth.sin(yaw));
        float turn=Math.clamp(Mth.wrapDegrees(e.yBodyRot-state.lastYaw),-35,35);
        float vertical=(float)dy;
        boolean soaked=e.isInWaterOrRain();
        float weight=.78f+Comfort.warmth(coat)*.09f+(soaked?.38f:0);
        float cross=Math.clamp(lateral-state.lastSide,-.24f,.24f);
        float headTurn=Math.clamp(Mth.wrapDegrees(e.yHeadRot-state.lastHead),-35,35);
        float flutter=travelWind(e.tickCount+e.getId(),speed,soaked)/weight;
        state.twist.step(Math.clamp((turn*.035f+cross*4+flutter)/weight,-.91f,.91f),weight);
        state.drape.step(Math.clamp((headTurn*.032f+turn*.014f+cross*2.3f)/weight,-.62f,.62f),weight);
        state.tassel.step(Math.clamp((vertical-state.lastVertical)*-3+inertiaForCord(speed,state.lastSpeed)+flutter,-.56f,1.17f),.52f);
        state.lastSide=lateral;
        state.lastHead=e.yHeadRot;
        float travel=Math.min(1,(float)Math.hypot(dx,dz)*4);
        float step=e.walkAnimation.position()*.6662f;
        float inertia=Math.clamp(speed-state.lastSpeed,-.3f,.3f);
        float swing=travel*Mth.sin(step);
        state.tail.step(Math.clamp((speed*7+inertia*5+travel*.37f*Mth.cos(step*2))/weight,-.2f,2.6f),weight);
        state.sway.step(Math.clamp(lateral*6+turn*.044f+swing*.62f,-1.6f,1.6f),weight);
        state.lift.step(Math.clamp((vertical-state.lastVertical)*3+travel*(.32f+.4f*Mth.cos(step*2)),-.45f,1.35f),weight);
        state.ties.step(Math.clamp(1.4f*swing+turn*.055f+lateral*8,-2.1f,2.1f),.63f);
        state.lastSpeed=speed; state.lastVertical=vertical; state.lastYaw=e.yBodyRot;
    }
    private static float travelWind(int tick,float speed,boolean wet){
        float t=tick*.58f;
        return Math.min(1,Math.abs(speed)*5)*(wet?.08f:.23f)*(Mth.sin(t)+.53f*Mth.sin(t*1.7f));
    }
    private static float inertiaForCord(float current,float previous){
        return Math.max(0,previous-current)*3.8f;
    }
    float twist(float t){return twist.sample(t,partial);}
    float nape(float t){return drape.sample(t,partial);}
    float swing(float t){return tassel.sample(t,partial);}
    static ClothMotion sample(LivingEntity wearer,float partial){
        var state=ALL.get(wearer);
        if(state!=null)state.partial=Math.clamp(partial,0,1);
        return state;
    }
    // Coordinates are model pixels. Pin shoulders and pocket tops, let free edges move.
    float side(float t){return sway.sample(t,partial);}
    float back(float t){return Math.max(0,tail.sample(t,partial));}
    float rise(float t){return lift.sample(t,partial);}
    float cord(float t){return ties.sample(t,partial);}
}
