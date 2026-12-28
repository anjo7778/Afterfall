package dev.afterfall.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import org.joml.Matrix4f;
import static dev.afterfall.client.FingerContact.Box;

/** Item display and contact share the same origin, scale and rotation.
 * X runs along the knuckles, positive Z points into the cupped palm. */
final class Grip {
    enum Kind {
        // scale, pivot along handle, height, depth, sprite rotation, wrist turn, elbow bend
        TOOL(.78f,3.8f,1.49f,1.39f,45,1.37f,.91f),
        BLADE(.78f,4.6f,1.42f,1.39f,45,1.49f,1.05f),
        ROD(.77f,2.42f,1.62f,1.4f,90,1.45f,1.18f),
        BLOCK(.265f,0,2.35f,3.15f,0,2.94f,1.27f),
        BOTTLE(.51f,2.31f,1.56f,1.28f,90,1.51f,1.32f),
        FOOD(.44f,1.97f,1.48f,1.25f,90,1.24f,.91f),
        FLAT(.47f,2.61f,1.55f,1.28f,90,1.49f,1.21f),
        SHIELD(.69f,0,1.67f,1.73f,90,1.51f,.99f),
        BOW(.78f,0,-1.73f,1.43f,225,1.42f,1.13f),
        CROSSBOW(.76f,0,5.08f,1.42f,135,.09f,.98f),
        TRIDENT(.83f,0,1.44f,1.42f,90,1.51f,1.12f),
        FISHING(.77f,3.45f,1.47f,1.4f,45,1.38f,.86f),
        GUN(1,0,1.44f,1.39f,0,1.57f,.94f),
        SPECIAL(1,0,1.46f,1.46f,0,.54f,.39f);
        final float scale,x,y,z,rotation,turn,bend;
        Kind(float size,float x,float y,float z,float angle,float turn,float bend){
            scale=size;this.x=x;this.y=y;this.z=z;rotation=(float)Math.toRadians(angle);
            this.turn=turn;this.bend=bend;
        }
        Matrix4f local(){return new Matrix4f().translation(x,y,z).rotateZ(rotation).rotateX((float)Math.PI);}
    }

    private static final Map<BakedModel,EnumMap<Kind,Grip>> CACHE=new WeakHashMap<>();
    final Kind kind;
    final FingerContact fingers;
    private Grip(Kind k,BakedModel model){
        kind=k;
        var boxes=new ArrayList<Box>();
        if(k!=Kind.GUN && k!=Kind.BLOCK && k!=Kind.SPECIAL && k!=Kind.SHIELD && k!=Kind.TRIDENT && k!=Kind.BOW && k!=Kind.CROSSBOW){
            var icon=model.getParticleIcon().contents();
            int w=icon.width(),h=icon.height();
            if(w<=128 && h<=128){
                var transform=k.local();
                float dx=k.scale*16/w,dy=k.scale*16/h;
                // Each opaque run is a prism of the generated item's one-pixel depth.
                for(int row=0;row<h;row++){
                    int first=-1;
                    for(int col=0;col<=w;col++){
                        if(col<w && !icon.isTransparent(0,col,row)){
                            if(first<0)first=col;
                        }else if(first>=0){
                            var b=new Box(transform,(first+col-w)*.5f*dx,(h*.5f-row-.5f)*dy,0,
                                    (col-first)*dx,dy,k.scale);
                            if(Math.abs(b.center.x)<3.6f+(col-first)*dx*.5f+dy*.5f && Math.abs(b.center.y-1.7f)<3+(col-first)*dx*.5f+dy*.5f)
                                boxes.add(b);
                            first=-1;
                        }
                    }
                }
            }
        }
        if(boxes.isEmpty())boxes.add(envelope(k));
        var solution=solve(k,boxes);
        fingers=solution.clear?solution:solve(k,List.of(envelope(k)));
    }
    static Box envelope(Kind k){
        var m=new Matrix4f();
        return switch(k){
            case BLOCK -> new Box(m,0,k.y,k.z,16*k.scale,16*k.scale,16*k.scale);
            case SHIELD -> new Box(m,0,k.y,k.z,4.14f,1.84f,1.38f);
            case TRIDENT -> new Box(m,0,k.y,k.z,6,.83f,.83f);
            case BOW,CROSSBOW -> new Box(m,0,1.46f,k.z,5,1.35f,.76f);
            case TOOL,BLADE,ROD,FISHING,GUN,SPECIAL -> new Box(m,0,k.y,k.z,5,1.39f,.76f);
            default -> new Box(m,0,k.y,k.z,4,3.8f,k.scale);
        };
    }
    static FingerContact solve(Kind k,List<Box> boxes){
        return switch(k){
            case TOOL -> new FingerContact(boxes,.015f,.44f,1);
            case BLADE -> new FingerContact(boxes,.022f,.32f,.87f);
            case ROD -> new FingerContact(boxes,.042f,.45f,.96f);
            case BLOCK -> new FingerContact(boxes,.107f,.82f,.82f);
            case BOTTLE -> new FingerContact(boxes,.069f,.57f,.74f);
            case FOOD -> new FingerContact(boxes,.09f,.64f,.87f);
            case FLAT -> new FingerContact(boxes,.057f,.47f,.61f);
            case SHIELD -> new FingerContact(boxes,.031f,.75f,1);
            case BOW -> new FingerContact(boxes,.062f,.61f,.8f);
            case CROSSBOW -> new FingerContact(boxes,.051f,.4f,.4f);
            case TRIDENT -> new FingerContact(boxes,.025f,.31f,.97f);
            case FISHING -> new FingerContact(boxes,.032f,.48f,.78f);
            case GUN,SPECIAL -> new FingerContact(boxes,.028f,.42f,1);
        };
    }
    static ItemStack stack(LivingEntity mob,HumanoidArm side){
        return mob.getMainArm()==side?mob.getMainHandItem():mob.getOffhandItem();
    }
    static Grip select(LivingEntity mob,HumanoidArm side){
        return select(mob,stack(mob,side));
    }
    static Grip select(LivingEntity mob,ItemStack held){
        if(held.isEmpty())return null;
        var model=Minecraft.getInstance().getItemRenderer().getModel(held,mob.level(),mob,mob.getId());
        var item=held.getItem();
        Kind k;
        if(item instanceof mod.pbj.item.GunItem)k=dev.afterfall.ArmedSurvivors.weapon(mob)==held && !(mob instanceof net.minecraft.world.entity.monster.Zombie)?Kind.GUN:Kind.SPECIAL;
        else if(item instanceof ShieldItem)k=Kind.SHIELD;
        else if(item instanceof BowItem)k=Kind.BOW;
        else if(item instanceof CrossbowItem)k=Kind.CROSSBOW;
        else if(item instanceof TridentItem)k=Kind.TRIDENT;
        else if(item instanceof FishingRodItem)k=Kind.FISHING;
        else if(model.isCustomRenderer() || item instanceof ProjectileWeaponItem || held.is(Items.FILLED_MAP))k=Kind.SPECIAL;
        else if(item instanceof PotionItem || held.is(Items.GLASS_BOTTLE) || held.is(Items.HONEY_BOTTLE))k=Kind.BOTTLE;
        else if(held.has(net.minecraft.core.component.DataComponents.FOOD))k=Kind.FOOD;
        else if(mob.isUsingItem() && mob.getUseItem()==held)k=Kind.SPECIAL;
        else if(held.is(Items.TORCH)||held.is(Items.SOUL_TORCH)||held.is(Items.REDSTONE_TORCH))k=Kind.ROD;
        else if(model.isGui3d())k=item instanceof BlockItem?Kind.BLOCK:Kind.SPECIAL;
        else if(item instanceof SwordItem)k=Kind.BLADE;
        else if(item instanceof DiggerItem || held.is(Items.STICK) || held.is(Items.BLAZE_ROD))k=Kind.TOOL;
        else k=Kind.FLAT;
        return CACHE.computeIfAbsent(model,key->new EnumMap<>(Kind.class)).computeIfAbsent(k,key->new Grip(key,model));
    }
    void pose(ModelPart arm,int sign,float speed,float stride,float attack,boolean dead){
        var elbow=arm.getChild("elbow");
        var wrist=elbow.getChild("wrist");
        fingers.apply(wrist,sign);
        if(kind==Kind.SPECIAL)return;
        float swing=speed*(float)Math.cos(stride*.65f)*sign;
        float support=kind==Kind.BLOCK || kind==Kind.FOOD || kind==Kind.BOTTLE?.54f:1;
        arm.xRot=-.17f+.22f*swing*support-.52f*attack+(dead?-.18f:0);
        arm.zRot=-sign*(.22f+.073f*swing);
        arm.yRot=sign*.07f;
        elbow.xRot=-kind.bend+.12f*swing+.21f*attack;
        elbow.zRot=0;
        wrist.xRot=.05f+.08f*swing-(dead?.1f:0);
        wrist.yRot=-sign*kind.turn;
        wrist.zRot=sign*(kind==Kind.BLADE?.12f:-.04f);
    }
    static float useLift(float elapsed,float remaining){
        float t=Math.clamp(Math.min(elapsed/5,remaining/3),0,1);
        return t*t*(3-2*t);
    }
    /** Long axes are carried and swung with both hands when the other one is free. */
    static boolean heavy(ItemStack held){return held.getItem() instanceof AxeItem;}
    static final float SUPPORT=3.35f;

    // Aim the fingertips at the nock.
    static void drawString(ModelPart lead,ModelPart support,int sign,float pull){
        var nock=palmSpace(lead).transformPosition(new org.joml.Vector3f(0,-3.46f-2.38f*pull,Kind.BOW.z));
        reach(support,sign,nock.x,nock.y,Math.min(-3.42f,nock.z),1);
        support.getChild("elbow").getChild("wrist").setRotation(0,-sign*.23f,0);
    }
    static Matrix4f palmSpace(ModelPart arm){
        var elbow=arm.getChild("elbow");
        return WorldContact.append(WorldContact.append(WorldContact.append(new Matrix4f(),arm),elbow),elbow.getChild("wrist"));
    }
    // Bring the closed fingers to a point in model space. Solve the triangle in the
    // horizontal plane first, including the sideways shift of the upper arm at the elbow.
    static void reach(ModelPart support,int sign,float tx,float ty,float tz,float t){
        var fore=support.getChild("elbow");
        var palm=fore.getChild("wrist");
        double x=tx-support.x,y=ty-support.y-.49,z=tz-support.z;
        double a=Math.hypot(fore.x,fore.y), b=palm.y+2.42;
        double d=Math.clamp(Math.sqrt(x*x+y*y+z*z),Math.abs(a-b)+.01,a+b-.02);
        double alpha=Math.acos(Math.clamp((a*a+d*d-b*b)/(2*a*d),-1,1));
        double beta=Math.acos(Math.clamp((b*b+d*d-a*a)/(2*b*d),-1,1));
        double bias=Math.atan2(-fore.x,fore.y);
        double turn=Math.atan2(-x,-z);
        double bend=bias-sign*(alpha+beta);
        double pitch=Math.asin(Math.clamp(y/(fore.y+b*Math.cos(bend)),-.82,.82));
        support.setRotation(mix(t,support.xRot,(float)(pitch-Math.PI/2)),mix(t,support.yRot,(float)(turn+sign*alpha-bias)),mix(t,support.zRot,0));
        fore.setRotation(mix(t,fore.xRot,0),0,mix(t,fore.zRot,(float)bend));
    }
    private static float mix(float t,float a,float b){return a+(b-a)*t;}
    private static float ease(float t){return Stride.ease(t);}

    void weapon(LivingEntity entity,ModelPart arm,ModelPart support,int sign,boolean free,float age){
        var elbow=arm.getChild("elbow");
        var wrist=elbow.getChild("wrist");
        var side=sign<0?HumanoidArm.RIGHT:HumanoidArm.LEFT;
        boolean raised=entity.isUsingItem() && entity.getUseItem()==stack(entity,side);
        float pull=raised?Math.clamp((entity.getTicksUsingItem()+age-entity.tickCount)/17f,0,1):0;
        float pitch=Math.clamp(entity.getXRot()*net.minecraft.util.Mth.DEG_TO_RAD,-.95f,.95f);
        switch(kind){
            case FOOD,BOTTLE -> {
                if(!raised)return;
                float tick=age-entity.tickCount;
                float lift=useLift(entity.getTicksUsingItem()+tick,entity.getUseItemRemainingTicks()-tick);
                boolean bottle=kind==Kind.BOTTLE;
                float bite=.06f*(float)Math.cos(age*1.27f);
                arm.xRot+=(-.80f+bite+pitch*.45f)*lift;
                arm.yRot+=sign*.54f*lift;
                arm.zRot+=sign*.33f*lift;
                elbow.xRot+=(-1.1f+.04f*(float)Math.sin(age))*lift;
                wrist.xRot-=(bottle?.73f:.31f)*lift;
                wrist.zRot+=sign*.36f*lift;
            }
            case SHIELD -> {
                float t=raised?useLift(entity.getTicksUsingItem()+age-entity.tickCount,6):0;
                arm.xRot=-.29f-.44f*t;
                arm.yRot=sign*(-.33f+.81f*t);
                arm.zRot=-sign*(.33f-.30f*t);
                elbow.xRot=-1.04f+.27f*t;
                wrist.xRot=-.15f-.19f*t;
                wrist.zRot=sign*(.18f-.12f*t);
            }
            case BOW,CROSSBOW -> {
                boolean bow=kind==Kind.BOW;
                if(!raised && bow){arm.zRot=-sign*.36f;return;}
                float aim=raised?pitch:0;
                if(bow){
                    // Let the leading shoulder advance. The upper limb of the bow must
                    // clear the cheek even when the off hand draws the string back.
                    arm.z-=2.03f;
                    arm.y-=.53f;
                }
                arm.xRot=(bow?-1.53f:raised?-1.16f:-.64f)+aim;
                arm.yRot=sign*(bow?.16f:.36f);
                arm.zRot=-sign*.06f;
                elbow.xRot=bow?-.08f:-.54f;
                wrist.xRot=0;
                wrist.zRot=0;
                if(!free)return;
                var fore=support.getChild("elbow");
                var palm=fore.getChild("wrist");
                if(bow)drawString(arm,support,sign,pull);
                else{
                    support.xRot=(raised?-.82f:-.52f)+aim;
                    support.yRot=-sign*.79f;
                    support.zRot=sign*.12f;
                    fore.xRot=-1.04f;
                    fore.zRot=-sign*.39f;
                    palm.yRot=sign*1.3f;
                }
                for(int n=0;n<4;n++){
                    var d=palm.getChild(FingerContact.DIGITS[n]);
                    d.xRot=bow && n<2?.68f:.39f;
                    d.getChild("middle").xRot=bow && n<2?1.13f:.71f;
                }
            }
            case TRIDENT -> {if(raised){arm.xRot=-1.4f-.76f*pull+pitch;elbow.xRot=-.53f;wrist.xRot=2.04f;arm.zRot=-sign*.48f;}}
            case TOOL -> {
                if(!free || !heavy(stack(entity,side)) || !(entity instanceof net.minecraft.world.entity.player.Player))return;
                // At a sprint the off hand lets go and pumps. Otherwise it holds the butt of the haft.
                var mo=Motion.sample(entity,age-entity.tickCount);
                float t=1-ease((mo.at(mo.run)-.35f)*2.4f);
                if(t<=0)return;
                float swing=entity.getAttackAnim(age-entity.tickCount);
                float cut=swing>0?(float)Math.sin(Math.PI*swing):0;
                arm.xRot=mix(t,arm.xRot,-.50f-.95f*cut);
                arm.yRot=mix(t,arm.yRot,sign*(.46f+.12f*cut));
                arm.zRot=mix(t,arm.zRot,-sign*.10f);
                elbow.xRot=mix(t,elbow.xRot,-1.12f+.52f*cut);
                wrist.zRot=mix(t,wrist.zRot,-sign*.34f);
                var butt=palmSpace(arm).transformPosition(new org.joml.Vector3f(sign*SUPPORT,1.5f,kind.z));
                reach(support,-sign,butt.x,butt.y,Math.min(-2.6f,butt.z),t);
                var palm=support.getChild("elbow").getChild("wrist");
                fingers.apply(palm,-sign);
                palm.setRotation(0,sign*1.05f*t,0);
            }
            case FISHING -> {arm.zRot=-sign*.34f;wrist.xRot+=.09f*(float)Math.sin(.19f*age);}
            default -> {}
        }
    }
    // Mirror across the palm centre line, not through the back of the hand.
    // Rotating before translating would negate the depth of a left-hand grip.
    static void orient(PoseStack pose,Kind kind,HumanoidArm side){
        pose.translate((side==HumanoidArm.LEFT?-kind.x:kind.x)/16,kind.y/16,kind.z/16);
        if(side==HumanoidArm.LEFT)pose.mulPose(Axis.YP.rotationDegrees(180));
    }
    void draw(LivingEntity entity,ItemStack item,HumanoidArm side,PoseStack pose,MultiBufferSource buffers,int light){
        if(kind==Kind.GUN){JellyPose.draw(entity,item,side,pose,buffers,light);return;}
        orient(pose,kind,side);
        if(kind==Kind.SHIELD)pose.mulPose(Axis.XP.rotationDegrees(90));
        pose.mulPose(Axis.ZP.rotation(kind.rotation));
        pose.mulPose(Axis.XP.rotationDegrees(180));
        pose.scale(kind.scale,kind.scale,kind.scale);
        // Vanilla's special renderers flip Y/Z and consume an uncentred model.
        if(kind==Kind.SHIELD || kind==Kind.TRIDENT){
            if(kind==Kind.TRIDENT)pose.translate(0,.77,0);
            else pose.translate(0,0,.167);
            pose.translate(.5,.5,.5);
        }
        Minecraft.getInstance().getItemRenderer().renderStatic(entity,item,ItemDisplayContext.NONE,false,pose,buffers,
                entity.level(),light,OverlayTexture.NO_OVERLAY,entity.getId());
    }
}
