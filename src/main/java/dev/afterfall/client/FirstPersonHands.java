package dev.afterfall.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import org.joml.Vector3f;
import org.joml.Matrix4f;
import static net.minecraft.util.Mth.*;

/** The same finger solution and item origin as the external rig. Position the
 * wrist in camera space and solve back to the shoulder so FOV never detaches it. */
final class FirstPersonHands {
    private final RoxyModel<LocalPlayer> regular=new RoxyModel<>(false,true);
    private final RoxyModel<LocalPlayer> roxy=new RoxyModel<>(false);

    // Vanilla folds attack cooldown into equip progress. Only travel off-screen
    // while changing items, including the short rise of the incoming stack.
    static final class Swap {
        private int lastChange=Integer.MIN_VALUE;
        float amount(int tick,boolean outgoing,float progress){
            if(outgoing)lastChange=tick;
            if(tick<lastChange || progress<.01f && !outgoing)lastChange=Integer.MIN_VALUE;
            return lastChange>=tick-4?progress:0;
        }
    }
    private final Swap mainSwap=new Swap(),offSwap=new Swap();

    void render(RenderHandEvent event){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || mc.getCameraEntity()!=p || !mc.options.getCameraType().isFirstPerson()
                || p.isInvisible() || p.isSpectator() || p.isScoping() || p.isSleeping()
                || p.isAutoSpinAttack() || !RoxyClient.supported(p))return;
        if(p.getMainHandItem().getItem() instanceof mod.pbj.item.GunItem)return;
        var hand=event.getHand();
        var item=event.getItemStack();
        boolean same=net.minecraft.world.item.ItemStack.isSameItem(item,p.getItemInHand(hand));
        float swap=(hand==InteractionHand.MAIN_HAND?mainSwap:offSwap).amount(p.tickCount,!same,event.getEquipProgress());
        // The item renderer lowers the outgoing stack before revealing the incoming one.
        // Use the event's stack throughout the transition, including the last empty frame.
        var side=hand==InteractionHand.MAIN_HAND?p.getMainArm():p.getMainArm().getOpposite();
        var grip=Grip.select(p,item);
        if(grip!=null && grip.kind==Grip.Kind.SPECIAL)return;
        var other=Grip.select(p,side.getOpposite());
        event.setCanceled(true);
        if(grip==null && (hand==InteractionHand.OFF_HAND || twoHands(other,p.isUsingItem())))return;
        float partial=event.getPartialTick();
        boolean using=p.isUsingItem() && p.getUsedItemHand()==hand && same;
        var rig=RoxyClient.useAvatar(p)?roxy:regular;
        rig.dress(p,partial);
        var mo=Motion.sample(p,partial);
        float elapsed=using?p.getTicksUsingItem()+partial:0;
        boolean both=other==null && !item.isEmpty() && (twoHands(grip,using) || grip!=null && Grip.heavy(item));
        var view=new View(grip,using,both,event.getSwingProgress(),swap,WorldContact.camera(p,side,grip,partial),
                using?clamp(elapsed/17f,0,1):0,using?Grip.useLift(elapsed,6):0,
                using?Grip.useLift(elapsed,p.getUseItemRemainingTicks()-partial):0,elapsed,p.tickCount+partial,
                Body.of(mo));
        int sign=side==HumanoidArm.RIGHT?-1:1;
        float guard=other!=null && other.kind==Grip.Kind.SHIELD && p.isUsingItem()
                && p.getUsedItemHand()!=hand ? Grip.useLift(p.getTicksUsingItem()+partial,6) : 0;
        lead(rig,sign,view,guard);
        show(rig,p,event,side,grip,true);
        if(both){
            support(rig,-sign,view);
            show(rig,p,event,side.getOpposite(),grip,false);
        }
    }
    private static boolean twoHands(Grip grip,boolean using){
        return grip!=null && (grip.kind==Grip.Kind.CROSSBOW || using && grip.kind==Grip.Kind.BOW);
    }
    /** The wearer's own motion, read from the state that drives the third-person rig. */
    record Body(float phase,float move,float run,float crouch,float air,float fall,float squash,float bank,float side,float flinch,float tired){
        static final Body STILL=new Body(0,0,0,0,0,0,0,0,0,0,0);
        static Body of(Motion m){
            return new Body(2*PI*m.cyclePosition(1),m.at(m.move),m.at(m.run),m.at(m.crouch),m.at(m.air),m.at(m.fall),m.at(m.squash),
                    m.at(m.bank),m.side.at(m.partial),m.at(m.flinch),m.at(m.tired));
        }
    }
    record View(Grip grip,boolean using,boolean both,float swing,float equip,float near,float pull,float raise,float lift,
                float elapsed,float age,Body body){}

    private void show(RoxyModel<LocalPlayer> rig,LocalPlayer p,RenderHandEvent e,HumanoidArm side,Grip grip,boolean holds){
        var stack=e.getPoseStack();
        stack.pushPose();
        stack.scale(-1,-1,1);
        RoxyModel.cover(side==HumanoidArm.RIGHT?rig.rightArm:rig.leftArm,RoxyClient.gloves(p));
        rig.renderShoulder(p,side,stack,e.getMultiBufferSource(),e.getPackedLight(),OverlayTexture.NO_OVERLAY);
        rig.renderPlayerArm(p,side,stack,e.getMultiBufferSource(),e.getPackedLight(),OverlayTexture.NO_OVERLAY);
        RoxyModel.cover(side==HumanoidArm.RIGHT?rig.rightArm:rig.leftArm,false);
        if(grip!=null && holds){
            rig.toWrist(side,stack);
            grip.draw(p,e.getItemStack(),side,stack,e.getMultiBufferSource(),e.getPackedLight());
        }
        stack.popPose();
    }

    /** Pose the hand that carries the item, or the bare main hand. Camera space, model pixels. */
    static void lead(RoxyModel<?> rig,int sign,View v,float guard){
        var arm=sign<0?rig.rightArm:rig.leftArm;
        var wrist=arm.getChild("elbow").getChild("wrist");
        var grip=v.grip;
        var b=v.body;
        float raise=v.raise,pull=v.pull,near=v.near,quiet=v.using?.3f:1;
        float reach=13.85f,y=4.16f,breadth=6.45f,pitch=-1.93f,yaw=sign*.46f,roll=0;
        RoxyModel.handPose(arm,sign,false,grip!=null,false,b.phase,b.move,v.age,sin(PI*v.swing));
        if(grip==null){
            wrist.yRot=-sign*.82f;
            roll=sign*.28f;
        }else{
            grip.fingers.apply(wrist,sign);
            wrist.yRot=-sign*grip.kind.turn;
            switch(grip.kind){
                case SHIELD -> {
                    reach=lerp(raise,13.81f,15.94f);breadth=lerp(raise,10.15f,7.28f);y=lerp(raise,7.32f,3.28f);
                    yaw=sign*lerp(raise,.32f,.108f);pitch=lerp(raise,-1.44f,-1.54f);
                }
                case BOW -> {
                    reach=lerp(raise,14.87f,16.95f);breadth=lerp(raise,8.46f,6.65f);y=lerp(raise,4.22f,2.64f);
                    pitch=lerp(raise,-1.74f,-1.55f);yaw=-sign*lerp(raise,.75f,.83f);
                    // A held draw trembles once the arm is loaded.
                    y+=.05f*pull*sin(v.age*1.9f);breadth+=.04f*pull*sin(v.age*2.6f);
                }
                case CROSSBOW -> {
                    reach=lerp(raise,15.83f,16.87f);breadth=lerp(raise,4.21f,1.9f);y=lerp(raise,4.32f,2.90f);
                    yaw=sign*lerp(raise,.37f,.068f);pitch=lerp(raise,-1.72f,-1.66f);
                }
                case TRIDENT -> {reach=14.55f-pull*1.12f;y=3.14f-3.54f*pull;pitch=-1.49f+1.42f*pull;yaw=sign*.21f;}
                case BLOCK -> {reach=14.95f;pitch=-1.65f;breadth=6.29f;y=3.46f;yaw=-sign*.46f;}
                case FOOD,BOTTLE,FLAT -> {
                    reach=13.27f;pitch=-1.81f;breadth=5.68f;y=2.58f;yaw=-sign*.97f;
                    if(v.using && grip.kind!=Grip.Kind.FLAT){
                        boolean bottle=grip.kind==Grip.Kind.BOTTLE;
                        float lift=v.lift;
                        // Bites land in pairs with a pause to chew. A bottle tips further as it empties.
                        float chew=bottle?.10f*sin(v.elapsed*.9f):.34f*Math.max(0,sin(v.elapsed*1.32f))*(.55f+.45f*sin(v.elapsed*.33f));
                        breadth=lerp(lift,breadth,bottle?2.35f:2.86f);
                        reach=lerp(lift,reach,(bottle?10.96f:10.43f)-chew*.7f);
                        y=lerp(lift,y,(bottle?3.12f:4.04f)-chew);
                        pitch=lerp(lift,pitch,bottle?-2.05f-.011f*Math.min(28,v.elapsed):-1.67f-.16f*chew);
                        yaw=lerp(lift,yaw,-sign*(bottle?.38f:.57f));
                        roll=-sign*lift*(bottle?1.05f:.36f);
                    }
                }
                default -> {
                    // Keep the cutting edge on the weapon side of the reticle in the ready pose.
                    reach=15.35f;pitch=-1.69f;roll=-sign*.16f;breadth=8.22f;y=4.91f;
                    yaw=-sign*(grip.kind==Grip.Kind.BLADE?.84f:.91f);
                    if(v.both){breadth=7.86f;y=4.35f;reach=15.42f;yaw=-sign*.95f;pitch=-1.62f;}
                }
            }
        }
        // Weight. Hands trail the feet, sink on landing and float on the way down.
        float step=sin(b.phase-.5f),fall=sin(2*b.phase-.4f);
        breadth+=quiet*(.30f*b.move*(1+.9f*b.run)*step+sign*b.side*2.6f)+.10f*sin(v.age*.073f);
        y+=quiet*(.26f*b.move*(1+.8f*b.run)*fall+.62f*b.squash-.75f*b.air*clamp(-b.fall*1.4f,-.5f,1))
                +(.10f+.10f*b.tired)*sin(v.age*(.082f+.03f*b.tired))+.55f*b.flinch;
        roll+=quiet*(.45f*b.bank+.028f*b.move*step);
        reach+=quiet*(-.35f*b.run-.28f*b.squash)+.25f*b.crouch;
        if(!v.using){
            // Running lowers a weapon across the body and pumps a free fist.
            float run=b.run*b.move*(1-Stride.ease(v.swing*6)*Stride.ease((1-v.swing)*4));
            if(grip==null){y+=1.15f*run;reach+=1.6f*run*sin(b.phase+(sign<0?PI:0));pitch+=.22f*run;}
            else if(grip.kind==Grip.Kind.BLADE || grip.kind==Grip.Kind.TOOL || grip.kind==Grip.Kind.ROD){
                y+=.75f*run;pitch+=.24f*run;yaw+=sign*.22f*run;reach+=.5f*run*sin(b.phase);
            }
        }

        float t=v.swing;
        if(t>0 && !v.using){
            float wind=sin(PI*clamp(t/.26f,0,1));
            float cut=Stride.ease((t-.08f)/.30f)*(1-Stride.ease((t-.46f)/.54f));
            // The end of the stroke travels past the target before it recovers.
            float carry=sin(PI*clamp((t-.30f)/.70f,0,1));
            var kind=grip==null?null:grip.kind;
            if(kind==null){
                // Straight punch from the shoulder. The wrist turns over as the fist closes.
                reach+=4.6f*cut-1.1f*wind;breadth-=3.1f*cut;y-=.95f*cut-.3f*wind;pitch+=.28f*cut;
                wrist.yRot+=sign*.7f*cut;
                roll-=sign*.62f*cut;
                for(int i=0;i<4;i++){
                    var f=wrist.getChild(FingerContact.DIGITS[i]);
                    f.xRot=lerp(Math.min(1,cut+wind),f.xRot,1.18f);
                    f.getChild("middle").xRot=lerp(Math.min(1,cut+wind),f.getChild("middle").xRot,1.42f);
                }
            }else switch(kind){
                case BLADE -> {
                    // Diagonal cut across the view, leading with the edge.
                    breadth+=.85f*wind-5.1f*cut-1.1f*carry;y+=-.94f*wind-.94f*cut+1.45f*carry;reach+=2.9f*cut-.68f*wind;
                    pitch+=-.23f*wind+.92f*cut;yaw+=sign*(1.05f*cut-.09f*wind);roll+=sign*(.19f*wind-.61f*cut);
                }
                case TOOL,FISHING -> {
                    // Overhead arc. Two hands swing slower at the top and land harder.
                    float load=v.both?1.35f:1;
                    y+=-1.44f*wind*load-.36f*cut+.94f*carry;reach+=-.75f*wind+3.1f*cut;breadth-=(v.both?3.85f:4.32f)*cut;
                    pitch+=-.26f*wind*load+1.04f*cut;yaw+=sign*1.03f*cut;roll-=sign*.19f*cut;
                }
                case SHIELD -> {reach+=2.7f*cut-.7f*wind;breadth-=2.2f*cut;y-=1.2f*cut;}
                case TRIDENT -> {reach+=4.3f*cut-1.6f*wind;y-=.6f*cut;}
                default -> {reach+=2.3f*cut;breadth-=2.0f*cut;y-=.7f*cut-.4f*wind;pitch-=.42f*cut;}
            }
        }
        if(grip==null){
            pitch=lerp(near,pitch,-PI);
            roll*=1-near;
            wrist.yRot*=1-near;
            for(String id:FingerContact.DIGITS){
                var f=wrist.getChild(id);
                var mid=f.hasChild("middle")?f.getChild("middle"):f;
                f.xRot*=1-near*.88f;
                mid.xRot*=1-near*.84f;
                mid.getChild("tip").xRot*=1-near*.82f;
            }
            y-=1.69f*near;yaw*=1-.91f*near;breadth-=1.6f*near;
        }else if(grip.kind==Grip.Kind.BLADE || grip.kind==Grip.Kind.TOOL || grip.kind==Grip.Kind.ROD || grip.kind==Grip.Kind.FISHING){
            // Draw long items back toward the shoulder with the tip up, clear of the wall and the crosshair.
            float brace=near*(1-.84f*sin(PI*t));
            y+=1.22f*brace;breadth+=.65f*brace;pitch+=.23f*brace;roll+=sign*.07f*brace;reach-=.83f*brace;
        }else{
            y+=1.74f*near;breadth+=.78f*near;pitch-=.53f*near;
        }
        // Tuck the other weapon away while blocking.
        y+=2.1f*guard;
        breadth+=1.16f*guard;
        pitch+=.34f*guard;
        // An incoming item rolls up into the grip instead of sliding in flat.
        y+=(grip==null?6f:13f)*Stride.ease(v.equip);
        roll+=sign*.24f*v.equip;pitch+=.64f*v.equip;
        reach-=1.43f*near;
        rigPosition(arm,sign,breadth,y,reach,pitch,yaw,roll);
    }

    /** Pose the free hand on the string, the stock or the haft that the lead hand already holds. */
    static void support(RoxyModel<?> rig,int sign,View v){
        var arm=sign<0?rig.rightArm:rig.leftArm;
        var wrist=arm.getChild("elbow").getChild("wrist");
        var kind=v.grip.kind;
        RoxyModel.blockHand(wrist,true);
        if(kind==Grip.Kind.TOOL){
            var lead=sign<0?rig.leftArm:rig.rightArm;
            v.grip.fingers.apply(wrist,sign);
            // Fingers share the haft with the lead hand, further toward the butt.
            var target=Grip.palmSpace(lead).translate(-sign*Grip.SUPPORT,0,0);
            onto(arm,sign,target);
            return;
        }
        RoxyModel.handPose(arm,sign,false,false,false,v.body.phase,v.body.move,v.age,0);
        boolean bow=kind==Grip.Kind.BOW;
        for(int i=0;i<4;i++){
            var f=wrist.getChild(FingerContact.DIGITS[i]);
            f.xRot=bow && i<2?.84f:.42f;
            f.getChild("middle").xRot=bow && i<2?1.14f:.69f;
        }
        var lead=sign<0?rig.leftArm:rig.rightArm;
        onto(arm,sign,supportFrame(Grip.palmSpace(lead),sign,bow,v.pull,v.raise));
    }

    // Bind the finger contact point to the moving weapon. The lead palm already
    // contains gait, landing, wall clearance, recoil and the equip transition.
    static Matrix4f supportFrame(Matrix4f lead,int sign,boolean bow,float pull,float raise){
        Vector3f point=bow?new Vector3f(0,-3.46f-2.38f*pull,Grip.Kind.BOW.z)
                :new Vector3f(sign*.41f,6.32f,Grip.Kind.CROSSBOW.z+.99f);
        lead.transformPosition(point);
        if(bow)point.y+=6*(1-raise);
        return new Matrix4f().translation(point).rotateY(sign*.89f).rotateX(-1.7f)
                .rotateY(sign*(bow?-1.19f:2.64f)).translate(0,-2.13f,-1.02f);
    }
    /** Match a wrist to a full frame and let the forearm come from that side's shoulder. */
    static void onto(ModelPart arm,int sign,Matrix4f target){
        var elbow=arm.getChild("elbow");
        var wrist=elbow.getChild("wrist");
        var at=target.getTranslation(new Vector3f());
        var d=new Vector3f(at).sub(sign*7.5f,12.5f,-2).normalize();
        float fall=(float)Math.acos(clamp(d.y,-1,1));
        arm.setPos(0,0,0);
        arm.setRotation(-fall+.29f,(float)Math.atan2(-d.x,-d.z),0);
        elbow.setRotation(-.29f,0,0);
        var basis=new Matrix4f().rotationX(-arm.xRot-elbow.xRot).rotateY(-arm.yRot).mul(target);
        double horizontal=Math.hypot(basis.m00(),basis.m01());
        wrist.setRotation((float)Math.atan2(basis.m12(),basis.m22()),(float)Math.atan2(-basis.m02(),horizontal),(float)Math.atan2(basis.m01(),basis.m00()));
        var offset=WorldContact.append(WorldContact.append(new Matrix4f(),arm),elbow).transformPosition(new Vector3f(wrist.x,wrist.y,wrist.z));
        arm.setPos(at.x-offset.x,at.y-offset.y,at.z-offset.z);
    }

    static void rigPosition(ModelPart arm,int sign,float breadth,float y,float reach,float pitch,float yaw,float roll){
        var elbow=arm.getChild("elbow");
        var wrist=elbow.getChild("wrist");
        arm.setPos(0,0,0);
        // Let the forearm enter from the outside of the screen even when
        // we turn a flat tool toward the light.
        float forearmYaw=sign*Math.max(.46f,yaw*sign);
        arm.setRotation(-2.09f,forearmYaw,roll);
        elbow.setRotation(-.29f,0,0);
        // ModelPart composes rotations Z-Y-X. Applying pitch directly to the
        // wrist after its palm turn would point a raised axe into the camera.
        // Decompose the full basis. Preserving the handle axis alone can flip a cupped palm over.
        var basis=new Matrix4f().rotationX(-arm.xRot-elbow.xRot)
                .rotateY(yaw-forearmYaw).rotateX(pitch).rotateY(wrist.yRot);
        double horizontal=Math.hypot(basis.m00(),basis.m01());
        float x=horizontal<1e-6?0:(float)Math.atan2(basis.m12(),basis.m22());
        float z=horizontal<1e-6?(float)Math.atan2(-basis.m10(),basis.m11()):(float)Math.atan2(basis.m01(),basis.m00());
        wrist.setRotation(x,(float)Math.atan2(-basis.m02(),horizontal),z);
        var transform=WorldContact.append(WorldContact.append(new Matrix4f(),arm),elbow);
        var offset=transform.transformPosition(new Vector3f(wrist.x,wrist.y,wrist.z));
        arm.setPos(sign*breadth-offset.x,y-offset.y,-reach-offset.z);
    }
}
