package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Vector3f;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;

/** Local model units, 16 per block. Both appearances share the vanilla humanoid pivots. */
final class RoxyModel<T extends net.minecraft.world.entity.LivingEntity> extends HumanoidModel<T> {
    // Preserve the original height and shoe contact plane with a longer stride.
    static final float LEG_EXTRA=4.86f, SCALE=34f/(34f+LEG_EXTRA);
    private final boolean turned;
    private boolean fit;
    private SurvivorLook look;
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
        for(var arm:new ModelPart[]{leftArm,rightArm})
            blockHand(arm.getChild("elbow").getChild("wrist"),!turned);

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
        // A tapered four-sided strand through a list of knots: x,y,z,width,depth.
        void lock(int color,Vector3f across,float[]... knots){
            Vector3f[] prev=null,first=null;
            Vector3f last=null;
            for(int i=0;i<knots.length;i++){
                float[] a=knots[Math.max(0,i-1)],b=knots[Math.min(knots.length-1,i+1)],k=knots[i];
                var along=new Vector3f(b[0]-a[0],b[1]-a[1],b[2]-a[2]).normalize();
                var wide=new Vector3f(across).sub(new Vector3f(along).mul(along.dot(across))).normalize();
                var deep=new Vector3f(along).cross(wide).normalize();
                var centre=new Vector3f(k[0],k[1],k[2]);
                var ring=new Vector3f[4];
                for(int j=0;j<4;j++)
                    ring[j]=new Vector3f(centre).add(new Vector3f(wide).mul((j==0||j==3?-.5f:.5f)*k[3])).add(new Vector3f(deep).mul((j<2?-.5f:.5f)*k[4]));
                if(prev!=null)for(int j=0;j<4;j++)
                    outward(color,new Vector3f(centre).lerp(last,.5f),prev[j],prev[(j+1)%4],ring[(j+1)%4],ring[j]);
                else first=ring;
                prev=ring;last=centre;
            }
            outward(color,new Vector3f(knots[1][0],knots[1][1],knots[1][2]),first);
            var before=knots[knots.length-2];
            outward(color,new Vector3f(before[0],before[1],before[2]),prev);
        }
        private void outward(int color,Vector3f inside,Vector3f... q){
            var n=new Vector3f(q[2]).sub(q[0]).cross(new Vector3f(q[3]).sub(q[1]));
            if(n.length()<1e-6f)return;
            var middle=new Vector3f(q[0]).lerp(q[2],.5f).sub(inside);
            if(n.normalize().dot(middle)>=0)panels.add(new Panel(color,q,n,null));
            else panels.add(new Panel(color,new Vector3f[]{q[3],q[2],q[1],q[0]},n.mul(-1),null));
        }
        void draw(PoseStack stack,VertexConsumer out,int light,int overlay,int tint,Sculpt.Deform deform){
            var pose=stack.last();
            var v=new Vector3f();
            for(Panel p:panels){
                var n=p.normal;
                float face=.93f-.12f*n.y-.05f*n.x;
                for(int i=0;i<4;i++){
                    v.set(p.corners[i]);
                    // Ends catch the light, roots sit in shade.
                    int shade=Math.clamp((int)(255*Math.min(1,face+.05f*(float)Math.cos(v.y*1.1f+v.x))),0,255);
                    if(deform!=null)deform.apply(v);
                    out.addVertex(pose,v.x/16,v.y/16,v.z/16).setColor(net.minecraft.util.FastColor.ARGB32.multiply(tint,0xff000000|shade*0x010101))
                            .setUv((p.color%4*64+1+(i>1?4:0))/256f,(p.color/4*32+1+(i==1||i==2?5:0))/256f)
                            .setOverlay(overlay).setLight(light).setNormal(pose,n.x,n.y,n.z);
                }
            }
        }
        void draw(PoseStack stack,VertexConsumer out,int light,int overlay,int tint,ModelPart parent){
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
                    out.addVertex(pose,x/16,y/16,z/16).setColor(net.minecraft.util.FastColor.ARGB32.multiply(tint,0xff000000|shade*0x010101)).setUv(u,texV)
                            .setOverlay(overlay).setLight(light).setNormal(pose,n.x,n.y,n.z);
                }
            }
            stack.popPose();
        }
    }
    final ModelPart[] feet={new ModelPart(java.util.List.of(),java.util.Map.of()),new ModelPart(java.util.List.of(),java.util.Map.of())};
    private final Surface figure=new Surface();
    private final Surface jacket=new Surface(), tank=new Surface(), rightCargo=new Surface(), leftCargo=new Surface();
    private final Surface straightTank=new Surface(),fittedHood=new Surface(),fittedBase=new Surface(),fittedJacket=new Surface();
    private Surface tankFit(){return fit?tank:straightTank;}
    private Surface jacketFit(){return fit?fittedJacket:jacket;}
    static float profile(float x,float y,boolean fitted){
        if(!fitted)return 0;
        float a=Math.abs(x);
        float t=(y-4.11f)/(y<4.11f?3.32f:2.37f);
        float falloff=Math.max(0,1-t*t);
        float side=Math.clamp((3.24f-a)/1.88f,0f,1f);
        float arc=a<1.36f?.77f+.23f*(float)Math.sin(a*1.155f):side*(1.54f-.54f*side);
        return 1.43f*falloff*falloff*arc;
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
        // The knit follows the chest, hanging a little looser below the bust.
        float[] heights={.91f,1.32f,1.93f,2.54f,3.1f,3.61f,4.06f,4.41f,4.83f,5.22f,5.59f,6.13f,6.64f,7,7.25f,7.48f,7.92f,8.28f,8.53f};
        float[] lateral={-3.22f,-3.07f,-2.78f,-2.36f,-1.89f,-1.38f,-.84f,-.42f,0,.42f,.84f,1.38f,1.89f,2.36f,2.78f,3.07f,3.22f};
        Vector3f[][] knit=new Vector3f[lateral.length][heights.length];
        for(int i=0;i<lateral.length;i++)for(int j=0;j<heights.length;j++){
            float x=lateral[i], y=heights[j], a=Math.abs(x);
            float waist=1-.041f*(float)Math.exp(-Math.pow((y-6.91f)/1.66f,2));
            float crease=(float)Math.exp(-Math.pow((y-7.49f+.12f*x)/.23f,2))*.085f;
            float relief=profile(x,y,true);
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
                float z=-2.19f-profile(x,y,true);
                float y2=y+.2f,x2=x-s*.135f,z2=-2.19f-profile(x2,y2,true);
                tank.loft(j%2==0?STEEL:POCKET,new Ring(y,x,z,.098f,.11f),new Ring(y2,x2,z2,.096f,.11f));
            }
            tank.loft(DARK,new Ring(2.81f,0,-2.91f,.72f,.22f),new Ring(3.94f,.08f,-3.42f,.79f,.24f));
            tank.loft(STEEL,new Ring(3.03f,.01f,-3.17f,.45f,.08f),new Ring(3.68f,.05f,-3.45f,.46f,.08f));
        }
    }

    @Override public void renderToBuffer(PoseStack stack,VertexConsumer out,int light,int overlay,int tint){
        // Legs are drawn segment by segment below. Scaling a bent chain as one part would shear the shin.
        leftLeg.visible=rightLeg.visible=false;
        super.renderToBuffer(stack,out,light,overlay,tint);
        leftLeg.visible=rightLeg.visible=true;
        figure.draw(stack,out,light,overlay,tint,body);
        Sculpt.hair(stack,out,light,overlay,head,!head.getChild("looseHair").visible,turned?0xffd6cfc6:-1,look);
        if(body.getChild("shirt").visible) tankFit().draw(stack,out,light,overlay,tint,body);
        if(body.getChild("racing").visible) jacketFit().draw(stack,out,light,overlay,tint,body);
        if(fit && body.getChild("hoodie").visible)fittedHood.draw(stack,out,light,overlay,tint,body);
        for(int side : new int[]{-1,1}) leg(side,stack,out,light,overlay,tint);
    }
    private static final float LEG=1+LEG_EXTRA/12, ANKLE=4.1f, THIGH=6*LEG, SHIN=ANKLE*LEG;
    private void leg(int s,PoseStack stack,VertexConsumer out,int light,int uv,int tint){
        var leg=s<0?rightLeg:leftLeg;
        var knee=leg.getChild("knee");
        var foot=feet[s<0?0:1];
        boolean cargo=body.getChild("belt").visible;
        stack.pushPose();
        stack.translate(leg.x/16,leg.y/16,leg.z/16);
        stack.mulPose(new org.joml.Quaternionf().rotationZYX(leg.zRot,leg.yRot,leg.xRot));
        stack.pushPose();
        stack.scale(1,LEG,1);
        group(leg,stack,out,light,uv,"cargo","shorts","thigh");
        if(cargo)(s<0?rightCargo:leftCargo).draw(stack,out,light,uv,tint,originPart);
        stack.popPose();
        stack.translate(0,THIGH/16,0);
        stack.mulPose(new org.joml.Quaternionf().rotationZYX(knee.zRot,knee.yRot,knee.xRot));
        stack.pushPose();
        stack.scale(1,LEG,1);
        group(knee,stack,out,light,uv,"cargo","bare","dust");
        stack.popPose();
        stack.translate(0,SHIN/16,0);
        stack.mulPose(new org.joml.Quaternionf().rotationZYX(foot.zRot,foot.yRot,foot.xRot));
        stack.scale(1,LEG,1);
        stack.translate(0,-ANKLE/16,0);
        group(knee,stack,out,light,uv,"shoe","sock","mud");
        stack.popPose();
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
        new Piece(looseHair.root,"back",0,0,0).box(HAIR,0,-4.1f,3.22f,7.9f,7.2f,2);
        Piece eyes = new Piece(head.root,"eyes",0,-3.16f,0);
        Piece closed=new Piece(head.root,"closed",0,0,0);
        Piece gaze=new Piece(eyes.root,"gaze",0,0,0);
        Piece irisBase=new Piece(gaze.root,"teal",0,0,0);
        Piece irisSlate=new Piece(gaze.root,"slate",0,0,0);
        Piece brows=new Piece(head.root,"brows",0,0,0);
        for(int s : new int[]{-1,1}) {
            // Ears sit in the gap between the cheek lock and the tied-back sides.
            looseHair.box(SKIN,s*4.02f,-3.05f,-.95f,.72f,2.15f,1.42f);
            looseHair.box(dead?BRUISE:SHADE,s*4.36f,-3.15f,-1.02f,.12f,1.25f,.72f);
            head.tilt(dead?BRUISE:SHADE,s*3.62f,-2.2f,-3.71f,.28f,3.2f,.041f,0,-s*.05f);
            if(dead) {
                head.tilt(FRECKLE,s*1.9f,-2.89f,-3.72f,2.46f,1.67f,.11f,0,s*.045f);
                head.tilt(FRECKLE,s*2.58f,-4.84f,-3.79f,.11f,1.74f,.1f,0,-s*.2f);
                head.tilt(FRECKLE,s*2.23f,-4.88f,-3.78f,.11f,.87f,.14f,0,s*.66f);
            }
            closed.tilt(INK,s*1.88f,-2.62f,-3.83f,2.2f,.24f,.18f,0,-s*.05f);
            closed.tilt(INK,s*2.98f,-2.79f,-3.85f,.5f,.22f,.18f,0,-s*.32f);
            eyes.box(dead?FRECKLE:EYE,s*1.86f,.26f,-3.76f,2.22f,1.62f,.12f);
            eyes.box(dead?BRUISE:SHADE,s*1.86f,-.42f,-3.80f,2.2f,.26f,.12f);
            if(!dead){
                irisSlate.box(STEEL,s*1.70f,.27f,-3.846f,1.16f,1.56f,.12f);
                irisSlate.box(POCKET,s*1.70f,-.18f,-3.91f,1.13f,.64f,.08f);
                irisSlate.box(HEM,s*1.70f,.83f,-3.928f,.74f,.24f,.077f);
            }
            irisBase.box(IRIS,s*1.70f,.27f,-3.846f,dead?1.34f:1.16f,1.56f,.12f);
            if(!dead) {
                irisBase.box(DEEP,s*1.70f,-.18f,-3.91f,1.13f,.62f,.08f);
                irisBase.box(WATCH,s*1.70f,.8f,-3.918f,.76f,.22f,.06f);
                gaze.box(INK,s*1.70f,.18f,-3.982f,.42f,.86f,.081f);
                gaze.box(WHITE,s*1.70f+.34f,-.12f,-4.052f,.26f,.28f,.058f);
            }
            eyes.tilt(INK,s*1.92f,-.58f,-4.014f,2.44f,.36f,.21f,0,s*.05f);
            Piece brow=new Piece(brows.root,s<0?"right":"left",s*1.9f,-4.42f,-3.82f);
            brow.tilt(INK,0,0,0,1.95f,.27f,.16f,0,s*.05f);
            if(dead)head.tilt(BRUISE,s*2.19f,-1.96f,-3.748f,1.53f,.32f,.046f,0,-s*.08f);

            head.tilt(dead?BRUISE:SHADE,s*1.95f,-1.98f,-3.735f,1.5f,.075f,.095f,0,-s*.041f);
            eyes.tilt(INK,s*2.93f,-.2f,-3.86f,.22f,.72f,.23f,0,s*.12f);
            eyes.tilt(INK,s*3.12f,-.66f,-3.89f,.5f,.24f,.23f,0,-s*.36f);
            looseHair.box(WHITE,s*4.4f,-2.15f,-1.0f,.2f,.26f,.26f);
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
        var stripe=new Piece(looseHair.root,"stripe",0,0,0);
        stripe.tilt(ORANGE,-1.24f,-9.72f,-1.4f,1.2f,.5f,3.6f,.05f,0);
        // The square dressing on her left cheek.
        Piece dressing=new Piece(head.root,"dressing",0,0,0);
        dressing.tilt(dead?BRUISE:SHADE,2.75f,-1.02f,-3.76f,1.22f,.82f,.12f,0,.06f);
        dressing.tilt(dead?WOUND:HEM,2.75f,-1.02f,-3.83f,.5f,.5f,.1f,0,.06f);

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
        // Keep the armhole covered when a two-handed reach brings the sleeve forward.
        for(int s:new int[]{-1,1}){
            coat.tilt(RED,s*3.66f,1.35f,0,2.61f,3.03f,3.59f,0,s*.07f);
            hood.tilt(TEAL,s*3.66f,1.35f,0,2.61f,3.03f,3.59f,0,s*.07f);
        }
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
            forearm.box(DARK,0,2.62f,0,2.96f,1.02f,3.32f);
            Piece hand=new Piece(forearm.root,"wrist",0,3.24f,0);
            int palm=gloves?DARK:SKIN;
            hand.box(palm,0,.77f,0,2.77f,1.69f,1.61f);
            if(gloves)hand.box(POCKET,0,.43f,-.82f,2.64f,.43f,.19f);
            hand.box(palm,0,1.23f,.46f,2.63f,.81f,1.04f);
            new Piece(hand.root,"mitten",0,0,0).box(palm,0,1.55f,.35f,2.85f,2.64f,2.35f);
            float[] lengths=new float[]{1.73f,1.93f,1.79f,1.39f};
            for(int f=0;f<4;f++){
                float len=lengths[f],dx=s*(f-1.5f)*.696f;
                float width=f==3?.51f:.595f;
                Piece finger=new Piece(hand.root,FINGERS[f],dx,1.47f-(f==3?.16f:0),-.24f);
                finger.box(palm,0,.22f,0,width+.054f,.65f,.92f);
                finger.box(gloves?POCKET:SKIN,0,.42f,0,width,len*.42f,.73f);
                Piece middle=new Piece(finger.root,"middle",0,len*.433f,0);
                middle.box(gloves?POCKET:SKIN,0,len*.14f,0,width-.022f,len*.36f,.65f);
                Piece tip=new Piece(middle.root,"tip",0,len*.31f,0);
                tip.box(gloves?POCKET:SKIN,0,len*.119f,0,width-.064f,len*.296f,.57f);
                tip.box(gloves?DARK:dead?BRUISE:BLUSH,0,len*.135f,-.278f,width*.62f,.28f,.052f);
            }
            Piece thumb=new Piece(hand.root,"thumb",-s*1.26f,.22f,.04f);
            thumb.box(palm,0,.37f,0,.83f,1.05f,1.03f);
            Piece pad=new Piece(thumb.root,"tip",0,.86f,0);
            pad.box(gloves?POCKET:SKIN,0,.36f,0,.69f,.93f,.74f);
            pad.box(gloves?DARK:dead?BRUISE:BLUSH,0,.56f,-.355f,.41f,.34f,.067f);
            if(s>0)new Piece(forearm.root,"watch",0,0,0).box(WATCH,0,2.62f,-1.72f,1.32f,.44f,.18f);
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
    private final ModelPart originPart=new ModelPart(java.util.List.of(),java.util.Map.of());
    private static void group(ModelPart parent,PoseStack stack,VertexConsumer out,int light,int uv,String... names){
        for(String name:names)parent.getChild(name).render(stack,out,light,uv);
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
    static void blockHand(ModelPart hand,boolean block){
        hand.getChild("mitten").visible=block;
        for(int j=0;j<2;j++)hand.getChild("detail"+j).visible=!block;
        if(hand.hasChild("detail2"))hand.getChild("detail2").visible=!block;
        for(String id:new String[]{"index","middle","ring","little","thumb"})hand.getChild(id).visible=!block;
    }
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
        expression(age,yaw,speed,alarm,0,0,0,false);
    }
    /** strain: effort of a sprint or swing. pain: a fresh hit. tired: hunger or low health. */
    void expression(float age,float yaw,float speed,boolean alarm,float strain,float pain,float tired,boolean chewing){
        // Irregular blinks, with an occasional double.
        float cycle=age%97,second=age%291;
        float blink=Math.max(Math.clamp((3.5f-Math.abs(cycle-48))/2.15f,0f,1f),
                second>97 && second<194?Math.clamp((3.1f-Math.abs(cycle-56))/2.1f,0f,1f):0);
        ModelPart eyes=head.getChild("eyes");
        float squint=Math.clamp(.30f*strain+.75f*pain+.30f*tired+(chewing?.12f:0),0,.8f);
        float shut=turned?.16f*blink:Math.max(blink,squint);
        eyes.yScale=1-.96f*shut;
        head.getChild("closed").visible=shut>.85f;
        eyes.visible=shut<=.85f;
        eyes.y=-3.16f+.42f*shut;
        var gaze=eyes.getChild("gaze");
        gaze.x=turned?0:Math.clamp(-yaw*.009f+.1f*(float)Math.sin(age*.065f),-.31f,.31f);
        gaze.y=0;
        ModelPart brows=head.getChild("brows");
        float anger=turned?.10f:Math.clamp((alarm?.24f:0)+.20f*strain-.14f*tired,-.2f,.34f);
        brows.y=(alarm?.10f:0)+.24f*strain+.20f*pain+.05f*(float)Math.sin(age*.084f)-.12f*tired-.14f*blink*0;
        for(int s:new int[]{-1,1}){
            var brow=brows.getChild(s<0?"right":"left");
            // Inner ends drop with effort and lift with fatigue.
            brow.zRot=s*(-.02f)-s*(anger-.18f*pain);
            if(look!=null){
                brow.zRot+=s*switch(look){case MARA,COLE -> -.12f;case NICO,SAGE -> .08f;default -> .01f;};
            }
            brow.yScale=look!=null && !look.fitted?1.37f:1;
            brow.y=-4.42f+(s>0?-.10f:0);
        }
        ModelPart mouth=head.getChild("mouth");
        boolean open=turned || alarm || speed>.43f || strain>.45f || pain>.25f || chewing;
        mouth.visible=open;
        head.getChild("smile").visible=!open;
        mouth.xScale=chewing?.62f:1-.22f*pain;
        mouth.yScale=turned?(alarm?1.02f:.71f)+.18f*(float)Math.sin(age*.18f)
                :chewing?.30f+.26f*Math.abs((float)Math.sin(age*.66f))
                :(alarm?.84f:.47f)+.3f*pain+.17f*(float)Math.sin(age*.39f);
    }
    @Override public void setupAnim(T mob,float stride,float speed,float age,float yaw,float pitch) {
        for (var part : new ModelPart[]{head,body,leftArm,rightArm,leftLeg,rightLeg}) part.resetPose();
        for (var arm:new ModelPart[]{leftArm,rightArm}) {
            arm.getChild("elbow").resetPose();
            arm.getChild("elbow").getChild("wrist").resetPose();
        }
        for (var leg:new ModelPart[]{leftLeg,rightLeg}) leg.getChild("knee").resetPose();
        super.setupAnim(mob,stride,speed,age,yaw,pitch);
        head.xScale=head.zScale=1.083f;
        head.yScale=1.041f;
        look=SurvivorLook.of(mob);
        fit=look==null || look.fitted;
        boolean hood=look==SurvivorLook.SAGE || look==SurvivorLook.NICO;
        wear(hood?"hoodie":"racing");
        body.getChild("vest").visible=!hood&&!fit;
        body.getChild("shirt").visible=!hood;
        for(String child:new String[]{"base","grime","splashes"}) body.getChild(child).visible=false;
        head.getChild("looseHair").getChild("back").visible=look==null;
        head.getChild("dressing").visible=look==null;
        head.getChild("looseHair").getChild("stripe").visible=look==null;
        head.getChild("eyes").getChild("gaze").getChild("slate").visible=false;
        for(var leg:new ModelPart[]{leftLeg,rightLeg}) {
            leg.getChild("thigh").visible=leg.getChild("shorts").visible=false;
            var knee=leg.getChild("knee");
            for(String child:new String[]{"bare","sock","mud","dust"}) knee.getChild(child).visible=false;
            knee.xRot=Math.max(0,leg.xRot)*.43f;
        }
        leftArm.getChild("elbow").xRot=mob.getOffhandItem().isEmpty()?-.14f:-.62f;
        rightArm.getChild("elbow").xRot=mob.getMainHandItem().isEmpty()?-.14f:-.62f;
        expression(age+(mob.getId()%97)*7,yaw,speed,mob.hurtTime>0,speed*.5f,mob.hurtTime*.09f,
                mob.getHealth()<mob.getMaxHealth()*.4f?.7f:0,mob.isUsingItem());
        if (mob instanceof Survivor survivor && AfterfallRagdoll.gripped(survivor)!=null) AfterfallRagdoll.brace(this,true);
        if (FieldRescue.down(mob)) {
            float breath=.035f*(float)Math.sin(age*.18f);
            body.setRotation(0,0,0);
            head.setRotation(.10f+breath,-.19f,.09f);
            leftArm.setRotation(.12f,0,-.24f);
            rightArm.setRotation(.25f,0,.31f);
            leftArm.getChild("elbow").xRot=-.23f;
            rightArm.getChild("elbow").xRot=-.40f;
            leftLeg.setRotation(.10f,0,-.12f);
            rightLeg.setRotation(.04f,0,.09f);
            leftLeg.getChild("knee").xRot=.04f;
            rightLeg.getChild("knee").xRot=.04f;
        }
    }
}
