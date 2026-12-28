package dev.afterfall.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.world.entity.player.PlayerModelPart;

/** Split the two arm islands of the wearer's own skin at the elbow and wrist.
 * Reuse the last row of hand pixels for the articulated digits. No GPU readback. */
final class SkinArms {
    private SkinArms(){}
    static void draw(AbstractClientPlayer p,ModelPart arm,int s,PoseStack stack,MultiBufferSource buffers,int light,int uv){
        var skin=p.getSkin();
        boolean slim=skin.model()==PlayerSkin.Model.SLIM;
        var out=buffers.getBuffer(RenderType.entityCutoutNoCull(skin.texture()));
        layer(arm,s,slim,false,stack,out,light,uv);
        if(p.isModelPartShown(s<0?PlayerModelPart.RIGHT_SLEEVE:PlayerModelPart.LEFT_SLEEVE))
            layer(arm,s,slim,true,stack,out,light,uv);
    }
    static void upper(AbstractClientPlayer p,ModelPart arm,int s,PoseStack stack,MultiBufferSource buffers,int light,int uv){
        var skin=p.getSkin();
        boolean slim=skin.model()==PlayerSkin.Model.SLIM;
        var out=buffers.getBuffer(RenderType.entityCutoutNoCull(skin.texture()));
        stack.pushPose();
        arm.translateAndRotate(stack);
        box(stack,out,light,uv,s<0?40:32,s<0?20:52,slim?3:4,6,4,s*.62f,1.08f,0,slim?2.96f:3.42f,5.97f,3.68f);
        stack.popPose();
    }
    private static void layer(ModelPart arm,int s,boolean slim,boolean outer,PoseStack stack,VertexConsumer out,int light,int uv){
        int u=s<0?40:outer?48:32, v=s<0?(outer?36:20):52, w=slim?3:4;
        float edge=outer?.17f:0;
        stack.pushPose();
        arm.translateAndRotate(stack);
        float x=s*.62f;
        box(stack,out,light,uv,u,v,w,6,4,x,1.08f,0,(slim?2.96f:3.42f)+edge,5.97f+edge,3.68f+edge);
        var elbow=arm.getChild("elbow");
        elbow.translateAndRotate(stack);
        box(stack,out,light,uv,u,v+6,w,3,4,0,1.42f,0,(slim?2.61f:2.96f)+edge,3.91f+edge,3.19f+edge);
        var palm=elbow.getChild("wrist");
        palm.translateAndRotate(stack);
        if(!palm.getChild("mitten").visible)box(stack,out,light,uv,u,v+9,w,2,4,0,.72f,.05f,2.74f+edge,1.87f+edge,1.78f+edge);
        if(palm.getChild("mitten").visible)box(stack,out,light,uv,u,v+9,w,3,4,0,1.45f,.33f,2.88f+edge,2.8f+edge,2.36f+edge);
        else for(int i=0;i<5;i++){
            var part=palm.getChild(FingerContact.DIGITS[i]);
            stack.pushPose();
            part.translateAndRotate(stack);
            boolean thumb=i==4;
            int column=thumb?0:Math.min(w-1,i);
            int px=u+4+(s>0?column:w-1-column);
            float length=thumb?1.85f:FingerContact.LENGTH[i];
            float width=thumb?.78f:i==3?.51f:.605f;
            for(int j=0;j<3;j++){
                if(thumb && j==1)continue;
                if(j>0){
                    part=part.getChild(j==1?"middle":"tip");
                    part.translateAndRotate(stack);
                }
                float h=length*(thumb?(j==0?.48f:.43f):j==0?.433f:j==1?.31f:.26f);
                float pad=outer?.045f:0;
                // A single hand pixel is extended around each phalanx. Keep texture
                // boundaries away from the neighbouring transparent UV islands.
                cube(stack.last(),out,light,uv,px,v+11,1,1,0,0,h*.47f,0,width-.033f*j+pad,h+.085f+pad,
                        (thumb?.94f:.78f)-.086f*j+pad,j==0?244:j==1?231:254);
            }
            stack.popPose();
        }
        stack.popPose();
    }
    private static void box(PoseStack p,VertexConsumer out,int light,int uv,int u,int v,int w,int h,int d,
                            float x,float y,float z,float sx,float sy,float sz){
        cube(p.last(),out,light,uv,u+d,v,w,h,d,x,y,z,sx,sy,sz,255);
    }
    private static void cube(PoseStack.Pose pose,VertexConsumer out,int light,int uv,int u,int v,int w,int h,int d,
                             float x,float y,float z,float sx,float sy,float sz,int tint){
        for(int face=0;face<6;face++){
            boolean side=face==1||face==3;
            int start=d==0?u:switch(face){case 1 -> u+w;case 2 -> u+w+d;case 3 -> u-d;default -> u;};
            int span=d>0 && side?d:w;
            float nx=face==1?1:face==3?-1:0, ny=face==4?-1:face==5?1:0, nz=face==0?-1:face==2?1:0;
            int shade=face==5?tint*4/5:tint;
            for(int i=0;i<4;i++){
                int a=i>1?1:-1,b=i==1||i==2?1:-1;
                float dx=side?nx:face==2?-a:a,dy=ny!=0?ny:b,dz=side?-nx*a:ny!=0?-ny*b:nz;
                float tx=(start+(a<0?.015f:span-.015f))/64f,ty=(v+(b<0?.015f:h-.015f))/64f;
                out.addVertex(pose,(x+dx*sx*.5f)/16,(y+dy*sy*.5f)/16,(z+dz*sz*.5f)/16)
                    .setColor(shade,shade,shade,255).setUv(tx,ty).setOverlay(uv).setLight(light).setNormal(pose,nx,ny,nz);
            }
        }
    }
}
