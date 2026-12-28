package dev.afterfall.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.afterfall.*;
import static dev.afterfall.SurvivorLife.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.client.model.geom.ModelPart;
import static net.minecraft.util.Mth.*;

final class SurvivorDetails {
    private static final Tailoring.Cloth bag=new Tailoring.Cloth(),belt=new Tailoring.Cloth(),
        clips=new Tailoring.Cloth(),bite=new Tailoring.Cloth(),stains=new Tailoring.Cloth(),
        sweat=new Tailoring.Cloth(),scar=new Tailoring.Cloth(),ink=new Tailoring.Cloth(),
        tears=new Tailoring.Cloth(),grey=new Tailoring.Cloth(),bread=new Tailoring.Cloth();
    static {
        int web=0x292b2a,brass=0xc6975b,canvas=0x514c3b;
        bag.box(web,0,5.6f,3.73f,7.36f,8.96f,2.94f);
        bag.box(canvas,0,5.8f,4.58f,7.11f,8.33f,2.19f);
        bag.box(0x74684c,0,3.02f,5.44f,7.16f,2.47f,1.04f);
        bag.box(0x423d33,0,7.82f,5.92f,5.85f,3.03f,1.44f);
        for(int s:new int[]{-1,1}){
            bag.box(web,s*2.28f,4.11f,5.99f,.69f,5.57f,.45f);
            bag.box(brass,s*2.28f,4.76f,6.17f,.82f,.71f,.41f);
            bag.box(web,s*3.13f,3.28f,-2.49f,.84f,6.82f,.56f);
            bag.box(web,s*3.11f,.11f,.01f,.89f,.64f,5.06f);
            bag.box(0xa79778,s*3.13f,3.51f,-2.83f,.84f,.46f,.23f);
        }
        belt.box(0x35282a,-4.14f,10.22f,.39f,1.32f,3.81f,2.57f);
        belt.box(0x6c4a33,-4.33f,9.1f,.39f,1.36f,1.09f,2.86f);
        belt.box(brass,-5.02f,9.21f,.29f,.12f,.51f,.6f);
        for(int i=0;i<3;i++){
            clips.box(0x242726,1.1f+i*1.07f,9.98f,-2.63f,.99f,2.41f,.96f);
            clips.box(0x605945,1.1f+i*1.07f,10.17f,-3.01f,1,1.68f,.56f);
            clips.box(brass,1.1f+i*1.07f,9.81f,-3.29f,.48f,.2f,.18f);
        }
        for(int i=0;i<5;i++){
            scar.box(0x9a5948,2.38f+i*.14f,-5.01f+i*.21f,-3.88f,.15f,.29f,.13f);
            ink.box(0x243b42,1.28f,1.19f+i*.38f,(i%2)*.31f,.16f,.27f,1.41f);
            bite.box(i%2==0?0x6f2422:0x9f4038,-1.55f+i*.35f,-.58f-.35f*sin(i*.81f),-1.72f,.31f,.35f,.16f);
            stains.box(0x742926,-2.77f+i*.21f,4.81f+.74f*i,-2.98f,.59f,.75f+i*.11f,.26f);
            tears.box(0x332f30,2.52f-i*.16f,6.8f+.31f*i,-2.69f,.89f,.19f,.14f);
        }
        sweat.box(0xb8c7bb,-2.78f,-1.56f,-3.94f,.22f,.53f,.13f);
        for(int s:new int[]{-1,1})sweat.box(0x995c53,s*1.85f,-1.79f,-3.77f,1.37f,.23f,.07f);
        sweat.box(0xb8c7bb,2.84f,-1.58f,-3.9f,.15f,.24f,.1f);
        for(int s:new int[]{-1,1})grey.box(0x978b7b,3.83f*s,-4.43f,-3.37f,.36f,1.59f,.76f);
        bread.box(0xbe7836,0,.61f,-.93f,2.12f,1.24f,1.51f);
        bread.box(0xe0b36a,0,.12f,-.93f,1.91f,.55f,1.27f);
    }

    int flags,seed;
    boolean enabled,marked,elder,damaged,stained,tattoo;
    void sample(LivingEntity v){
        enabled=RoxyWardrobe.eligible(v);
        flags=enabled?SurvivorLife.flags(v):0;
        if(!enabled)return;
        seed=SurvivorLife.seed(v);
        marked=!RoxyWardrobe.matches(v) && LifeRules.mix(seed,7)%3==0;
        elder=!RoxyWardrobe.matches(v) && LifeRules.years(seed)>54;
        var coat=RoxyWardrobe.Slot.COAT.get(v);
        var top=coat.isEmpty()?RoxyWardrobe.Slot.SHIRT.get(v):coat;
        damaged=Garment.wear(top)>=25;stained=Garment.bloody(top);
        tattoo=coat.isEmpty() && LifeRules.mix(seed,8)%2==0;
    }
    private boolean has(int mask){return (flags&mask)!=0;}
    void draw(RoxyModel<?> rig,PoseStack stack,VertexConsumer out,int light,int uv){
        if(!enabled)return;
        stack.pushPose();rig.body.translateAndRotate(stack);
        if(has(PACK) && !has(CARRY))bag.draw(stack,out,light,uv,-1,null);
        if(has(HOLSTER))belt.draw(stack,out,light,uv,-1,null);
        if(has(AMMO))clips.draw(stack,out,light,uv,-1,null);
        if(has(SICK))bite.draw(stack,out,light,uv,-1,null);
        if(stained)stains.draw(stack,out,light,uv,-1,null);
        if(damaged)tears.draw(stack,out,light,uv,-1,null);
        stack.popPose();
        stack.pushPose();rig.head.translateAndRotate(stack);
        if(marked)scar.draw(stack,out,light,uv,-1,null);
        if(elder)grey.draw(stack,out,light,uv,-1,null);
        if(has(TIRED|PANIC) || (flags&SICK)>1)sweat.draw(stack,out,light,uv,-1,null);
        stack.popPose();
        if(tattoo || has(EAT)){
            stack.pushPose();
            rig.leftArm.translateAndRotate(stack);
            var elbow=rig.leftArm.getChild("elbow");
            elbow.translateAndRotate(stack);
            if(tattoo)ink.draw(stack,out,light,uv,-1,null);
            if(has(EAT)){
                elbow.getChild("wrist").translateAndRotate(stack);
                bread.draw(stack,out,light,uv,-1,null);
            }
            stack.popPose();
        }
    }
    void act(RoxyModel<?> rig,LivingEntity v,float age,float speed){
        if(!enabled || v.isSleeping())return;
        if(has(DOWN)){
            rig.head.xRot=.73f;rig.head.zRot=.31f;
        }
        if(!SurvivorMotion.upright(v))return;
        boolean aiming=ArmedSurvivors.pose(v).aiming();
        if(!aiming && !has(DOWN)){
            rig.head.yRot+=.27f*sin(age*.047f+(seed&63))*Math.max(0,1-speed*2);
            if(has(MOURN|TIRED))rig.head.xRot+=.21f;
            if((flags&SICK)>1){
                rig.head.xRot+=.27f+.09f*sin(age*.28f);
                rig.head.zRot+=.11f;
            }
            if(has(INSPECT))rig.head.xRot+=.33f;
            if(has(PANIC))rig.head.yRot+=.13f*sin(age*.65f);
            if(has(LEAN))rig.head.zRot+=.17f;
            if(has(EAT)){
                rig.leftArm.xRot=-1.16f+.14f*sin(age*.48f);
                rig.leftArm.yRot=.57f;rig.leftArm.getChild("elbow").xRot=-1.24f;
            }
        }
        if(has(DOWN) || has(REST) && speed<.055f && !aiming){
            for(var part:new ModelPart[]{rig.head,rig.body,rig.leftArm,rig.rightArm,rig.leftLeg,rig.rightLeg})part.y+=14.05f;
            for(var leg:new ModelPart[]{rig.leftLeg,rig.rightLeg}){
                leg.xRot=-1.43f;leg.getChild("knee").xRot=.18f;
            }
        }
    }
}
