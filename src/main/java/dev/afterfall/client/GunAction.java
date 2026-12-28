package dev.afterfall.client;

import mod.pbj.client.GunClientState;
import dev.afterfall.ArmedSurvivors.Pose;
import mod.pbj.item.GunItem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import static dev.afterfall.client.Stride.ease;
import static net.minecraft.util.Mth.*;

/** One tracker per rendered holder. The ammo counter changes at the start of
 * a reload, so only Jelly's current phase and iteration drive the hand path. */
final class GunAction {
    record Load(float tilt,float hand,float out,float seat,float shell){
        static final Load REST=new Load(0,0,0,0,0);
    }
    private GunItem.ReloadPhase phase;
    private int iteration=-1;
    private float began,duration;
    private float released;
    private Load last=Load.REST,tail=Load.REST;

    Load update(LivingEntity owner,ItemStack stack,GunItem gun,GunClientState state,float now){
        var next=state!=null && state.isReloading()?state.getReloadPhase():null;
        int count=next==null?-1:state.getReloadIterationIndex();
        if(next!=phase || count!=iteration){
            if(next==null){
                released=now;
                tail=last;
            }else{
                began=now;
                duration=Math.max(1,gun.getReloadingCooldownTime(next,owner,state,stack)/50f);
            }
            phase=next;
            iteration=count;
        }
        if(next==null){
            float blend=1-ease((now-released)/4);
            return new Load(tail.tilt*blend,tail.hand*blend,tail.out*blend,tail.seat*blend,tail.shell*blend);
        }
        float t=clamp((now-began)/duration,0,1);
        if(!gun.requiresPhasedReload() || JellyPose.profile(gun.getName())!=JellyPose.Profile.PUMP)last=magazine(t);
        else last=switch(next){
            case PREPARING -> new Load(ease(t),ease(t),0,0,0);
            case RELOADING -> new Load(1,1,0,0,shell(t));
            case COMPLETETING -> new Load(1-ease(t),1-ease(t),0,0,0);
        };
        return last;
    }

    static Load survivor(Pose pose,long time,float partial){
        if(!pose.loading())return Load.REST;
        float elapsed=time-pose.start()+partial;
        if(elapsed<=0 || elapsed>=pose.duration())return Load.REST;
        if(pose.shells()==0)return magazine(elapsed/pose.duration());
        if(elapsed<Pose.OPEN){
            float lift=ease(elapsed/Pose.OPEN);
            return new Load(lift,lift,0,0,0);
        }
        float feed=elapsed-Pose.OPEN;
        if(feed<pose.shells()*Pose.FEED)return new Load(1,1,0,0,shell(feed%Pose.FEED/Pose.FEED));
        float lower=ease((pose.duration()-elapsed)/Pose.CLOSE);
        return new Load(lower,lower,0,0,0);
    }

    static Load magazine(float t){
        // Catch the base, clear the well, change at the belt, seat and return.
        float lift=ease(t/.21f)*(1-ease((t-.76f)/.24f));
        float reach=ease(t/.2f)*(1-ease((t-.77f)/.21f));
        float drop=ease((t-.21f)/.21f)*(1-ease((t-.51f)/.22f));
        float tap=ease((t-.68f)/.05f)*(1-ease((t-.73f)/.06f));
        return new Load(lift,reach,drop,tap,0);
    }
    static float shell(float t){return ease(t/.42f)*(1-ease((t-.5f)/.43f));}

    // Ease the long gun down as a teammate crosses the muzzle. The
    // obstruction is expressed as a fraction of the available barrel length.
    // Ease into a diagonal carry on the move. Bring the stock up faster
    // than it drops so a newly acquired target wins over the walk cycle.
    static float carry(float previous,boolean moving,boolean engaged){
        return clamp(previous+(moving && !engaged?.105f:-.32f),0,1);
    }
    // Delayed pressure on the support hand follows the stock into the
    // shoulder. No residual drift after the sights have settled.
    static float present(float aim){
        float t=clamp(aim,0,1);
        return 16*t*t*(1-t)*(1-t);
    }
    static float heel(float phase){
        float contact=Math.max(0,cos(2*phase-.26f));
        return contact*contact*contact;
    }
    // Pull stock in while clearing a corner and relax the wrists during
    // the release. The response is damped on exit to avoid snapping back.
    static float clearance(float old,float wall,float crossing){
        float target=clamp(Math.max(wall,crossing),0,1);
        return lerp(target>old?.63f:.20f,old,target);
    }

    static float settleStock(float elapsed){
        return ease((elapsed-1.35f)/1.55f)*(1-ease((elapsed-2.9f)/3.45f));
    }
    static float plant(float t){
        return ease((t-.68f)/.13f)*(1-ease((t-.81f)/.19f));
    }

    static float handoff(float phase){
        return ease(phase/.43f)*(1-ease((phase-.68f)/.32f));
    }

    static float taskBlend(float previous,boolean working){
        return working?Math.min(1,previous+.18f):Math.max(0,previous-.34f);
    }

    static float lowReady(float previous,float obstruction){
        float goal=clamp(obstruction,0,1);
        return lerp(goal>previous?.68f:.24f,previous,goal);
    }

    // Lift the baseplate clear of the magazine well before the hand
    // sweeps out toward the belt. Reverse that path for the insertion.
    static float belt(float drop){return ease((drop-.27f)/.73f);}

    static float pump(float t){
        return ease((t-2)/4)*(1-ease((t-7)/4));
    }
    // The shot sends the stock back before the fore-end finishes rising.
    // Follow with a slower return to the shoulder, independent of barrel pitch.
    static float stock(float t){
        return t<0 || t>=7?0:(.54f+.46f*ease(t/.8f))*(1-ease((t-.8f)/5.7f));
    }
    static float recover(float t){
        return ease((t-1)/2.4f)*(1-ease((t-3.4f)/4.6f));
    }
    static float recoil(float t){
        // Fast climb followed by a damped return, including a slight undershoot.
        return t<0 || t>=8?0:(float)Math.exp(-.46f*t)*sin(t*1.17f+.55f)*(1-ease((t-5)/3));
    }
}
