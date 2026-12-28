package dev.afterfall.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.WeakHashMap;
import mod.pbj.client.GunClientState;
import mod.pbj.item.GunItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import static net.minecraft.util.Mth.*;

/** Weapon space is common to the two hands. Dimensions in Roxy model pixels. */
public final class JellyPose {
    enum Profile {
        PISTOL(0,6.2f,.20f),COMPACT(5.5f,5.05f,.12f),RIFLE(7.2f,4.45f,.14f),PUMP(7.6f,4.3f,.24f);
        final float fore,reach,kick;
        Profile(float fore,float reach,float kick){this.fore=fore;this.reach=reach;this.kick=kick;}
    }
    static Profile profile(String name){
        return switch(name){
            case "glock17","glock18","m1911a1","m9","deserteagle","p30l","usp","p250" -> Profile.PISTOL;
            case "mp5","mp7","p90","ump45","vector","uzi" -> Profile.COMPACT;
            case "m870","m590","spas12" -> Profile.PUMP;
            default -> Profile.RIFLE;
        };
    }

    private static final class State {
        ItemStack held=ItemStack.EMPTY;
        final Matrix4f frame=new Matrix4f();
        int ammo,shot=-200,seen;
        int passStart=-100;
        boolean passing;
        float rest,previousRest,check,previousCheck;
        float clearance,oldClearance,carry,oldCarry,task,oldTask,trail,oldTrail,wall,oldWall,dip,oldDip,low,oldLow;
        float aim,oldAim,flash,ads,oldAds,sprint,oldSprint,pump,magSide,magDown;
        GunAction action=new GunAction();
    }
    private static final WeakHashMap<LivingEntity,State> STATES=new WeakHashMap<>();
    private static State drawing;
    private static boolean npc;
    public static boolean drawingNpc(){return npc;}
    private JellyPose(){}

    // A pair of short traces follows the bore and the outer edge of the stock.
    // Feed a single weight into the shared weapon frame so neither wrist slips.
    private static float obstruction(LivingEntity owner,Profile profile,int sign){
        var aim=owner.getViewVector(1);
        double length=switch(profile){
            case PISTOL -> .98;
            case COMPACT -> 1.21;
            case RIFLE -> 1.64;
            case PUMP -> 1.78;
        };
        var eye=owner.getEyePosition().add(0,-.17,0);
        var offset=new org.joml.Vector2f((float)aim.z,(float)-aim.x).mul(.22f*sign);
        float result=0;
        for(int i=0;i<2;i++){
            var from=eye.add(i*offset.x,0,i*offset.y);
            var hit=owner.level().clip(new net.minecraft.world.level.ClipContext(from,from.add(aim.scale(length)),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,owner));
            if(hit.getType()!=net.minecraft.world.phys.HitResult.Type.MISS)
                result=Math.max(result,Stride.ease((float)((length-from.distanceTo(hit.getLocation()))/(length*.68))));
        }
        return result;
    }

    private static float crossing(LivingEntity owner,Profile profile){
        var from=owner.getEyePosition().add(0,-.19,0);
        var end=from.add(owner.getViewVector(1).scale(switch(profile){
            case PISTOL -> 1.12;
            case COMPACT -> 1.43;
            case RIFLE -> 1.81;
            case PUMP -> 1.95;
        }));
        var bounds=new net.minecraft.world.phys.AABB(from,end).inflate(.24);
        for(var other:owner.level().getEntitiesOfClass(LivingEntity.class,bounds,
                e->e!=owner && e.isAlive() && !e.isSpectator()
                && (e instanceof net.minecraft.world.entity.npc.Villager || e instanceof Player))){
            var box=other.getBoundingBox().inflate(.14);
            if(box.contains(from) || box.clip(from,end).isPresent())return 1;
        }
        return 0;
    }

    static void pose(RoxyModel<?> rig,LivingEntity owner,float partial){
        var held=dev.afterfall.ArmedSurvivors.weapon(owner);
        var gun=(GunItem)held.getItem();
        var k=profile(gun.getName());
        int sign=owner.getMainArm()==HumanoidArm.RIGHT?-1:1;
        var lead=sign<0?rig.rightArm:rig.leftArm;
        var other=sign<0?rig.leftArm:rig.rightArm;
        var mode=GunItem.getFireModeInstance(held);
        int rounds=mode==null?0:GunItem.getAmmo(held,mode);
        var m=STATES.computeIfAbsent(owner,key->new State());
        int tick=owner.tickCount;
        if(m.held.getItem()!=gun || tick-m.seen>10 || m.seen>tick){
            m.held=new ItemStack(gun);m.ammo=rounds;m.shot=tick-100;m.aim=m.oldAim=0;
            m.wall=m.oldWall=obstruction(owner,k,sign);
            m.trail=m.oldTrail=m.carry=m.oldCarry=m.clearance=m.oldClearance=0;
            m.action=new GunAction();m.ads=m.oldAds=m.sprint=m.oldSprint=0;
        }
        if(rounds<m.ammo)m.shot=tick;
        m.ammo=rounds;
        float now=tick+partial;
        GunClientState state=owner==Minecraft.getInstance().player?GunClientState.getMainHeldState():null;
        var guard=dev.afterfall.ArmedSurvivors.pose(owner);
        var load=guard.loading()?GunAction.survivor(guard,owner.level().getGameTime(),partial)
                :m.action.update(owner,held,gun,state,now);
        boolean ads=state!=null?state.isAiming():guard.aiming() || GunItem.isAiming(held);
        if(m.seen!=tick){
            m.seen=tick;
            m.oldAim=m.aim;
            m.previousRest=m.rest;m.previousCheck=m.check;
            boolean idle=owner instanceof net.minecraft.world.entity.npc.Villager && !ads && !guard.loading() && tick-m.shot>20;
            m.rest=clamp(m.rest+(idle?.094f:-.39f),0,1);
            boolean checking=idle && dev.afterfall.SurvivorLife.has(owner,dev.afterfall.SurvivorLife.INSPECT);
            m.check=clamp(m.check+(checking?.12f:-.24f),0,1);
            m.oldWall=m.wall;
            m.oldTask=m.task;
            boolean pass=dev.afterfall.ArmedSurvivors.work(owner)==3;
            if(pass && !m.passing)m.passStart=tick;
            m.passing=pass;
            boolean working=dev.afterfall.ArmedSurvivors.work(owner)!=0 && !guard.loading() && !ads;
            m.task=GunAction.taskBlend(m.task,working);
            m.oldLow=m.low;
            m.low=GunAction.lowReady(m.low,crossing(owner,k));
            float crowd=obstruction(owner,k,sign);
            m.wall+=(crowd-m.wall)*(crowd>m.wall?.72f:.34f);
            m.oldClearance=m.clearance;
            m.clearance=GunAction.clearance(m.clearance,m.wall,m.low);
            m.oldTrail=m.trail;
            m.oldDip=m.dip;
            float tiltDelta=clamp(owner.getXRot()-owner.xRotO,-25,25)*DEG_TO_RAD;
            m.dip=clamp(.50f*m.dip-.17f*tiltDelta,-.085f,.085f);
            // Lag a heavy fore-end a little through turns and let the sight
            // catch up as the stock settles. A shot always uses the aim axis.
            float inertia=switch(k){
                case PISTOL -> .10f;
                case COMPACT -> .18f;
                case RIFLE -> .26f;
                case PUMP -> .32f;
            };
            float yawDelta=wrapDegrees(owner.yHeadRot-owner.yHeadRotO)*DEG_TO_RAD;
            m.trail=clamp(.53f*m.trail+inertia*yawDelta,-.125f,.125f);
            m.oldAds=m.ads;
            m.oldSprint=m.sprint;
            boolean ready=ads || tick-m.shot<24;
            m.oldCarry=m.carry;
            m.carry=GunAction.carry(m.carry,owner.walkAnimation.speed()>.1f,
                    ready || working || guard.loading() || owner.isSprinting());
            m.aim+=((ready?1:0)-m.aim)*(ready?.48f:.26f);
            m.ads+=((ads?1:0)-m.ads)*.46f;
            m.sprint+=((owner.isSprinting()?1:0)-m.sprint)*(owner.isSprinting()?.30f:.46f);
        }
        float t=now-m.shot;
        m.flash=clamp(1-t/1.65f,0,1);
        float pulse=GunAction.recoil(t);
        float tilt=load.tilt();
        float work=lerp(partial,m.oldTask,m.task)*(1-tilt)*Stride.ease((t-1)/3);
        float pass=GunAction.handoff((now-m.passStart)/18)*work;
        float wrap=sin(.56f*now)*work*(1-pass);
        float reset=GunAction.recover(t)*(1-tilt)*(1-.68f*lerp(partial,m.oldAds,m.ads));
        float tuck=(1-work)*lerp(partial,m.oldWall,m.wall)*(1-.63f*tilt)*Stride.ease((t-1)/2);
        float low=(1-work)*lerp(partial,m.oldLow,m.low)*(1-tilt)*(1-tuck)*Stride.ease((t-1)/3);
        float sight=lerp(partial,m.oldAds,m.ads)*(1-tilt)*(1-low);
        float sprint=lerp(partial,m.oldSprint,m.sprint)*(1-sight)*(1-tilt);
        float aim=lerp(partial,m.oldAim,m.aim)*(1-sprint)*(1-tilt);
        float turn=clamp(rig.head.yRot,-1.2f,1.2f);
        float trail=lerp(partial,m.oldTrail,m.trail)*(1-.68f*sight)*Stride.ease((t-1)/3);
        var motion=Motion.sample(owner,partial);
        float phase=2*PI*motion.cyclePosition(1);
        float moving=motion.at(motion.move)*(1-motion.at(motion.air));
        float swing=sin(phase-.48f)*moving;
        float step=cos(2*phase-.6f)*moving;
        float lateral=motion.at(motion.side);
        float brace=motion.at(motion.crouch);
        float steady=(1-.87f*sight)*(1-.75f*tilt)*(1-.46f*brace);
        float carry=lerp(partial,m.oldCarry,m.carry)*(1-aim)*(1-tuck)*(1-low)*(1-work)*(1-tilt);
        float plant=guard.loading() && guard.shells()==0
                ?GunAction.plant((owner.level().getGameTime()-guard.start()+partial)/guard.duration()):0;
        float raise=GunAction.present(aim)*(1-work)*(1-low)*(1-tilt)*(1-tuck)*Stride.ease((t-1)/3);
        float impact=GunAction.heel(phase)*moving*steady*(1-tuck)*(1-work);
        float sway=swing*(.19f+.46f*sprint)*steady;
        float bounce=step*(.12f+.26f*sprint)*steady;
        float settle=.06f*motion.at(motion.squash);
        float absorb=GunAction.stock(t)*(k==Profile.PUMP?1.02f:k==Profile.RIFLE?.76f:.53f)*(1-.24f*brace);
        float follow=lerp(partial,m.oldDip,m.dip)*(1-.8f*sight)*(1-tilt)*Stride.ease((t-1)/3);
        float breath=sin(.102f*now+owner.getId())*(1-moving)*steady*(1-tuck);
        float close=lerp(partial,m.oldClearance,m.clearance)*(1-tilt)*(1-work)*Stride.ease((t-1)/3);
        float settleShot=GunAction.settleStock(t)*(1-tilt)*(1-work)*(1-.65f*sight);
        float shoulder=absorb*(1-tilt)-settleShot*.12f;
        float seat=load.seat();
        // Pivot under the cheek. Keep pitch about the shoulder so sight and
        // barrel stay collinear even on steep terrain.
        float view=clamp(owner.getViewXRot(partial)*DEG_TO_RAD,-1.12f,1.12f);
        float swat=owner instanceof net.minecraft.world.entity.npc.Villager?owner.getAttackAnim(partial):0;
        float push=sin(PI*swat);
        float rest=lerp(partial,m.previousRest,m.rest)*(1-tilt)*(1-tuck)*(1-low)*(1-work)*(1-aim);
        float check=lerp(partial,m.previousCheck,m.check)*rest;
        float pitch=rest*(.46f-.26f*carry)-.72f*check-.055f*raise+.022f*impact+carry*(.29f+.032f*step)-.048f*plant+.83f*work+.68f*low-.16f*push+.81f*tuck+.115f*(1-aim)*Stride.ease((t-1)/3)+.415f*sprint-.365f*tilt-pulse*k.kick
                +steady*(.015f*step+.043f*sprint*swing)+settle+follow+.010f*breath-.043f*seat;
        m.pump=k==Profile.PUMP?2.02f*GunAction.pump(t)*(1-tilt):0;
        float roll=sign*(.49f*check+.08f*close-.028f*settleShot+.078f*raise+.14f*carry-.06f*plant+.16f*low+.085f*GunAction.belt(load.out()))+.49f*sign*push+.35f*trail-.085f*lateral*(1-sight)+sign*(.19f*tuck+.41f*sprint+.43f*tilt+.062f*load.out()-.065f*load.seat()+.024f*pulse)+.052f*sway+sign*.036f*reset+sign*(.041f*shoulder-.046f*m.pump);
        float side=sign*(1.56f*work+.16f*reset+1.45f+.41f*aim-.48f*sight+.53f*tilt)+sway;
        float height=.83f*rest-1.1f*check-.22f*raise+.14f*impact+.47f*carry-.23f*plant+1.11f*work-.22f*reset+.64f*low+2.38f-.96f*aim-.74f*sight+.68f*sprint+.68f*tilt+bounce-.19f*load.seat()-.32f*brace+.062f*breath-.095f*shoulder;
        float reach=k.reach-.74f*rest-.49f*check-(k==Profile.PISTOL?.34f:.86f)*close-.43f*raise-.45f*carry-.95f*low+1.62f*push-1.17f*tuck+.38f*aim-.87f*sprint-.69f*tilt-.48f*brace-.32f*moving*(1-sight);
        var frame=m.frame.translation(rig.body.x,rig.body.y,rig.body.z)
                .rotateY(turn-trail).rotateX(view).translate(side,height,shoulder+.11f*step*steady+.18f*load.out())
                .rotateY(sign*(.11f*carry+.21f*work+.35f*tuck+.43f*sprint+.34f*tilt)).rotateX(pitch).rotateZ(roll)
                .translate(0,0,-reach);
        RoxyModel.blockHand(lead.getChild("elbow").getChild("wrist"),true);
        hold(lead,sign,new Matrix4f(frame).translate(sign*1.23f,.35f,1.54f).rotateX(-HALF_PI).rotateY(-sign*HALF_PI));
        m.magDown=load.out()*(k==Profile.PISTOL?4.65f:k==Profile.COMPACT?6.12f:5.45f)-.26f*load.seat();
        m.magSide=-sign*GunAction.belt(load.out())*2.07f;
        m.magDown+=.44f*GunAction.belt(load.out());
        if(owner instanceof Player && !owner.getOffhandItem().isEmpty())return;
        RoxyModel.blockHand(other.getChild("elbow").getChild("wrist"),true);
        boolean pistol=k==Profile.PISTOL;
        float gripX=-sign*(pistol?1.51f:k==Profile.COMPACT?1.08f:1.24f);
        float gripY=pistol?.43f:k==Profile.PUMP?-1.12f:-.96f;
        float gripZ=pistol?1.2f:.64f*tuck+.36f*brace-k.fore+1.45f+m.pump+(k==Profile.RIFLE?.83f:k==Profile.PUMP?.42f:0);
        float well=switch(k){
            case PISTOL -> -1.2f;
            case COMPACT -> -4.8f;
            case RIFLE -> -4.2f;
            case PUMP -> -3.55f;
        };
        float release=load.hand();
        float arc=4*release*(1-release);
        var support=new Matrix4f(frame).translate(
                lerp(release,gripX,-sign*(1.3f+.95f*load.shell()+.68f*arc)+m.magSide),
                lerp(release,gripY,(pistol?2.2f:1.74f)+m.magDown+2.65f*load.shell())+.85f*arc+.38f*GunAction.belt(load.out()),
                lerp(release,gripZ,well+1.48f*load.shell()));
        support.rotateX(-1.76f+.44f*release+.15f*load.out()).rotateY(sign*lerp(release,pistol?1.35f:.82f,1.22f));
        if(work>0){
            // Keep the gun in the dominant hand. The free hand reaches
            // out from the shoulder independently of the lowered barrel.
            var reachHand=new Matrix4f().translation(rig.body.x,rig.body.y,rig.body.z)
                    .rotateY(turn).translate(-sign*(2.6f+.55f*wrap),4.1f+.75f*wrap-1.5f*pass,-9.1f-.55f*wrap-1.8f*pass)
                    .rotateX(-1.2f+.25f*wrap-.35f*pass).rotateY(sign*.69f);
            var pos=support.getTranslation(new Vector3f()).lerp(reachHand.getTranslation(new Vector3f()),work);
            var wrist=support.getNormalizedRotation(new Quaternionf()).slerp(reachHand.getNormalizedRotation(new Quaternionf()),work);
            support.translationRotate(pos,wrist);
        }
        hold(other,-sign,support);
    }

    // The item renderer scales Jelly's base pack to one quarter. Move the
    // visible mechanism by exactly the same amount as the hand in model space.
    public static boolean shiftPart(PoseStack stack,String bone){
        var m=drawing;
        if(m==null)return false;
        if((bone.equals("magazine") || bone.equals("magazine2")) && (m.magDown!=0 || m.magSide!=0)){
            stack.pushPose();
            stack.translate(-m.magSide/4,-m.magDown/4,0);
        }else if(bone.equals("pump") && m.pump!=0){
            stack.pushPose();
            stack.translate(0,0,m.pump/4);
        }else return false;
        return true;
    }

    // Bend the elbow down and outward, then express the palm rotation relative
    // to that forearm. Preserve the contact point through the recoil arc.
    static void hold(ModelPart arm,int sign,Matrix4f target){
        var fore=arm.getChild("elbow");
        var hand=fore.getChild("wrist");
        Vector3f end=target.getTranslation(new Vector3f());
        var root=new Vector3f(arm.x,arm.y,arm.z);
        var delta=new Vector3f(end).sub(root);
        float len=Math.max(.001f,delta.length());
        var axis=delta.div(len);
        float a=(float)Math.hypot(fore.x,fore.y),b=hand.y;
        float d=clamp(len,Math.abs(a-b)+.02f,a+b-.05f);
        root.fma(len-d,axis);
        float along=(a*a+d*d-b*b)/(2*d);
        var pole=new Vector3f(sign*.62f,1,.48f);
        pole.fma(-pole.dot(axis),axis);
        if(pole.lengthSquared()<.0001f)pole.set(0,0,1).cross(axis);
        var upper=new Vector3f(axis).mul(along).fma(sqrt(Math.max(0,a*a-along*along)),pole.normalize());
        var q=new Quaternionf().rotationTo(new Vector3f(fore.x,fore.y,0).normalize(),new Vector3f(upper).normalize());
        var lower=new Quaternionf().rotationTo(new Vector3f(0,1,0),new Vector3f(end).sub(root).sub(upper).normalize());
        arm.setPos(root.x,root.y,root.z);
        rotate(arm,q);
        rotate(fore,new Quaternionf(q).invert().mul(lower));
        rotate(hand,new Quaternionf(lower).invert().mul(target.getNormalizedRotation(new Quaternionf())));
    }
    private static void rotate(ModelPart part,Quaternionf q){
        var basis=new Matrix4f().rotation(q.normalize());
        double horizontal=Math.hypot(basis.m00(),basis.m01());
        float x=horizontal<1e-6?0:(float)Math.atan2(basis.m12(),basis.m22());
        float z=horizontal<1e-6?(float)Math.atan2(-basis.m10(),basis.m11()):(float)Math.atan2(basis.m01(),basis.m00());
        part.setRotation(x,(float)Math.atan2(-basis.m02(),horizontal),z);
    }

    // NPCs have no player fire packets. Draw a brief muzzle flare at the end
    // of the base-pack barrel, in the same recoil frame as the item.
    private static void flash(PoseStack stack,MultiBufferSource buffers,String name,float strength){
        float z=switch(name){
            case "glock17" -> -7.22f;
            case "mp5" -> -13.52f;
            case "m4a1" -> -19.31f;
            case "m870" -> -21.16f;
            default -> 0;
        };
        if(z==0)return;
        float y=switch(name){case "glock17" -> -2.60f;case "m4a1" -> -3.09f;default -> -2.86f;};
        var out=buffers.getBuffer(net.minecraft.client.renderer.RenderType.lightning());
        var m=stack.last().pose();
        for(int j=0;j<2;j++)for(int i=0;i<8;i++){
            float a=PI*i/4,b=a+PI/4;
            float r=(j==0?1.42f:.58f)*strength;
            int alpha=j==0?145:235;
            out.addVertex(m,0,y/16,(z+.35f)/16).setColor(255,185,75,alpha);
            out.addVertex(m,r*cos(a)/16,(y+r*sin(a))/16,(z-.45f)/16).setColor(255,155,45,alpha);
            out.addVertex(m,0,y/16,(z-3.3f*strength)/16).setColor(255,238,168,42);
            out.addVertex(m,r*cos(b)/16,(y+r*sin(b))/16,(z-.45f)/16).setColor(255,185,55,alpha);
        }
    }

    static void draw(LivingEntity owner,ItemStack item,HumanoidArm side,PoseStack stack,MultiBufferSource buffers,int light){
        var state=STATES.get(owner);
        if(state==null || state.held.getItem()!=item.getItem())return;
        var matrix=state.frame;
        stack.translate(matrix.m30()/16,matrix.m31()/16,matrix.m32()/16);
        stack.mulPose(matrix.getNormalizedRotation(new Quaternionf()));
        if(!(owner instanceof Player) && state.flash>0 && item.getItem() instanceof GunItem gun)
            flash(stack,buffers,gun.getName(),state.flash);
        stack.translate(.25f/16,-1.75f/16,-3.25f/16);
        stack.scale(-1,-1,1);
        var before=drawing;
        drawing=state;
        boolean previous=npc;
        npc=!(owner instanceof Player);
        try{
            Minecraft.getInstance().getItemRenderer().renderStatic(owner,item,ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    false,stack,buffers,owner.level(),light,OverlayTexture.NO_OVERLAY,owner.getId());
        }finally{npc=previous;drawing=before;}
    }
}
