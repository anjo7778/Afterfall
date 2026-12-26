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

    void render(RenderHandEvent event){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || mc.getCameraEntity()!=p || !mc.options.getCameraType().isFirstPerson()
                || p.isInvisible() || p.isSpectator() || p.isScoping() || p.isSleeping()
                || p.isAutoSpinAttack() || !RoxyClient.supported(p))return;
        var hand=event.getHand();
        var item=event.getItemStack();
        // The item renderer lowers the outgoing stack before revealing the incoming one.
        // Use the event's stack throughout the transition, including the last empty frame.
        var side=hand==InteractionHand.MAIN_HAND?p.getMainArm():p.getMainArm().getOpposite();
        var grip=Grip.select(p,item);
        if(grip!=null && grip.kind==Grip.Kind.SPECIAL)return;
        var other=Grip.select(p,side.getOpposite());
        event.setCanceled(true);
        if(grip==null && (hand==InteractionHand.OFF_HAND || twoHands(other,p.isUsingItem())))return;
        float partial=event.getPartialTick();
        boolean using=p.isUsingItem() && p.getUsedItemHand()==hand
                && net.minecraft.world.item.ItemStack.isSameItem(item,p.getItemInHand(hand));
        var rig=RoxyClient.useAvatar(p)?roxy:regular;
        rig.dress(p,partial);
        float pull=using?clamp((p.getTicksUsingItem()+partial)/17f,0,1):0;
        float near=WorldContact.camera(p,side,grip,partial);
        draw(rig,p,event,side,grip,using,pull,near,false);
        if(other==null && twoHands(grip,using) && !p.getItemInHand(hand).isEmpty())draw(rig,p,event,side.getOpposite(),grip,using,pull,near,true);
    }
    private static boolean twoHands(Grip grip,boolean using){
        return grip!=null && (grip.kind==Grip.Kind.CROSSBOW || using && grip.kind==Grip.Kind.BOW);
    }
    private void draw(RoxyModel<LocalPlayer> rig,LocalPlayer p,RenderHandEvent e,HumanoidArm side,Grip grip,boolean using,
                      float pull,float near,boolean assist){
        int sign=side==HumanoidArm.RIGHT?-1:1;
        var arm=sign<0?rig.rightArm:rig.leftArm;
        var elbow=arm.getChild("elbow");
        var wrist=elbow.getChild("wrist");
        float partial=e.getPartialTick(),age=p.tickCount+partial;
        float stride=p.walkAnimation.position(partial),speed=p.walkAnimation.speed(partial);
        float swing=sin(PI*sqrt(e.getSwingProgress())), hit=sin(PI*e.getSwingProgress());
        float bob=.14f*sin(age*.092f)+speed*.41f*cos(stride*.72f);
        float reach=12.58f,y=3.45f,breadth=5.39f;
        float pitch=-1.7f, yaw=sign*.46f,roll=0;
        float equip=e.getEquipProgress();
        RoxyModel.handPose(arm,sign,false,grip!=null && !assist,false,stride*.66f,speed,age,hit);
        float raise=using?Grip.useLift(p.getTicksUsingItem()+partial,6):0;
        if(assist){
            boolean bow=grip.kind==Grip.Kind.BOW;
            reach=bow?15.34f-3.19f*pull:17.76f;
            breadth=bow?-1.68f+2.44f*pull:.68f;
            y=bow?3.41f+(1-raise)*6.12f:4.03f;
            yaw=sign*.89f;
            wrist.yRot=sign*(bow?-1.19f:2.64f);
            for(int i=0;i<4;i++){
                var f=wrist.getChild(FingerContact.DIGITS[i]);
                f.xRot=bow && i<2?.84f:.42f;
                f.getChild("middle").xRot=bow && i<2?1.14f:.69f;
            }
        }else if(grip!=null){
            grip.fingers.apply(wrist,sign);
            wrist.yRot=-sign*grip.kind.turn;
            switch(grip.kind){
                case SHIELD -> {
                    reach=lerp(raise,13.81f,15.94f);
                    breadth=lerp(raise,9.64f,7.42f);
                    y=lerp(raise,6.93f,4.32f);
                    yaw=sign*lerp(raise,.32f,.108f);
                    pitch=lerp(raise,-1.44f,-1.54f);
                }
                case BOW -> {
                    reach=lerp(raise,14.87f,16.95f);
                    breadth=lerp(raise,7.47f,7.22f);
                    y=lerp(raise,4.68f,3.25f);
                    pitch=lerp(raise,-1.94f,-1.704f);
                    yaw=-sign*lerp(raise,.69f,.846f);
                }
                case CROSSBOW -> {
                    reach=using?16.87f:15.83f;
                    breadth=using?1.32f:3.37f;
                    y=using?2.02f:3.07f;
                    yaw=sign*(using?.068f:.37f);
                    pitch=using?-1.84f:-1.92f;
                }
                case TRIDENT -> {
                    reach=14.55f-pull*1.12f;
                    y=3.14f-3.54f*pull;
                    pitch=-1.49f+1.42f*pull;
                    yaw=sign*.21f;
                }
                case BLOCK -> {
                    reach=14.95f;pitch=-1.65f;breadth=6.29f;y=3.46f;yaw=-sign*.46f;
                }
                case FOOD,BOTTLE,FLAT -> {
                    reach=13.27f;pitch=-1.81f;breadth=5.68f;y=2.58f;yaw=-sign*.97f;
                    if(using && grip.kind!=Grip.Kind.FLAT){
                        boolean bottle=grip.kind==Grip.Kind.BOTTLE;
                        float elapsed=p.getTicksUsingItem()+partial;
                        float lift=Grip.useLift(elapsed,p.getUseItemRemainingTicks()-partial);
                        float bounce=.28f*cos(elapsed*1.32f);
                        breadth=lerp(lift,breadth,bottle?2.35f:2.86f);
                        reach=lerp(lift,reach,bottle?10.96f:10.43f);
                        y=lerp(lift,y,(bottle?3.12f:4.04f)+bounce);
                        pitch=lerp(lift,pitch,bottle?-2.21f:-1.67f);
                        yaw=lerp(lift,yaw,-sign*(bottle?.38f:.57f));
                        roll=-sign*lift*(bottle?1.05f:.36f);
                    }
                }
                default -> {reach=14.53f;pitch=-1.93f;roll=-sign*.19f;breadth=6.99f;y=3.71f;yaw=-sign*(grip.kind==Grip.Kind.BLADE?.68f:.64f);}
            }
        }else{
            pitch=-2.23f;yaw=sign*.77f;
            reach=13.39f;
            breadth=5.82f;
            y=3.21f;
            wrist.yRot=-sign*.78f;
            for(int i=0;i<4;i++){
                var digit=wrist.getChild(FingerContact.DIGITS[i]);
                digit.xRot+=.11f+.59f*swing;
                digit.getChild("middle").xRot+=.14f+.51f*swing;
            }
        }
        if(!using){
            breadth-=2.12f*swing;
            reach+=1.63f*hit;
            y-=1.94f*swing-.65f*hit;
            pitch+=-.78f*hit+.34f*swing;
        }
        if(grip==null){
            pitch=lerp(near,pitch,-PI);
            wrist.yRot*=1-near;
            for(String id:FingerContact.DIGITS){
                var f=wrist.getChild(id);
                var mid=f.hasChild("middle")?f.getChild("middle"):f;
                f.xRot*=1-near*.88f;
                mid.xRot*=1-near*.84f;
                mid.getChild("tip").xRot*=1-near*.82f;
            }
            y-=1.69f*near;yaw*=1-.91f*near;breadth-=1.6f*near;
        }else{
            y+=1.74f*near;
            breadth+=.78f*near;
            pitch-=.53f*near;
        }
        breadth+=.12f*sin(age*.073f)+.33f*speed*sin(stride*.73f);
        y+=bob*(using?.35f:1)+(grip==null?1.8f:3.02f)*equip;
        reach-=1.43f*near;
        rigPosition(arm,sign,breadth,y,reach,pitch,yaw,roll);
        var stack=e.getPoseStack();
        stack.pushPose();
        stack.scale(-1,-1,1);
        rig.renderPlayerArm(p,side,stack,e.getMultiBufferSource(),e.getPackedLight(),OverlayTexture.NO_OVERLAY);
        if(grip!=null && !assist){
            rig.toWrist(side,stack);
            grip.draw(p,e.getItemStack(),side,stack,e.getMultiBufferSource(),e.getPackedLight());
        }
        stack.popPose();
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
