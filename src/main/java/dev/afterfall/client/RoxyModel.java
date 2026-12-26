package dev.afterfall.client;

import dev.afterfall.RoxyWardrobe.Slot;
import static dev.afterfall.RoxyWardrobe.Slot.*;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Vector3f;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.AnimationUtils;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.world.entity.Mob;

/** Local model units, 16 per block. Both appearances share the vanilla humanoid pivots. */
final class RoxyModel<T extends net.minecraft.world.entity.LivingEntity> extends HumanoidModel<T> {
    // Preserve the original height and shoe contact plane with a longer stride.
    static final float LEG_EXTRA=4.86f, SCALE=34f/(34f+LEG_EXTRA);
    private final boolean turned;
    private static final int SKIN=0, HAIR=1, LOCK=2, ORANGE=3, RED=4, WHITE=5,
            DARK=6, PANTS=7, POCKET=8, GOLD=9, IRIS=10, EYE=11, INK=12,
            FRECKLE=13, STEEL=14, WATCH=15, WOUND=16, SOLE=17, LIP=18, TEE=19,
            TEAL=20, PETROL=21, MINT=22, CRIMSON=23, SHADE=24, BLUSH=25,
            BRUISE=26, HEM=27, DEEP=28, MUD=30;

    RoxyModel(boolean turned) {
        this(turned,false);
    }
    RoxyModel(boolean turned,boolean gloves){
        super(mesh(turned,gloves));
        this.turned = turned;
        // The standalone player layer does not pass through LivingEntityRenderer.
        // Keep the cuboid parts and the tailored surfaces in the same coordinate space.
        young=false;
        sculpt();
        wear("racing");
        expression(0,0,0,false);
    }

    // Each palette swatch spans 64 x 32 texels, including room for the cuboid UV net.
    private static final class Piece {
        final PartDefinition root;
        int index;
        Piece(PartDefinition parent, String name, float x, float y, float z) {
            root = parent.addOrReplaceChild(name, CubeListBuilder.create(), PartPose.offset(x,y,z));
        }
        void box(int color,float x,float y,float z,float w,float h,float d) {
            tilt(color,x,y,z,w,h,d,0,0);
        }
        void tilt(int color,float x,float y,float z,float w,float h,float d,float pitch,float roll) {
            root.addOrReplaceChild("detail"+index++,CubeListBuilder.create()
                    .texOffs(color%4*64,color/4*32).addBox(-w/2,-h/2,-d/2,w,h,d),
                    PartPose.offsetAndRotation(x,y,z,pitch,0,roll));
        }
    }

    // Bevelled cross sections, precomputed once per renderer. Coordinates follow
    // ModelPart convention: down is positive Y, front is negative Z.
    record Ring(float y,float x,float z,float w,float d) {
        Vector3f[] corners(){
            float a=w*.5f,b=d*.5f,cut=Math.min(.43f,Math.min(a,b)*.42f);
            return new Vector3f[]{
                new Vector3f(x-a+cut,y,z-b),new Vector3f(x+a-cut,y,z-b),
                new Vector3f(x+a,y,z-b+cut),new Vector3f(x+a,y,z+b-cut),
                new Vector3f(x+a-cut,y,z+b),new Vector3f(x-a+cut,y,z+b),
                new Vector3f(x-a,y,z+b-cut),new Vector3f(x-a,y,z-b+cut)};
        }
    }
    private record Panel(int color, Vector3f[] corners, Vector3f normal,Vector3f[] smooth) {}
    static final class Surface {
        final java.util.List<Panel> panels=new java.util.ArrayList<>();
        void quad(int color,Vector3f a,Vector3f b,Vector3f c,Vector3f d){
            var n=new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a)).normalize();
            panels.add(new Panel(color,new Vector3f[]{a,b,c,d},n,null));
        }
        // Shared vertex normals across the cloth only. Metal, seams and hair keep hard edges.
        void fabric(int color,Vector3f[][] grid){
            int w=grid.length,h=grid[0].length;
            var normals=new Vector3f[w][h];
            for(int x=0;x<w;x++)for(int y=0;y<h;y++){
                var across=new Vector3f(grid[Math.min(w-1,x+1)][y]).sub(grid[Math.max(0,x-1)][y]);
                var down=new Vector3f(grid[x][Math.min(h-1,y+1)]).sub(grid[x][Math.max(0,y-1)]);
                normals[x][y]=down.cross(across).normalize().lerp(new Vector3f(0,0,-1),.34f).normalize();
            }
            for(int x=1;x<w;x++)for(int y=1;y<h;y++){
                panels.add(new Panel(color,new Vector3f[]{grid[x-1][y-1],grid[x-1][y],grid[x][y],grid[x][y-1]},
                        null,new Vector3f[]{normals[x-1][y-1],normals[x-1][y],normals[x][y],normals[x][y-1]}));
            }
        }
        void loft(int color,Ring... rings){
            Vector3f[] top=rings[0].corners(),prev=top;
            for(int k=1;k<rings.length;k++){
                Vector3f[] next=rings[k].corners();
                for(int i=0;i<8;i++){
                    int j=(i+1)%8;
                    quad(color,prev[i],next[i],next[j],prev[j]);
                }
                prev=next;
            }
            for(int i=1;i<7;i+=2){
                quad(color,top[0],top[i],top[i+1],top[i+2]);
                quad(color,prev[0],prev[i+2],prev[i+1],prev[i]);
            }
        }
        void draw(PoseStack stack,VertexConsumer out,int light,int overlay,int tint,ModelPart parent){
            draw(stack,out,light,overlay,tint,parent,null,false);
        }
        void draw(PoseStack stack,VertexConsumer out,int light,int overlay,int tint,ModelPart parent,ClothMotion motion,boolean string){
            if(!parent.visible)return;
            stack.pushPose();
            parent.translateAndRotate(stack);
            var pose=stack.last();
            for(Panel p:panels){
                for(int i=0;i<4;i++){
                    Vector3f v=p.corners[i],n=p.smooth==null?p.normal:p.smooth[i];
                    float u=(p.color%4*64+1+(i>1?4:0))/256f;
                    float texV=(p.color/4*32+1+(i==1||i==2?5:0))/256f;
                    float lightness=Math.min(1f,.92f-.17f*n.y-.12f*n.x+.065f*(float)Math.cos(v.y*1.4f));
                    if(p.color==11) lightness=.945f-.105f*n.y-.09f*n.x+.028f*(float)Math.cos(v.y*1.4f);
                    if(p.color==TEE) lightness=.97f+.026f*(float)Math.cos(v.y*1.6f);
                    if(p.color==LOCK || p.color==HAIR) lightness*=v.y>-5?.81f:1f;
                    if(p.smooth!=null){
                        lightness=.944f-.018f*n.y-.058f*n.x+.017f*(float)Math.cos(v.x*13);
                        lightness-=.019f*(float)Math.exp(-Math.pow((v.y-5.55f)/.63f,2));
                    }
                    int shade=Math.clamp((int)(lightness*255),0,255);
                    float x=v.x,y=v.y,z=v.z;
                    if(motion!=null){
                        if(y<=1.06f && p.color==11 && !string && v.z>3.23f){
                            float t=Math.clamp((y+7)*.114f,0,1)*Math.clamp((z-3.23f)*.44f,0,1);
                            x+=motion.nape(t)*.75f;
                            z+=motion.back(t)*.11f;
                        }else if(string){
                            float t=(y-1.63f)*.24f;
                            float twist=motion.twist(t);
                            x+=motion.cord(t)*.51f+Math.signum(x)*twist*.32f;
                            z-=Math.max(0,motion.swing(t))*.63f;
                            y-=Math.abs(motion.cord(t))*.09f;
                            z-=motion.back(t)*.17f;
                            y-=motion.rise(t)*.34f;
                        }else if(y>4.6f){
                            float t=(y-4.6f)*.19f;
                            float drag=motion.back(t);
                            float twist=motion.twist(t)*Math.clamp(x*.26f,-1,1);
                            float edge=z>0?1:.52f;
                            z+=twist*edge*.68f;
                            y-=twist*.44f;
                            x+=motion.side(t)*.52f+Math.signum(x)*drag*.13f;
                            z+=z>0?drag:-drag*.19f;
                            y-=motion.rise(t)+drag*.17f;
                        }
                    }
                    out.addVertex(pose,x/16,y/16,z/16).setColor(net.minecraft.util.FastColor.ARGB32.multiply(tint,0xff000000|shade*0x010101)).setUv(u,texV)
                            .setOverlay(overlay).setLight(light).setNormal(pose,n.x,n.y,n.z);
                }
            }
            stack.popPose();
        }
    }
    private final Surface streak=new Surface(), fringe=new Surface(), tail=new Surface();
    private boolean alley;
    private float tailPitch,tailRoll;
    private final Surface figure=new Surface();
    private final Surface wisps=new Surface(),bangs=new Surface(), jacket=new Surface(), tank=new Surface(), rightCargo=new Surface(), leftCargo=new Surface();
    private final Tailoring tailor=new Tailoring();
    private final Surface straightTank=new Surface(),fittedHood=new Surface(),fittedBase=new Surface(),fittedJacket=new Surface();
    private Surface tankFit(){return tailor.fit?tank:straightTank;}
    private Surface jacketFit(){return tailor.fit?fittedJacket:jacket;}
    private void torso(PoseStack stack,VertexConsumer out,int light,int uv){
        tailor.draw(Tailoring.TORSO,0,stack,out,light,uv);
        if(tailor.fit && body.getChild("hoodie").visible)fittedHood.draw(stack,out,light,uv,-1,originPart);
        if(tailor.fit && body.getChild("base").visible && !tailor.covers)fittedBase.draw(stack,out,light,uv,-1,originPart);
    }
    private void sculpt(){
        figure.loft(SKIN,new Ring(5.27f,0,0,6.23f,3.47f),new Ring(6.52f,0,.01f,5.93f,3.42f),new Ring(7.45f,0,.02f,5.65f,3.21f),
            new Ring(8.63f,0,.06f,6.06f,3.41f),new Ring(9.47f,0,.04f,6.73f,3.68f),new Ring(10.47f,0,0,7.1f,3.86f));
        straightTank.loft(TEE,new Ring(1.66f,0,-1.87f,4.36f,.28f),new Ring(6.37f,0,-1.9f,4.33f,.33f),new Ring(8.43f,0,-2.01f,4.65f,.5f));
        fittedHood.loft(TEAL,new Ring(1.52f,0,-2.29f,6.94f,.23f),new Ring(3.61f,0,-2.49f,7.13f,.56f),
            new Ring(4.69f,0,-2.48f,7.1f,.52f),new Ring(6.12f,0,-2.29f,6.96f,.29f));
        fittedBase.loft(DARK,new Ring(1.45f,0,-1.86f,5.6f,.15f),new Ring(3.79f,0,-2.13f,5.85f,.74f),
            new Ring(4.69f,0,-2.13f,5.7f,.69f),new Ring(6.25f,0,-1.86f,5.6f,.17f));
        for(int s:new int[]{-1,1}){
            wisps.loft(HAIR,new Ring(-8.12f,2.36f*s,-2.54f,1.76f,1.78f),
                    new Ring(-6.66f,3.78f*s,-3.65f,1.48f,1.8f),
                    new Ring(-4.48f,4.71f*s,-3.04f,.38f,.84f));
            wisps.loft(LOCK,new Ring(-8.04f,3.02f*s,-1.22f,2.34f,3.44f),
                    new Ring(-7.08f,4.31f*s,-.69f,1.78f,2.97f),
                    new Ring(-5.49f,5.42f*s,.66f,.28f,1.13f));
            wisps.loft(LOCK,new Ring(-8.76f,1.45f*s,-2.4f,2.4f,2.8f),
                    new Ring(-7.54f,3.02f*s,-2.99f,2.36f,3.1f),
                    new Ring(-5.44f,4.32f*s,-2.54f,1.52f,1.87f),
                    new Ring(-4.81f,4.92f*s,-2.02f,.33f,.73f));
            wisps.loft(HAIR,new Ring(-7.11f,3.62f*s,-1.76f,1.83f,2.83f),
                    new Ring(-4.77f,4.69f*s,-.7f,1.79f,3.3f),
                    new Ring(-3.01f,5.16f*s,.73f,.37f,1.08f));
            wisps.loft(LOCK,new Ring(-6.11f,3.91f*s,.3f,1.9f,2.84f),
                    new Ring(-3.37f,4.72f*s,2.22f,1.65f,2.74f),
                    new Ring(-1.4f,4.9f*s,3.91f,.36f,.97f));
            jacket.loft(CRIMSON,new Ring(4.89f,s*3.06f,-2.21f,1.53f,.24f),
                    new Ring(5.36f,s*3.15f,-2.36f,1.56f,.36f),
                    new Ring(5.56f,s*3.11f,-2.41f,1.41f,.18f));
            jacket.loft(RED,new Ring(.06f,s*3.05f,0,2.09f,5.46f),
                    new Ring(2.75f,s*3.15f,0,1.93f,5.26f),
                    new Ring(5.45f,s*2.92f,.04f,1.67f,4.58f),
                    new Ring(7.85f,s*3.21f,0,2.03f,5.17f));
            fittedJacket.loft(RED,new Ring(.06f,s*3.05f,0,2.09f,5.46f),
                    new Ring(2.45f,s*3.15f,-.18f,1.98f,5.51f),
                    new Ring(3.47f,s*3.24f,-.38f,2.05f,5.84f),
                    new Ring(4.18f,s*3.19f,-.43f,2.06f,5.85f),
                    new Ring(4.87f,s*3.11f,-.28f,1.91f,5.53f),
                    new Ring(5.59f,s*2.95f,.03f,1.69f,4.59f),
                    new Ring(7.85f,s*3.21f,0,2.03f,5.17f));
            float[] zipY={2.27f,3.45f,4.18f,4.87f,5.59f,6.63f,7.83f};
            float[] zipZ={3.02f,3.34f,3.39f,3.1f,2.49f,2.54f,2.78f};
            for(int j=1;j<zipY.length;j++){
                fittedJacket.loft(WHITE,new Ring(zipY[j-1],s*2.34f,-zipZ[j-1],.15f,.13f),
                        new Ring(zipY[j],s*2.34f,-zipZ[j],.15f,.13f));
            }
            if(s>0)fittedJacket.loft(DARK,new Ring(3.12f,3.24f,-3.31f,1.13f,.12f),new Ring(3.89f,3.24f,-3.4f,1.12f,.12f));
            if(s>0)fittedJacket.loft(ORANGE,new Ring(3.41f,3.24f,-3.4f,.95f,.12f),new Ring(3.58f,3.24f,-3.44f,.95f,.12f));
            Surface leg=s<0?rightCargo:leftCargo;
            leg.loft(PANTS,new Ring(.05f,0,0,3.96f,4.12f),
                    new Ring(2.37f,s*.27f,-.07f,4.29f,4.26f),
                    new Ring(4.9f,s*.32f,0,4.65f,4.52f),
                    new Ring(5.92f,s*.19f,0,4.1f,4.19f));
        }
        // Chunky, individually tapered locks form a broken fringe. The sides
        // frame the cheekbones and clear the pupils when the head turns.
        float[] ends={.35f,-3.31f,-4.33f,-2.41f,-4.22f,-3.54f,.39f};
        for(int i=-3;i<=3;i++){
            float end=ends[i+3],root=i*1.04f,edge=i*1.16f+(i==0?-.14f:.04f);
            Surface section=i==-1?streak:bangs;
            int color=i==-1?11:i%2==0?LOCK:HAIR;
            section.loft(color,new Ring(-8.59f,root*.94f,-3.21f,1.61f,1.87f),
                    new Ring(-7.34f,root,-4.11f,1.44f,1.42f),
                    new Ring(-5.57f,edge+.16f,-4.38f,1.34f,1.46f),
                    new Ring(end-.53f,edge,-4.31f,i==0?.83f:1.07f,1.19f),
                    new Ring(end,edge-.08f,-4.19f,i==0?.64f:.91f,.96f));
        }
        for(int s:new int[]{-1,1}){
            fringe.loft(HAIR,new Ring(-7.57f,3.51f*s,-2.1f,1.58f,3.33f),
                new Ring(-4.73f,4.02f*s,-2.84f,1.2f,2.24f),
                new Ring(-1.87f,4.22f*s,-2.66f,.95f,1.42f),new Ring(.83f,3.88f*s,-2.43f,.74f,1.26f));
            fringe.loft(LOCK,new Ring(-6.76f,3.54f*s,-.41f,1.96f,3.11f),
                new Ring(-4.23f,4.22f*s,.71f,1.37f,3.26f),new Ring(-1.31f,4.16f*s,1.77f,.97f,1.89f));
        }
        for(int i=-2;i<=2;i++){
            float lean=i*.82f,dy=Math.abs(i)*.57f;
            tail.loft(i%2==0?HAIR:LOCK,new Ring(-7.82f,lean*.62f,3.88f,1.63f,1.73f),
                new Ring(-9.36f+dy,lean,5.06f,1.51f,2.18f),
                new Ring(-8.26f+dy,lean*1.34f,6.79f,1.74f,2.5f),
                new Ring(-5.49f+dy,lean*1.57f,7.76f,1.73f,2.08f),
                new Ring(-2.29f-dy,lean*1.52f,8.05f,1.31f,1.91f),
                new Ring(-.39f-dy,lean*1.23f,7.86f,.72f,.79f));
        }
        // The knit follows the chest, hanging a little looser below the bust.
        float[] heights={.91f,1.32f,1.93f,2.54f,3.1f,3.61f,4.06f,4.41f,4.83f,5.22f,5.59f,6.13f,6.64f,7,7.25f,7.48f,7.92f,8.28f,8.53f};
        float[] lateral={-3.22f,-3.07f,-2.78f,-2.36f,-1.89f,-1.38f,-.84f,-.42f,0,.42f,.84f,1.38f,1.89f,2.36f,2.78f,3.07f,3.22f};
        Vector3f[][] knit=new Vector3f[lateral.length][heights.length];
        for(int i=0;i<lateral.length;i++)for(int j=0;j<heights.length;j++){
            float x=lateral[i], y=heights[j], a=Math.abs(x);
            float waist=1-.041f*(float)Math.exp(-Math.pow((y-6.91f)/1.66f,2));
            float crease=(float)Math.exp(-Math.pow((y-7.49f+.12f*x)/.23f,2))*.085f;
            float relief=Tailoring.profile(x,y,true);
            float depth=2.02f+.065f*(1-a/3.22f)+relief+crease;
            if(a>2.78f)depth-=(a-2.78f)*1.05f;
            knit[i][j]=new Vector3f(x*waist,y,-depth);
        }
        tank.fabric(TEE,knit);
        tank.loft(HEM,new Ring(8.19f,0,-.01f,6.51f,4.31f),new Ring(8.38f,0,-.02f,6.63f,4.43f),
                new Ring(8.62f,0,-.02f,6.51f,4.34f));
        if(!turned){
            for(int s:new int[]{-1,1})for(int j=0;j<10;j++){
                float y=1.03f+j*.19f, x=s*(1.23f-j*.127f);
                float z=-2.19f-Tailoring.profile(x,y,true);
                float y2=y+.2f,x2=x-s*.135f,z2=-2.19f-Tailoring.profile(x2,y2,true);
                tank.loft(j%2==0?STEEL:POCKET,new Ring(y,x,z,.098f,.11f),new Ring(y2,x2,z2,.096f,.11f));
            }
            tank.loft(DARK,new Ring(2.81f,0,-2.91f,.72f,.22f),new Ring(3.94f,.08f,-3.42f,.79f,.24f));
            tank.loft(STEEL,new Ring(3.03f,.01f,-3.17f,.45f,.08f),new Ring(3.68f,.05f,-3.45f,.46f,.08f));
        }
    }

    @Override public void renderToBuffer(PoseStack stack,VertexConsumer out,int light,int overlay,int tint){
        super.renderToBuffer(stack,out,light,overlay,tint);
        figure.draw(stack,out,light,overlay,tint,body);
        if(head.getChild("looseHair").visible)wisps.draw(stack,out,light,overlay,tint,head);
        bangs.draw(stack,out,light,overlay,tint,head);
        if(head.getChild("looseHair").visible){
            fringe.draw(stack,out,light,overlay,tint,head);
            stack.pushPose();
            head.translateAndRotate(stack);
            stack.translate(0,-.474f,.266f);
            stack.mulPose(com.mojang.math.Axis.XP.rotation(tailPitch));
            stack.mulPose(com.mojang.math.Axis.ZP.rotation(tailRoll));
            stack.translate(0,.474f,-.266f);
            tail.draw(stack,out,light,overlay,tint,originPart);
            stack.popPose();
        }
        streak.draw(stack,out,light,overlay,alley?0xff2e2834:0xffff8538,head);
        tailor.head(head,stack,out,light,overlay,1);
        if(body.getChild("shirt").visible) tankFit().draw(stack,out,light,overlay,tint,body);
        if(body.getChild("racing").visible) jacketFit().draw(stack,out,light,overlay,tint,body,tailor.motion,false);
        stack.pushPose();
        body.translateAndRotate(stack);
        torso(stack,out,light,overlay);
        stack.popPose();
        for(int s:new int[]{-1,1}){
            stack.pushPose();
            var arm=s<0?rightArm:leftArm;
            arm.translateAndRotate(stack);
            tailor.draw(Tailoring.ARM,s,stack,out,light,overlay);
            arm.getChild("elbow").translateAndRotate(stack);
            tailor.draw(Tailoring.CUFF,s,stack,out,light,overlay);
            stack.popPose();
            stack.pushPose();
            var leg=s<0?rightLeg:leftLeg;
            leg.translateAndRotate(stack);
            tailor.draw(Tailoring.THIGH,s,stack,out,light,overlay);
            leg.getChild("knee").translateAndRotate(stack);
            tailor.draw(Tailoring.CALF,s,stack,out,light,overlay);
            stack.popPose();
        }
        if(body.getChild("belt").visible && tailor.pants==null){
        rightCargo.draw(stack,out,light,overlay,tint,rightLeg);
        leftCargo.draw(stack,out,light,overlay,tint,leftLeg);
        }
    }

    static ModelPart mesh(boolean dead) {return mesh(dead,false);}
    static ModelPart mesh(boolean dead,boolean gloves) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        new Piece(root,"hat",0,0,0);
        Piece head = new Piece(root,"head",0,0,0);
        head.box(SKIN,0,-3.75f,0,7.68f,7.5f,7.4f);
        Piece looseHair=new Piece(head.root,"looseHair",0,0,0);
        head.box(HAIR,0,-7,0,8,2,8);
        head.box(HAIR,0,-4.1f,3.22f,7.9f,7.59f,2);
        // A staggered nape covers the square edge of the scalp when viewed from behind.
        for(int i=-3;i<=3;i++){
            float len=(i%2==0?2.92f:2.51f)-.14f*Math.abs(i);
            looseHair.tilt(i%2==0?HAIR:LOCK,i*1.09f,-1.06f+.05f*i,4.25f,
                    1.39f,len,.84f,-.23f,.14f*i);
        }
        for(int i=-3;i<=3;i++){
            looseHair.tilt(i%2==0?LOCK:HAIR,i*1.1f,-7.9f,0,1.45f,1.15f,7.6f,.04f*i,.09f*i);
            looseHair.tilt(i%2==0?LOCK:HAIR,i*1.12f,-4.65f,4,1.4f,6.9f-(i*i%3)*.54f,1.25f,-.11f,.06f*i);
            looseHair.tilt(i%2==0?HAIR:LOCK,i*1.12f,-4.78f+(i%2)*.52f,4.51f,
                    1.18f,5.88f-Math.abs(i)*.34f,1.08f,.07f,.18f+(i%3)*.11f);
            looseHair.tilt(i%2==0?LOCK:HAIR,i*1.07f,-6.98f,3.69f,
                    1.42f,3.66f,1.96f,.42f,.07f*i);
        }
        Piece eyes = new Piece(head.root,"eyes",0,-3.16f,0);
        Piece closed=new Piece(head.root,"closed",0,0,0);
        Piece gaze=new Piece(eyes.root,"gaze",0,0,0);
        Piece irisBase=new Piece(gaze.root,"teal",0,0,0);
        Piece irisSlate=new Piece(gaze.root,"slate",0,0,0);
        Piece brows=new Piece(head.root,"brows",0,0,0);
        for(int s : new int[]{-1,1}) {
            for(int j=0;j<4;j++)
                looseHair.tilt(j%2==0?HAIR:LOCK,s*3.85f,-5+j*.28f,-2.6f+j*1.85f,1.32f,5.1f+j*.7f,2.1f,-.18f,-s*.14f);
            looseHair.tilt(LOCK,s*3.45f,-7.09f,-1.6f,1.37f,3.18f,4.78f,-.45f,-s*.46f);
            looseHair.tilt(HAIR,s*4.05f,-6.55f,-.97f,1.22f,3.42f,3.83f,-.64f,-s*.32f);
            looseHair.tilt(LOCK,s*4.29f,-4.68f,.25f,.83f,3.17f,2.77f,-.66f,s*.34f);
            head.tilt(HAIR,s*3.41f,-4.49f,-3.68f,.77f,3.38f,1.45f,-.11f,-s*.23f);
            head.tilt(LOCK,s*2.57f,-6.91f,-4.18f,1.08f,2.88f,1.36f,.12f,-s*.61f);
            looseHair.tilt(HAIR,s*4.15f,-4.46f,-2.9f,.91f,3.19f,1.17f,-.38f,-s*.31f);
            head.tilt(dead?BRUISE:SHADE,s*3.48f,-2.86f,-3.725f,.35f,3.36f,.041f,0,-s*.08f);
            head.box(SKIN,s*3.89f,-1.47f,-3.22f,.58f,1.23f,.72f);
            looseHair.tilt(HAIR,s*4.39f,-4.28f,2.81f,1.22f,4.69f,1.95f,-.44f,-s*.34f);
            looseHair.tilt(LOCK,s*3.89f,-5.88f,-2.16f,1.21f,4.78f,2.04f,-.46f,-s*.58f);
            looseHair.tilt(LOCK,s*4.3f,-5.26f,1.48f,1.52f,3.21f,3.63f,-.65f,-s*.43f);
            looseHair.tilt(HAIR,s*4.08f,-3.31f,1.56f,1.18f,3.49f,3.68f,-.65f,-s*.32f);
            looseHair.tilt(LOCK,s*3.52f,-6.9f,-2.75f,1.54f,3.66f,2.13f,-.35f,-s*.59f);
            if(dead) {
                head.tilt(FRECKLE,s*1.9f,-2.89f,-3.72f,2.46f,1.67f,.11f,0,s*.045f);
                head.tilt(FRECKLE,s*2.58f,-4.84f,-3.79f,.11f,1.74f,.1f,0,-s*.2f);
                head.tilt(FRECKLE,s*2.23f,-4.88f,-3.78f,.11f,.87f,.14f,0,s*.66f);
            }
            closed.tilt(INK,s*1.85f,-2.85f,-3.83f,2.13f,.17f,.18f,0,-s*.06f);
            closed.tilt(INK,s*2.98f,-2.99f,-3.85f,.44f,.17f,.18f,0,-s*.29f);
            eyes.box(dead?FRECKLE:EYE,s*1.82f,.19f,-3.76f,2.27f,1.19f,.12f);
            if(!dead){
                irisSlate.box(STEEL,s*1.68f,.21f,-3.846f,1.27f,1.15f,.12f);
                irisSlate.box(POCKET,s*1.68f,-.08f,-3.91f,1.24f,.56f,.08f);
                irisSlate.box(HEM,s*1.68f,.62f,-3.928f,.74f,.156f,.077f);
            }
            irisBase.box(IRIS,s*1.64f,.21f,-3.846f,dead?1.52f:1.23f,1.17f,.12f);
            if(!dead) {
                irisBase.box(DEEP,s*1.64f,-.11f,-3.91f,1.21f,.47f,.08f);
                irisBase.box(WATCH,s*1.64f,.55f,-3.918f,.8f,.18f,.06f);
                gaze.box(INK,s*1.64f,.068f,-3.982f,.37f,.73f,.081f);
                gaze.box(WHITE,s*1.64f-.31f,.061f,-4.052f,.202f,.19f,.058f);
            }
            eyes.tilt(INK,s*1.86f,-.35f,-4.014f,2.47f,.304f,.21f,0,s*.037f);
            brows.tilt(HAIR,s*1.87f,-4.17f,-3.8f,1.94f,.24f,.18f,0,-s*.11f);
            if(dead)head.tilt(BRUISE,s*2.19f,-1.96f,-3.748f,1.53f,.32f,.046f,0,-s*.08f);
            else for(int i=0;i<3;i++)
                head.tilt(BLUSH,s*(2.31f+i*.24f),-1.97f-.04f*i,-3.731f,.14f,.18f,.081f,0,s*.37f);
            head.tilt(dead?BRUISE:SHADE,s*2.17f,-2.34f,-3.735f,1.52f,.067f,.095f,0,-s*.041f);
            eyes.tilt(INK,s*2.73f,-.24f,-3.86f,.25f,.54f,.23f,0,s*.2f);
            eyes.tilt(INK,s*2.91f,-.49f,-3.89f,.55f,.21f,.23f,0,-s*.41f);
            head.box(WHITE,s*3.86f,-1.31f,-3.872f,.23f,.22f,.08f);
        }
        Piece smile=new Piece(head.root,"smile",0,0,0);
        smile.tilt(LIP,.53f,-1.18f,-3.78f,.29f,.095f,.13f,0,-.26f);
        smile.tilt(LIP,0,-1.12f,-3.78f,.94f,.093f,.13f,0,-.067f);
        Piece mouth=new Piece(head.root,"mouth",0,-1.12f,-3.8f);
        mouth.tilt(INK,0,0,0,1.52f,1.04f,.21f,0,dead?.13f:-.06f);
        mouth.tilt(WHITE,0,-.34f,-.13f,1.19f,.19f,.09f,0,dead?.13f:-.06f);
        mouth.tilt(dead?WOUND:LIP,0,.29f,-.14f,1.06f,.23f,.11f,0,.04f);
        if(dead){

            head.tilt(FRECKLE,-2.5f,-1.5f,-3.82f,.14f,1.55f,.08f,0,.32f);
            head.tilt(FRECKLE,2.73f,-1.97f,-3.82f,.11f,.93f,.08f,0,-.3f);
            head.tilt(FRECKLE,2.54f,-1.59f,-3.82f,.1f,.65f,.08f,0,.64f);
            head.tilt(FRECKLE,-2.18f,-1.07f,-3.83f,.13f,.65f,.08f,0,-.42f);
        }
        looseHair.tilt(LOCK,1.57f,-8.24f,-2.02f,2.72f,1.37f,3.93f,-.16f,.34f);
        looseHair.tilt(HAIR,-2.08f,-8.21f,-1.69f,2.48f,1.14f,4.14f,-.19f,-.38f);
        var stripe=new Piece(looseHair.root,"stripe",0,0,0);
        stripe.tilt(ORANGE,-.98f,-8.53f,-1.72f,1.22f,.51f,4.24f,.02f,0);
        for(int i=0;i<2;i++){
            looseHair.tilt(DARK,3.28f,-5.73f+i*.68f,-5.15f,1.58f,.41f,.23f,0,-.1f);
            looseHair.tilt(WHITE,3.29f,-5.82f+i*.68f,-5.29f,1.54f,.29f,.18f,0,-.1f);
        }
        head.tilt(dead?BRUISE:FRECKLE,2.35f,-1.19f,-3.78f,1.18f,.56f,.12f,0,.112f);
        head.tilt(dead?WOUND:SHADE,2.36f,-1.19f,-3.91f,1.06f,.45f,.07f,0,.112f);
        head.tilt(dead?BRUISE:BLUSH,2.37f,-1.19f,-3.99f,.54f,.43f,.07f,0,.112f);

        Piece body = new Piece(root,"body",0,0,0);
        body.box(SKIN,0,2.57f,0,6.26f,5.64f,3.48f);
        body.box(SKIN,0,-.48f,0,3.68f,2.38f,3.34f);
        Piece shirt=new Piece(body.root,"shirt",0,0,0);
        Piece basic=new Piece(body.root,"base",0,0,0);
        basic.box(DARK,0,5,0,6.5f,8.7f,3.82f);
        basic.box(POCKET,0,9.1f,0,6.6f,.61f,3.93f);
        for(int s:new int[]{-1,1}){
            body.tilt(SKIN,s*3.58f,1.34f,0,2.32f,2.64f,3.08f,0,s*.07f);
            shirt.tilt(TEE,s*2.69f,1.58f,0,.91f,3.09f,3.93f,0,s*.12f);
            shirt.tilt(HEM,s*3.13f,2.81f,-1.72f,.17f,2.22f,.41f,0,s*.09f);
        }
        shirt.box(TEE,0,4.68f,0,6.18f,7.78f,3.82f);
        Piece vest=new Piece(body.root,"vest",0,0,0);
        if(!dead) {
        vest.tilt(STEEL,-.49f,1.89f,-2.48f,.14f,1.89f,.15f,0,-.45f);
        vest.tilt(STEEL,.49f,1.89f,-2.48f,.14f,1.89f,.15f,0,.45f);
        vest.tilt(DARK,0,3.18f,-2.59f,.79f,1.18f,.25f,0,.13f);
        vest.box(STEEL,0,3.18f,-2.76f,.4f,.63f,.11f);
        }
        shirt.box(DARK,0,1,-2,3.56f,.6f,.26f);
        Piece coat=new Piece(body.root,"racing",0,0,0);
        Piece hood=new Piece(body.root,"hoodie",0,0,0);
        hood.box(TEAL,0,4.68f,0,7.49f,9.26f,4.74f);
        hood.box(PETROL,0,8.93f,0,7.64f,1.03f,4.79f);
        Piece hoodBack=new Piece(hood.root,"back",0,0,0);
        hoodBack.box(PETROL,0,1.56f,2.66f,7.82f,4.25f,2.27f);
        hoodBack.tilt(TEAL,0,3.33f,2.98f,6.75f,2.57f,1.84f,-.36f,0);
        for(int s:new int[]{-1,1}){
            hood.tilt(TEAL,s*2.75f,.35f,0,2.33f,2.26f,5.52f,0,s*.28f);
            hood.tilt(PETROL,s*1.69f,1.03f,-2.61f,1.03f,3.86f,.51f,0,s*.66f);

            hood.tilt(PETROL,s*2.41f,6.87f,-2.65f,.32f,2.45f,.27f,0,-s*.54f);
            hood.tilt(MINT,s*2.36f,6.96f,-2.82f,.09f,2.12f,.08f,0,-s*.54f);
            coat.tilt(CRIMSON,s*3.18f,6.56f,-2.47f,1.43f,.34f,.25f,0,-s*.32f);
            coat.tilt(RED,s*3.18f,6.82f,-2.49f,1.46f,.29f,.31f,0,-s*.26f);
            shirt.tilt(HEM,s*1.95f,7.46f,-2.12f,1.79f,.21f,.14f,0,s*.21f);
        }
        hood.tilt(PETROL,-1.76f,5.42f,-2.412f,3.04f,.22f,.19f,0,.17f);
        hood.tilt(TEAL,-1.74f,5.64f,-2.482f,3.08f,.35f,.25f,0,.16f);
        hood.tilt(PETROL,2.55f,5.36f,-2.405f,1.99f,.19f,.15f,0,-.36f);
        hood.box(TEAL,0,7.02f,-2.48f,4.74f,2.69f,.37f);
        hood.box(PETROL,0,8.24f,-2.74f,5.59f,.19f,.16f);
        hood.tilt(MINT,2.36f,3.66f,-2.58f,1.22f,.33f,.18f,0,-.51f);
        hood.tilt(MINT,2.36f,4.27f,-2.58f,1.22f,.33f,.18f,0,-.51f);
        coat.box(RED,0,4.28f,1.8f,7.6f,8.56f,1);
        for(int s:new int[]{-1,1}){
            coat.tilt(WHITE,2.27f*s,5.6f,-2.61f,.23f,4.8f,.25f,0,s*.043f);
            coat.tilt(RED,3.76f*s,-.26f,.54f,1.48f,2.76f,4.73f,0,s*.41f);
            coat.tilt(RED,3.08f*s,.11f,-2.43f,1.63f,1.9f,1.28f,0,s*.43f);
            coat.tilt(WHITE,4.23f*s,-1.43f,.54f,1.58f,.19f,4.75f,0,s*.38f);
            coat.tilt(RED,s*2.8f,2.02f,-2.55f,1.24f,2.84f,.43f,0,-s*.25f);
            coat.tilt(WHITE,s*2.26f,2.11f,-2.83f,.17f,2.73f,.17f,0,-s*.25f);
            coat.tilt(WHITE,s*2.23f,-.09f,-2.92f,.21f,2.72f,.24f,0,s*.38f);
            coat.tilt(RED,s*3.26f,7.34f,-.12f,1.87f,1.31f,4.88f,0,-s*.14f);
            coat.box(DARK,s*3,8.12f,-.12f,1.97f,.64f,5.04f);
            coat.box(WHITE,s*3,7.78f,-2.68f,1.83f,.17f,.16f);
        }
        coat.box(DARK,3,3.41f,-2.72f,1.46f,1.25f,.25f);
        coat.box(ORANGE,3,3.41f,-2.9f,1.28f,.24f,.12f);
        for(int i=0;i<3;i++) coat.tilt(WHITE,(i-1)*.32f,2.91f+i*1.35f,2.37f,
                i==1?2.68f:1.01f,i==1?.72f:2.26f,.22f,0,i==1?.17f:.49f);
        body.tilt(FRECKLE,.12f,9.39f,-1.77f,.13f,.28f,.12f,0,.18f);
        body.box(DARK,0,10.98f,0,7.36f,2.05f,3.9f);
        Piece belt=new Piece(body.root,"belt",0,0,0);
        Piece stains=new Piece(body.root,"grime",0,0,0);
        for(int j=0;j<6;j++)stains.tilt(MUD,1.62f-j*.33f,5.31f+j%3*.45f,-2.56f,.32f,.27f+j%2*.45f,.12f,0,.41f);
        Piece splashes=new Piece(body.root,"splashes",0,0,0);
        for(int j=0;j<4;j++)splashes.tilt(MUD,-2.96f+j*.24f,6.95f-j*.32f,-2.77f,.29f,.64f-j%2*.33f,.12f,0,.31f);
        belt.box(PANTS,0,10.95f,0,7.8f,2.1f,4.12f);
        belt.box(DARK,0,10.76f,0,8,1.19f,4.32f);
        belt.box(STEEL,0,10.76f,-2.25f,1.94f,1.31f,.31f);
        belt.box(INK,0,10.76f,-2.44f,1.33f,.73f,.12f);
        if(dead){
            splashes.tilt(WOUND,1.62f,4.32f,-2.57f,.48f,1.04f,.19f,0,.36f);
            splashes.tilt(WOUND,1.19f,4.78f,-2.59f,.23f,.91f,.17f,0,.34f);
            hood.tilt(PETROL,-2.59f,5.15f,-2.67f,1.34f,.42f,.12f,0,-.24f);
            hood.tilt(HEM,-2.59f,5.15f,-2.77f,.9f,.18f,.11f,0,-.24f);
        }
        if(dead) for(int i=0;i<6;i++) {
            stains.box(WOUND,1.56f-i*.35f,5.99f+i%3*.31f,-2.41f,.18f,.27f,.21f);
            stains.box(WOUND,-1.61f+i*.22f,3.13f+i%3*.26f,-2.47f,.18f,.29f,.16f);
        }
        if(dead) for(int i=0;i<4;i++) stains.tilt(WOUND,.71f+i*.26f,5.7f-i*.29f,-2.63f,.35f,1+i%2,.14f,0,.35f);

        for(int s:new int[]{-1,1}){
            String side=s<0?"right":"left";
            Piece arm = new Piece(root,side+"_arm",s*5,2,0);
            float x=s*.62f;
            arm.box(gloves?POCKET:SKIN,x,1.42f,0,2.67f,5.12f,3.18f);
            arm.box(gloves?POCKET:SKIN,x,-.43f,0,2.97f,2.32f,3.43f);
            arm.box(gloves?POCKET:SKIN,x,3.87f,.07f,2.52f,.89f,3.04f);
            Piece sleeve=new Piece(arm.root,"racing",0,0,0);
            Piece fleece=new Piece(arm.root,"hoodie",0,0,0);
            fleece.box(TEAL,x,.75f,0,3.78f,5.74f,4.18f);
            fleece.tilt(PETROL,x,2.49f,0,3.92f,.58f,4.31f,0,-s*.11f);
            fleece.tilt(TEAL,x,2.92f,0,4.01f,.57f,4.41f,0,-s*.09f);
            fleece.box(MINT,x,-.46f,0,3.86f,.34f,4.22f);
            sleeve.tilt(CRIMSON,x,-.14f,-2.17f,3.31f,.27f,.22f,0,s*.18f);
            sleeve.tilt(RED,x,.18f,-2.21f,3.34f,.44f,.24f,0,s*.15f);
            sleeve.tilt(RED,x,-.38f,0,3.69f,3.3f,4.22f,0,-s*.06f);
            sleeve.tilt(RED,x+s*.08f,-1.59f,0,3.36f,1.18f,4.04f,0,s*.13f);
            sleeve.tilt(RED,x+s*1.46f,.18f,0,.87f,1.94f,4.32f,0,s*.21f);
            sleeve.box(DARK,x,1.37f,0,3.73f,.7f,4.24f);
            sleeve.box(WHITE,x,2.18f,0,3.72f,.99f,4.23f);
            sleeve.box(ORANGE,x,2.83f,0,3.72f,.36f,4.22f);
            sleeve.box(DARK,x,3.35f,0,3.83f,.78f,4.31f);
            if(dead && s<0) {
                for(int j=0;j<4;j++) sleeve.tilt(j%2==0?RED:DARK,x-1.63f,3.17f,j-1.51f,
                        .71f,1.96f-j%2*.86f,.87f,.12f*j,-.14f);
            }
            Piece forearm = new Piece(arm.root,"elbow",x,3.66f,0);
            Piece cuff=new Piece(forearm.root,"hoodie",0,0,0);
            cuff.box(TEAL,0,1.04f,0,3.66f,3.24f,3.97f);
            cuff.tilt(PETROL,0,2.22f,0,3.69f,.74f,4.01f,0,s*.08f);
            forearm.box(gloves?POCKET:SKIN,0,1.29f,0,2.61f,3.36f,3.04f);
            forearm.box(gloves?POCKET:SKIN,0,2.95f,0,2.26f,1.02f,2.46f);
            forearm.box(POCKET,0,2.98f,0,2.94f,.83f,3.28f);
            Piece hand=new Piece(forearm.root,"wrist",0,3.24f,0);
            hand.box(DARK,0,.77f,0,2.77f,1.69f,1.61f);
            hand.box(POCKET,0,.43f,-.82f,2.64f,.43f,.19f);
            hand.box(DARK,0,1.23f,.46f,2.63f,.81f,1.04f);
            float[] lengths=FingerContact.LENGTH;
            for(int f=0;f<4;f++){
                float len=lengths[f],dx=s*(f-1.5f)*.696f;
                float width=f==3?.51f:.595f;
                Piece finger=new Piece(hand.root,FINGERS[f],dx,1.47f-(f==3?.16f:0),-.24f);
                finger.box(DARK,0,.22f,0,width+.054f,.65f,.92f);
                finger.box(gloves?POCKET:SKIN,0,.42f,0,width,len*.42f,.73f);
                Piece middle=new Piece(finger.root,"middle",0,len*.433f,0);
                middle.box(gloves?POCKET:SKIN,0,len*.14f,0,width-.022f,len*.36f,.65f);
                Piece tip=new Piece(middle.root,"tip",0,len*.31f,0);
                tip.box(gloves?POCKET:SKIN,0,len*.119f,0,width-.064f,len*.296f,.57f);
                tip.box(gloves?DARK:dead?BRUISE:BLUSH,0,len*.135f,-.278f,width*.62f,.28f,.052f);
            }
            Piece thumb=new Piece(hand.root,"thumb",-s*1.26f,.22f,.04f);
            thumb.box(DARK,0,.37f,0,.83f,1.05f,1.03f);
            Piece pad=new Piece(thumb.root,"tip",0,.86f,0);
            pad.box(gloves?POCKET:SKIN,0,.36f,0,.69f,.93f,.74f);
            pad.box(gloves?DARK:dead?BRUISE:BLUSH,0,.56f,-.355f,.41f,.34f,.067f);
            if(s>0) forearm.box(WATCH,0,2.98f,-1.84f,1.32f,.44f,.18f);
            else if(dead) {
                forearm.tilt(WOUND,0,1.46f,-1.58f,1.65f,.74f,.23f,0,-.57f);
                for(int j=0;j<3;j++) {
                    sleeve.box(DARK,x+j-1,3.98f,-1.8f,.65f,1+j%2,.55f);
                    forearm.tilt(WOUND,j*.47f-.73f,1.69f-j*.24f,-1.61f,.17f,.88f+j*.24f,.15f,0,.1f);
                }
            }
            Piece leg = new Piece(root,side+"_leg",s*1.96f,12,0);
            Piece pants=new Piece(leg.root,"cargo",0,0,0);
            Piece shorts=new Piece(leg.root,"shorts",0,0,0);
            shorts.box(DARK,0,1.69f,0,3.84f,3.55f,4);
            shorts.box(POCKET,0,3.29f,0,3.88f,.45f,4.03f);
            Piece thigh=new Piece(leg.root,"thigh",0,0,0);
            thigh.box(SKIN,0,2.37f,0,3.62f,4.61f,3.77f);
            thigh.box(SKIN,0,5.19f,0,3.39f,2.45f,3.55f);
            thigh.box(SKIN,0,5.93f,-.23f,3.12f,.96f,3.38f);
            pants.box(PANTS,0,3.12f,0,4.07f,6.18f,4.09f);
            pants.tilt(RED,s*1.51f,1.73f,-2.27f,.18f,3.25f,.19f,0,-s*.04f);
            pants.tilt(DARK,-s*.39f,1.33f,-2.28f,2.75f,.33f,.22f,0,s*.33f);
            pants.tilt(POCKET,-s*.39f,1.57f,-2.32f,2.77f,.28f,.23f,0,s*.31f);
            pants.tilt(POCKET,s*.32f,.63f,-2.09f,2.18f,.37f,.14f,0,-s*.16f);
            pants.tilt(PANTS,0,3.54f,-.18f,3.91f,3.8f,4.28f,-.08f,0);
            pants.tilt(POCKET,s*1.72f,4.07f,-1.05f,2.68f,3.35f,3.59f,0,-s*.085f);
            pants.tilt(DARK,s*1.44f,5.51f,-1.06f,2.46f,.37f,3.65f,0,-s*.085f);
            pants.box(PANTS,s*1.44f,4.36f,-2.89f,.62f,1.85f,.16f);

            pants.box(DARK,s*1.61f,3.05f,-1.15f,2.59f,1.11f,3.93f);
            pants.box(STEEL,s*1.61f,3.12f,-3.11f,.71f,.68f,.13f);
            pants.box(DARK,s*2.83f,4.27f,-1.03f,.56f,2.13f,3.42f);
            pants.box(POCKET,s*2.94f,3.68f,-1.08f,.47f,.75f,3.55f);
            pants.box(GOLD,s*1.61f,3.12f,-3.17f,.45f,.44f,.17f);
            Piece calf = new Piece(leg.root,"knee",0,6,0);
            Piece lower=new Piece(calf.root,"cargo",0,0,0);
            Piece bare=new Piece(calf.root,"bare",0,0,0);
            bare.box(SKIN,0,1.27f,.07f,3.18f,3.11f,3.38f);
            bare.box(SKIN,0,3.19f,0,2.89f,1.83f,3.16f);
            Piece shoe=new Piece(calf.root,"shoe",0,0,0);
            Piece sock=new Piece(calf.root,"sock",0,0,0);
            sock.box(DARK,0,4.26f,-.29f,3.45f,3.47f,4.09f);
            sock.box(POCKET,0,5.46f,-.68f,3.49f,1.14f,4.7f);
            Piece mud=new Piece(calf.root,"mud",0,0,0);
            Piece dust=new Piece(calf.root,"dust",0,0,0);
            for(int j=0;j<4;j++){
                mud.box(MUD,s*(.35f+j*.33f),5.46f-j%2*.44f,-3.42f,.37f,.39f,.17f);
                dust.tilt(MUD,s*(.29f+j*.29f),.8f+j%2*.31f,-2.46f,.26f,.46f,.12f,0,.34f);
            }
            lower.box(PANTS,0,1.38f,0,4.13f,3.12f,4.13f);
            lower.tilt(PANTS,s*.17f,.76f,.03f,3.95f,1.46f,4.39f,-.19f,-s*.12f);
            lower.tilt(POCKET,0,1.35f,0,3.96f,1.64f,4.43f,.11f,s*.05f);
            if(dead&&s<0) {
                lower.tilt(INK,0,0f,-2.24f,2.48f,1.65f,.21f,0,-.19f);
                lower.tilt(SKIN,0,0f,-2.38f,1.91f,1.05f,.14f,0,-.19f);
            }
            lower.tilt(RED,s*1.67f,1.03f,-2.24f,.19f,1.66f,.14f,0,s*.09f);
            lower.tilt(DARK,-s*.29f,1.37f,-2.25f,3.17f,.37f,.26f,0,-s*.16f);
            lower.tilt(POCKET,-s*.29f,1.59f,-2.29f,3.12f,.29f,.35f,0,-s*.12f);
            lower.box(DARK,0,2.72f,0,3.68f,1.02f,4.01f);
            lower.tilt(DARK,s*.18f,1.94f,-.1f,3.77f,.62f,4.34f,.11f,s*.07f);
            shoe.box(WHITE,0,3.06f,-1.72f,1.87f,1.58f,1.65f);
            shoe.box(RED,0,4.22f,-.39f,3.89f,2.19f,5.05f);
            shoe.box(SOLE,0,5.58f,-.54f,4.02f,.96f,5.62f);
            shoe.box(WHITE,0,4.82f,-2.69f,3.84f,.85f,1.23f);
            shoe.box(DARK,s*1.78f,3.53f,-.04f,.49f,.77f,4.89f);
            shoe.box(WHITE,s*1.82f,4.23f,-1.42f,.42f,.5f,2.56f);
            shoe.box(DARK,0,3.87f,-2.68f,2.19f,1.71f,.6f);
            for(int i=0;i<3;i++)shoe.box(WHITE,0,3.34f+i*.43f,-3.04f,1.91f,.19f,.22f);
            if(dead) for(int i=0;i<5;i++){
                mud.box(WOUND,s*(.4f+.27f*i),4.74f+i%3*.23f,-3.34f,.19f+i%2*.17f,.21f+i%3*.12f,.13f);
            }
        }
        return LayerDefinition.create(mesh,256,256).bakeRoot();
    }

    // The vanilla robe extends below the hips. Add an outer yoke and sleeves
    // only on this rig, so standard player and survivor pivots stay untouched.
    private final ModelPart originPart=new ModelPart(java.util.List.of(),java.util.Map.of());
    private ModelPart foldedParts;
    private ModelPart tailoring(){
        if(foldedParts!=null)return foldedParts;
        MeshDefinition mesh=new MeshDefinition();
        var root=mesh.getRoot();
        Piece coat=new Piece(root,"jacket",0,0,0);
        Piece fleece=new Piece(root,"sweatshirt",0,0,0);
        Piece denim=new Piece(root,"yoke",0,0,0);
        denim.box(PANTS,0,15,0,8.83f,6.24f,6.91f);
        denim.box(INK,0,15.21f,-3.49f,.19f,5.95f,.11f);
        denim.box(DARK,0,11.76f,0,9.1f,1.05f,7.01f);
        denim.box(STEEL,0,11.79f,-3.62f,1.69f,1.13f,.35f);
        for(int s:new int[]{-1,1}){
            denim.box(POCKET,s*3.45f,15.55f,-2.28f,2.89f,3.7f,3.27f);
            denim.box(DARK,s*3.45f,14.41f,-2.4f,3.04f,1.29f,3.38f);
            denim.box(GOLD,s*3.45f,14.52f,-4.19f,.5f,.45f,.22f);
            coat.box(RED,s*6,.2f,0,4.37f,4.78f,4.4f);
            coat.box(WHITE,s*6,1.5f,0,4.44f,.78f,4.47f);
            coat.box(DARK,s*6,2.81f,0,4.51f,.74f,4.52f);
            fleece.box(TEAL,s*6,2,0,4.42f,8.55f,4.49f);
            fleece.box(MINT,s*6,.59f,0,4.53f,.46f,4.59f);
            fleece.box(PETROL,s*6,5.42f,0,4.57f,1.05f,4.63f);
            fleece.box(TEAL,s*3.19f,4,0,2.32f,4.27f,4.26f);
        }
        foldedParts=LayerDefinition.create(mesh,256,256).bakeRoot();
        return foldedParts;
    }

    // Vanilla villagers have a single folded arm assembly. Keep it unobstructed.
    void folded(ModelPart root,PoseStack stack,VertexConsumer out,int light,int uv){
        stack.pushPose();
        root.translateAndRotate(stack);
        var fit=tailoring();
        tailor.head(root.getChild("head"),stack,out,light,uv,1.12f);
        stack.pushPose();
        root.getChild("arms").translateAndRotate(stack);
        for(int s:new int[]{-1,1})tailor.draw(Tailoring.FOLDED,s,stack,out,light,uv);
        if(body.getChild("racing").visible)fit.getChild("jacket").render(stack,out,light,uv);
        if(body.getChild("hoodie").visible)fit.getChild("sweatshirt").render(stack,out,light,uv);
        stack.popPose();
        stack.pushPose();
        root.getChild("body").translateAndRotate(stack);
        tailor.draw(Tailoring.YOKE,0,stack,out,light,uv);
        if(body.getChild("belt").visible && tailor.pants==null)fit.getChild("yoke").render(stack,out,light,uv);
        stack.popPose();
        stack.pushPose();
        root.getChild("body").translateAndRotate(stack);
        stack.scale(1.47f,1.15f,1.92f);
        torso(stack,out,light,uv);
        group(body,stack,out,light,uv,"shirt","vest","racing","hoodie","grime","splashes");
        var origin=originPart;
        if(body.getChild("shirt").visible)tankFit().draw(stack,out,light,uv,-1,origin);
        if(body.getChild("racing").visible)jacketFit().draw(stack,out,light,uv,-1,origin,tailor.motion,false);
        stack.popPose();
        for(int s:new int[]{-1,1}){
            stack.pushPose();
            root.getChild(s<0?"right_leg":"left_leg").translateAndRotate(stack);
            stack.scale(1.21f,1.01f,1.24f);
            var leg=s<0?rightLeg:leftLeg;
            // The yoke covers this part of the robe.
            var knee=leg.getChild("knee");
            knee.translateAndRotate(stack);
            tailor.draw(Tailoring.CALF,s,stack,out,light,uv);
            group(knee,stack,out,light,uv,"cargo","shoe","dust","mud");
            stack.popPose();
        }
        stack.popPose();
    }

    // Reuse garment geometry on the player's own skeleton and leave their skin visible.
    void overlay(net.minecraft.client.model.HumanoidModel<?> pose,PoseStack stack,VertexConsumer out,int light,int uv){
        overlay(pose,stack,out,light,uv,false);
    }
    void overlay(net.minecraft.client.model.HumanoidModel<?> pose,PoseStack stack,VertexConsumer out,int light,int uv,boolean articulated){
        stack.pushPose();
        tailor.head(pose.head,stack,out,light,uv,.97f);
        pose.body.translateAndRotate(stack);
        stack.scale(1.38f,1.01f,1.31f);
        torso(stack,out,light,uv);
        group(body,stack,out,light,uv,"shirt","vest","racing","hoodie","belt","grime","splashes");
        var pivot=originPart;
        if(body.getChild("shirt").visible)tankFit().draw(stack,out,light,uv,-1,pivot);
        if(body.getChild("racing").visible)jacketFit().draw(stack,out,light,uv,-1,pivot,tailor.motion,false);
        stack.popPose();
        for(int s:new int[]{-1,1}){
            stack.pushPose();
            ModelPart arm=s<0?rightArm:leftArm;
            if(!articulated){
            (s<0?pose.rightArm:pose.leftArm).translateAndRotate(stack);
            stack.translate(s*.012f,0,0);
            stack.scale(1.33f,1.05f,1.26f);
            tailor.draw(Tailoring.ARM,s,stack,out,light,uv);
            group(arm,stack,out,light,uv,"racing","hoodie");
            ModelPart elbow=arm.getChild("elbow");
            elbow.translateAndRotate(stack);
            tailor.draw(Tailoring.CUFF,s,stack,out,light,uv);
            group(elbow,stack,out,light,uv,"hoodie");
            }
            stack.popPose();
            stack.pushPose();
            (s<0?pose.rightLeg:pose.leftLeg).translateAndRotate(stack);
            stack.scale(1.18f,1.008f,1.21f);
            ModelPart leg=s<0?rightLeg:leftLeg;
            tailor.draw(Tailoring.THIGH,s,stack,out,light,uv);
            group(leg,stack,out,light,uv,"cargo");
            ModelPart calf=leg.getChild("knee");
            calf.translateAndRotate(stack);
            tailor.draw(Tailoring.CALF,s,stack,out,light,uv);
            group(calf,stack,out,light,uv,"cargo","shoe","mud","dust");
            stack.popPose();
        }
    }
    private static void group(ModelPart parent,PoseStack stack,VertexConsumer out,int light,int uv,String... names){
        for(String name:names)parent.getChild(name).render(stack,out,light,uv);
    }

    void dress(net.minecraft.world.entity.LivingEntity owner,float partial){
        tailor.motion=ClothMotion.sample(owner,partial);
        wear(dev.afterfall.RoxyWardrobe.outfit(owner));
        boolean hood=body.getChild("hoodie").visible;
        tailor.select(owner,hood);
        body.getChild("hoodie").getChild("back").visible=!dev.afterfall.Garment.raised(COAT.get(owner));
        hood=tailor.covers;
        boolean shirt=!SHIRT.get(owner).isEmpty();
        body.getChild("shirt").visible=shirt&&!hood&&tailor.shirt==null;
        body.getChild("vest").visible=body.getChild("shirt").visible && !tailor.fit;
        body.getChild("base").visible=!shirt&&!hood&&!tailor.baseTop;
        body.getChild("grime").visible=shirt&&!hood&&dirty(SHIRT,owner);
        body.getChild("splashes").visible=dirty(COAT,owner);
        body.getChild("belt").visible=!Slot.PANTS.get(owner).isEmpty();
        legs(leftLeg,owner);
        legs(rightLeg,owner);
    }
    private static boolean dirty(Slot slot, net.minecraft.world.entity.LivingEntity owner){
        return dev.afterfall.Garment.dirt(slot.get(owner))>=25;
    }
    private void legs(ModelPart limb,net.minecraft.world.entity.LivingEntity owner){
        boolean cargo=!Slot.PANTS.get(owner).isEmpty(), shoes=!SHOES.get(owner).isEmpty();
        limb.getChild("cargo").visible=cargo&&tailor.pants==null;
        limb.getChild("shorts").visible=!cargo && !tailor.baseBottom || tailor.pants!=null && tailor.pants.shortLeg();
        limb.getChild("thigh").visible=!cargo || tailor.pants!=null && tailor.pants.shortLeg();
        ModelPart calf=limb.getChild("knee");
        calf.getChild("cargo").visible=cargo&&tailor.pants==null;
        calf.getChild("bare").visible=!cargo || tailor.pants!=null && tailor.pants.shortLeg();
        calf.getChild("shoe").visible=shoes&&tailor.shoes==null;
        calf.getChild("sock").visible=!shoes;
        calf.getChild("mud").visible=dirty(SHOES,owner);
        calf.getChild("dust").visible=(tailor.pants==null || !tailor.pants.shortLeg()) && dirty(Slot.PANTS,owner);
    }
    void wear(String option) {
        boolean hood="hoodie".equals(option), racing="racing".equals(option);
        body.getChild("hoodie").visible=hood;
        body.getChild("vest").visible=!hood;
        body.getChild("racing").visible=racing;
        sleeves(leftArm,hood,racing);
        sleeves(rightArm,hood,racing);
    }
    private static void sleeves(ModelPart arm,boolean hood,boolean racing){
        arm.getChild("racing").visible=racing;
        arm.getChild("hoodie").visible=hood;
        arm.getChild("elbow").getChild("hoodie").visible=hood;
    }

    private static final String[] FINGERS={"index","middle","ring","little"};

    // All local angles are rewritten on each draw, including when a renderer
    // switches from an armed mob to a relaxed one.
    static void handPose(ModelPart arm,int sign,boolean undead,boolean held,boolean alert,
                         float phase,float speed,float age,float strike){
        ModelPart hand=arm.getChild("elbow").getChild("wrist");
        float tension=held?1:undead?0:Math.clamp((speed-.28f)*1.45f,0,1);
        float swing=(float)Math.sin(phase-.48f)*speed;
        float breath=(float)Math.sin(age*.083f+sign);
        hand.xRot=held?0:undead?.28f+sign*.12f*swing+.079f*breath-.24f*strike:.025f+.068f*swing;
        hand.zRot=held?0:sign*(undead?.12f+.069f*breath:.052f);
        hand.yRot=held?0:sign*(undead?.14f*breath:.61f-.31f*tension);
        for(int i=0;i<4;i++){
            ModelPart root=hand.getChild(FINGERS[i]),mid=root.getChild("middle"),tip=mid.getChild("tip");
            float tremor=(float)Math.sin(age*.176f+i*.84f+sign*1.9f);
            float curl=undead&&!held?
                    Math.clamp(.39f+.057f*i+(alert?-.21f:0)+.12f*tremor+.073f*swing+.47f*strike,.08f,.98f):
                    net.minecraft.util.Mth.lerp(tension,.13f+.063f*i+.038f*breath,held?.91f:.76f);
            float fan=held?.007f:undead?.173f+.033f*tremor:.065f*(1-tension);
            root.zRot=-sign*(i-1.5f)*fan;
            root.xRot=curl*(undead&&!held?.57f:1.025f);
            mid.xRot=curl*1.43f;
            tip.xRot=curl*.91f;
        }
        var thumb=hand.getChild("thumb");
        thumb.xRot=.32f+.49f*tension;
        thumb.zRot=sign*((undead?.95f:.65f)-.48f*tension+.046f*breath);
        var pad=thumb.getChild("tip");
        pad.zRot=-sign*(.38f+.72f*tension);
        pad.xRot=.35f+.36f*tension;
    }

    Grip leftGrip,rightGrip;
    void toWrist(net.minecraft.world.entity.HumanoidArm side,PoseStack stack){
        super.translateToHand(side,stack);
        var elbow=getArm(side).getChild("elbow");
        elbow.translateAndRotate(stack);
        elbow.getChild("wrist").translateAndRotate(stack);
    }

    @Override public void translateToHand(net.minecraft.world.entity.HumanoidArm side,PoseStack stack){
        toWrist(side,stack);
        // Cancel the vanilla hand offset so the attachment follows the palm.
        stack.translate((side==net.minecraft.world.entity.HumanoidArm.LEFT?-1:1)/16f,-8.28f/16f,2.71f/16f);
    }

    void expression(float age,float yaw,float speed,boolean alarm){
        float blink = Math.clamp((3.5f-Math.abs(age%97-48))/2.15f,0f,1f);
        ModelPart eyes=head.getChild("eyes");
        float shut=turned?.16f*blink:blink;
        eyes.yScale=1-.96f*shut;
        head.getChild("closed").visible=shut>.85f;
        eyes.visible=shut<=.85f;
        eyes.y=-3.16f+.29f*shut;
        eyes.getChild("gaze").x=turned?0:Math.clamp(-yaw*.009f+.1f*(float)Math.sin(age*.065f),-.31f,.31f);
        head.getChild("brows").y=alarm?-.21f:.043f*(float)Math.sin(age*.084f);
        ModelPart mouth=head.getChild("mouth");
        boolean open=turned || alarm || speed>.43f;
        mouth.visible=open;
        head.getChild("smile").visible=!open;
        mouth.yScale=turned?(alarm?1.02f:.71f)+.18f*(float)Math.sin(age*.18f)
                :(alarm?.84f:.47f)+.17f*(float)Math.sin(age*.39f);
    }

    @Override public void setupAnim(T mob,float stride,float speed,float age,float yaw,float pitch) {
        boolean alert=mob instanceof Mob hostile && hostile.isAggressive();
        boolean wearer=mob instanceof net.minecraft.world.entity.player.Player;
        body.zRot=body.xRot=body.yRot=0;
        leftLeg.yScale=rightLeg.yScale=1;
        head.z=body.z=leftArm.z=rightArm.z=0;
        super.setupAnim(mob,stride,speed,age,yaw,pitch);
        head.xScale=head.zScale=1.083f;
        head.yScale=1.041f;
        leftLeg.yScale=rightLeg.yScale=1+LEG_EXTRA/12;
        float idle = Math.max(0,1-speed*3);
        if (attackTime>0 || crouching || riding || mob.isUsingItem() || !mob.getMainHandItem().isEmpty() || !mob.getOffhandItem().isEmpty()) idle=0;
        ModelPart elbow=rightArm.getChild("elbow"), reach=leftArm.getChild("elbow");
        elbow.zRot=elbow.xRot=reach.zRot=reach.xRot=0;
        rightLeg.zRot=.195f*idle;
        rightLeg.getChild("knee").zRot=-rightLeg.zRot;
        leftLeg.getChild("knee").zRot=.071f*idle;
        leftLeg.zRot=-.071f*idle;
        rightLeg.xRot-=.12f*idle;
        leftLeg.xRot+=.07f*idle;
        rightLeg.getChild("knee").xRot=.14f*idle+Math.max(0,-rightLeg.xRot)*.28f*speed;
        leftLeg.getChild("knee").xRot=-.07f*idle+Math.max(0,-leftLeg.xRot)*.28f*speed;
        head.zRot=-.052f;
        dress(mob,age-mob.tickCount);
        head.getChild("looseHair").visible=!dev.afterfall.Garment.raised(COAT.get(mob));
        tailPitch=.025f+speed*(.12f+.09f*(float)Math.sin(stride*1.29f-.6f))-.73f*head.xRot;
        tailRoll=(float)Math.sin(stride*.64f-1.06f)*speed*.28f+.023f*(float)Math.sin(age*.13f)+
                (tailor.motion==null?0:tailor.motion.nape(.94f)*.17f);
        alley=wearer || tailor.coat==dev.afterfall.Style.ALLEY || tailor.shirt==dev.afterfall.Style.ALLEY;
        head.getChild("looseHair").getChild("stripe").visible=!alley;
        var eyes=head.getChild("eyes").getChild("gaze");
        eyes.getChild("teal").visible=turned || !alley;
        eyes.getChild("slate").visible=!turned && alley;
        expression(age+(mob.getId()%97)*7,yaw,speed,mob.hurtTime>0 || alert);
        if(!turned){
            rightArm.zRot+=.08f+.25f*idle;
            rightArm.xRot+=.09f*idle;
            elbow.zRot=-.92f*idle;
            elbow.xRot=-.43f*idle;
            reach.xRot=-.25f*idle;
            head.yRot+=.10f*idle;
            leftArm.zRot-=.18f;
            leftArm.xRot+=.11f*idle;
        }
        // Reset all pivot offsets. A renderer serves many different people each frame.
        body.z=body.y=head.z=head.y=rightArm.z=leftArm.z=0;
        leftArm.y=rightArm.y=2;
        leftLeg.y=rightLeg.y=12;
        rightLeg.z=leftLeg.z=0;
        if(!turned)SurvivorMotion.apply(this,mob,stride,speed,age,idle);
        boolean leftFree=UndeadGait.free(mob,net.minecraft.world.entity.HumanoidArm.LEFT);
        boolean rightFree=UndeadGait.free(mob,net.minecraft.world.entity.HumanoidArm.RIGHT);
        if(turned && mob instanceof net.minecraft.world.entity.monster.Zombie zombie && UndeadGait.active(zombie)){
            AnimationUtils.animateZombieArms(leftArm,rightArm,alert,attackTime,age);
            UndeadGait.pose(this,stride,speed,age+mob.getId()%23,UndeadGait.reach(zombie,age-mob.tickCount),attackTime,true,leftFree,rightFree);
        }
        float strike=turned?UndeadGait.lunge(attackTime):(float)Math.sin(Math.PI*attackTime);
        handPose(leftArm,1,turned,!leftFree,alert,stride*.6662f,speed,age,strike);
        handPose(rightArm,-1,turned,!rightFree,alert,stride*.6662f,speed,age,strike);
        grips(mob,stride,speed,age,strike,age-mob.tickCount,false);
    }
    void renderPlayerArm(net.minecraft.client.player.AbstractClientPlayer player,net.minecraft.world.entity.HumanoidArm side,
                         PoseStack stack,net.minecraft.client.renderer.MultiBufferSource buffers,int light,int uv){
        var arm=getArm(side);
        int s=side==net.minecraft.world.entity.HumanoidArm.RIGHT?-1:1;
        boolean gloves=RoxyClient.useAvatar(player)||RoxyClient.gloves(player);
        if(!gloves)SkinArms.draw(player,arm,s,stack,buffers,light,uv);
        var out=buffers.getBuffer(net.minecraft.client.renderer.RenderType.entityCutoutNoCull(RoxyClient.ClothingLayer.ATLAS));
        if(gloves)arm.render(stack,out,light,uv);
        stack.pushPose();
        arm.translateAndRotate(stack);
        if(!gloves)group(arm,stack,out,light,uv,"hoodie","racing");
        tailor.draw(Tailoring.ARM,s,stack,out,light,uv);
        var elbow=arm.getChild("elbow");
        elbow.translateAndRotate(stack);
        if(!gloves)group(elbow,stack,out,light,uv,"hoodie");
        tailor.draw(Tailoring.CUFF,s,stack,out,light,uv);
        stack.popPose();
    }

    void playerArms(net.minecraft.client.model.PlayerModel<?> player,net.minecraft.world.entity.LivingEntity owner,
                    float stride,float speed,float age,float partial){
        float run=owner.isSprinting()?1:0;
        for(int sign:new int[]{-1,1}){
            var arm=sign<0?rightArm:leftArm;
            arm.copyFrom(sign<0?player.rightArm:player.leftArm);
            var elbow=arm.getChild("elbow");
            float cycle=(float)Math.cos(.6662f*stride)*sign;
            float move=Math.clamp(speed*2,0,1);
            float idle=.035f*(float)Math.sin(age*.09f);
            arm.xRot+=.12f+idle+.21f*move*run;
            arm.zRot-=sign*(.09f+.05f*move);
            elbow.xRot=-.19f-move*(.21f+run*.63f-.16f*cycle);
            elbow.zRot=0;
            var held=Grip.stack(owner,sign<0?net.minecraft.world.entity.HumanoidArm.RIGHT:net.minecraft.world.entity.HumanoidArm.LEFT);
            handPose(arm,sign,false,!held.isEmpty(),false,stride*.6662f,speed,age,0);
        }
        grips(owner,stride,speed,age,(float)Math.sin(Math.PI*owner.getAttackAnim(partial)),partial,true);
    }
    private void grips(net.minecraft.world.entity.LivingEntity owner,float stride,float speed,float age,
                       float strike,float partial,boolean player){
        leftGrip=Grip.select(owner,net.minecraft.world.entity.HumanoidArm.LEFT);
        rightGrip=Grip.select(owner,net.minecraft.world.entity.HumanoidArm.RIGHT);
        if(leftGrip!=null)leftGrip.pose(leftArm,1,speed,stride,turned?strike:0,turned);
        if(rightGrip!=null)rightGrip.pose(rightArm,-1,speed,stride,turned?strike:0,turned);
        if(!turned && owner.isUsingItem() && owner.getUseItem().getItem() instanceof net.minecraft.world.item.BowItem){
            boolean left=(owner.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT)
                    !=(owner.getUsedItemHand()==net.minecraft.world.InteractionHand.OFF_HAND);
            body.yRot+=left?.18f:-.18f;
            head.z+=.51f;
        }
        if(leftGrip!=null)leftGrip.weapon(owner,leftArm,rightArm,1,rightGrip==null,age);
        if(rightGrip!=null)rightGrip.weapon(owner,rightArm,leftArm,-1,leftGrip==null,age);
        float swing=owner.getAttackAnim(partial);
        if(!turned && swing>0 && !owner.isUsingItem()){
            boolean left=(owner.getMainArm()==net.minecraft.world.entity.HumanoidArm.LEFT) !=
                    (owner.swingingArm==net.minecraft.world.InteractionHand.OFF_HAND);
            SurvivorMotion.strike(left?leftArm:rightArm,left?1:-1,swing);
        }
        WorldContact world=WorldContact.around(owner,partial,player);
        if(world!=null){
            if(!player)world.brace(this);
            if(turned){
                float push=WorldContact.proximity(world.forwardLimit(0,1.5f,13)/16,.71f);
                float cycle=age*.145f;
                float recoil=push*net.minecraft.util.Mth.sin(attackTime*net.minecraft.util.Mth.PI);
                float rock=push*(.36f+.33f*net.minecraft.util.Mth.sin(cycle))+.49f*recoil;
                head.z+=rock; body.z+=rock*.64f;
                head.yRot+=.15f*recoil;
                head.zRot+=.066f*push*net.minecraft.util.Mth.sin(cycle+.7f);
                body.xRot-=rock*.05f;
                leftArm.z+=rock*.63f;
                rightArm.z+=rock*.71f;
                if(leftGrip==null)world.plant(leftArm,1,push*(-.71f+1.06f*net.minecraft.util.Mth.sin(cycle)-.65f*strike),false);
                if(rightGrip==null)world.plant(rightArm,-1,push*(.84f+1.31f*net.minecraft.util.Mth.sin(cycle+2.91f)-1.62f*strike),false);
            }else if(owner instanceof net.minecraft.world.entity.player.Player && leftGrip==null && rightGrip==null && strike<.01f){
                world.plant(leftArm,1,.69f,true);
                world.plant(rightArm,-1,-.48f,true);
            }
            world.fit(leftArm,leftGrip,1);
            world.fit(rightArm,rightGrip,-1);
        }
    }
}
