package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.*;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** The crown opens in two whorls. A ring of stamens pulls away from the spore vent. */
final class BloomRenderer extends MobRenderer<Bloom,BloomRenderer.Model> {
    private static final ResourceLocation SKIN=ResourceLocation.withDefaultNamespace("textures/block/calcite.png");
    BloomRenderer(EntityRendererProvider.Context ctx) { super(ctx,new Model(),.72F); }
    @Override public ResourceLocation getTextureLocation(Bloom plant) { return SKIN; }

    static final class Model extends EntityModel<Bloom> {
        private static final int BARK=0x382435, WINE=0x711834, CRIMSON=0xaf2139, CORAL=0xec5039,
                EDGE=0xff9761, BONE=0xffdf9b, MOUTH=0x210f22, STEM=0x485031,
                OLIVE=0x808044, MOSS=0xb8af55, ROOT=0x353329, GILL=0xcd6535;
        private final ModelPart cube;
        private float time,open,breath,wind,burst,wilt;
        Model() {
            var mesh=new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("unit",CubeListBuilder.create().texOffs(0,0)
                    .addBox(-.5F,-.5F,-.5F,1,1,1),PartPose.ZERO);
            cube=LayerDefinition.create(mesh,4,4).bakeRoot().getChild("unit");
        }
        @Override public void setupAnim(Bloom b,float swing,float amount,float age,float yaw,float pitch) {
            time=age;
            int t=b.elapsed();
            float clock=t+age-b.tickCount;
            float phase=t<0?0:Mth.clamp(Math.min(clock/Bloom.WARNING,(Bloom.END+19-clock)/19F),0,1);
            open=phase*phase*(3-2*phase);
            burst=t>=Bloom.WARNING && t<Bloom.END?Mth.sin((clock-Bloom.WARNING)*Mth.PI/20):0;
            breath=Mth.sin(age*.097F+open*.7F);
            wind=Mth.sin(age*.047F);
            wilt=1-b.getHealth()/b.getMaxHealth();
        }
        @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int light,int overlay,int tint) {
            var d=new CreatureMesh(cube,pose,out,light,overlay,tint);
            root(d);
            Vec3 neck=new Vec3(.88*wind,-4-.63*breath+2.3*wilt,1+.58*burst);
            d.link(BARK,new Vec3(0,12,1.39),neck,7.2,6.5);
            d.link(STEM,new Vec3(-1,12,-.18),neck.add(-1,0,-1.6),3.6,3.3);
            for(int s:new int[]{-1,1}) {
                d.line(OLIVE,s*2.6,14,0,s*3+neck.x,-2,1,1.26);
                for(int i=0;i<4;i++) {
                    double y=7+i*2.36;
                    d.line(GILL,s*3.35,y-1.76,1,s*4.45,y,-1.96,1.27);
                    d.line(BONE,s*4.45,y,-1.96,s*.89,y+.98,-3.66,1.07);
                }
            }
            stalk(d,1,11.1,2.31,-1.8,2.96);
            stalk(d,-1,9,6.47,-4,2.37);
            stalk(d,-1,7.8,-.37,4.53,2.15);
            d.begin(neck,-.14F+wilt*.32F+.05F*breath,.072F*wind,.062F*wind);
            d.box(ROOT,0,0,1.07,12.4,12.4,7.67);
            d.box(STEM,0,-.68,3.74,9.3,10,5.78);
            for (int i=0;i<8;i++) {
                pose.pushPose();
                pose.mulPose(Axis.ZP.rotation((i+.5F)*Mth.PI/4));
                d.line(OLIVE,0,-1,6.74,0,-6.31,4.73,2.2);
                d.line(STEM,0,-6.31,4.73,0,-9.44-open*2,3.75,1.41);
                d.box(WINE,0,-6.4,1.68,4.8,4.7,4);
                d.line(CRIMSON,0,-7.7,1.51,0,-11-open*2.91,1.38+open*1.4,2.14);
                d.box(EDGE,0,-11-open*2.91,1.38+open*1.4,1.84,1.3,1.87);
                pose.popPose();
            }
            for(int i=0;i<8;i++) petal(d,i);
            throat(d);
            d.end();
        }
        private void root(CreatureMesh d) {
            d.box(ROOT,0,20,0,13,7.6,11);
            d.box(STEM,0,15.3,.08,9.44,9.54,8.88);
            for(int i=0;i<10;i++) {
                d.pose.pushPose();
                d.pose.mulPose(Axis.YP.rotation(i*Mth.PI/5));
                double s=i%2==0?1:-1, reach=12.4+(i*7%5);
                d.line(i%2==0?BARK:ROOT,0,15,-2.9,0,20.7,-8.4,4.09);
                d.line(STEM,0,20.7,-8.4,s*2.86,22.43,-reach,2.52);
                d.line(OLIVE,s*2.86,22.43,-reach,s*1.42,23.24,-reach-3.1,1.18);
                d.line(OLIVE,0,14.8,-3,0,19.9,-9,1.41);
                if (i%3!=0) {
                    d.line(STEM,0,18.5,-5,0,13.6,-9,2.31);
                    d.box(OLIVE,0,13.64,-9,4.21,3.74,2.29);
                    d.line(MOSS,0,14,-10,0,10.3+1.6*s,-11.15,1.36);
                }
                d.pose.popPose();
            }
            for(int i=0;i<5;i++) {
                double x=i%2==0?-4.4:3.96, y=14.66+i*1.36;
                d.box(GILL,x,y,-5.03,5.31,1.31,5);
                d.box(EDGE,x,y-.65,-5.86,4.8,.58,3.43);
                d.box(BONE,x,y+.58,-7.18,4.8,.55,.88);
            }
        }
        private void stalk(CreatureMesh d,int s,double x,double y,double z,double r) {
            Vec3 a=new Vec3(s*3.15,15.64,1), b=new Vec3(s*(x-1),10,z*.66);
            Vec3 c=new Vec3(s*(x+open*2.21)+.59*wind,y+.39*breath,z);
            d.link(ROOT,a,b,3.1,2.62);
            d.link(STEM,b,c,1.98,1.82);
            d.link(OLIVE,b.add(0,0,-.91),c.add(0,0,-.96),.78,.78);
            d.box(WINE,c,2*r,2.14*r,2*r);
            d.box(GILL,c.add(0,-r*.69,0),1.76*r,1.64*r,1.77*r);
            // Taper the pods into the stalk with pale seams and raised pores on every side.
            d.box(OLIVE,c.add(0,r*.98,0),1.53*r,.64*r,1.57*r);
            for(int j=0;j<4;j++) {
                d.begin(c,0,j*Mth.PI/2,0);
                d.line(STEM,-r*.69,r*1.36,-r*.58,-r*.88,r*.57,-r*1.04,.71);
                d.line(OLIVE,-r*.88,r*.57,-r*1.04,-r*.89,-r*.71,-r*1.04,.48);
                d.box(CRIMSON,0,-r*.13,-r*1.01,1.22*r,1.38*r,.31);
                d.box(CORAL,0,-r*.41,-r*1.08,1.04*r,.7*r,.27);
                for(int k=-1;k<=1;k++) {
                    double px=k*r*.39,py=(k==0?-.34:.08)*r;
                    d.box(MOUTH,px,py,-r*1.17,.82,1.12,.24);
                    d.boxLit(0xffc22d,px,py,-r*1.22,.58,.81,.23,LightTexture.FULL_BRIGHT);
                }
                d.end();
            }
            d.box(BONE,c.add(0,-r*1.39,0),1.24*r,.51*r,1.3*r);
            d.box(MOUTH,c.add(0,-r*1.64,0),r,.32*r,r);
            d.boxLit(0xfc9d23,c.x,c.y-r*1.71,c.z,.71*r,.28*r,.71*r,LightTexture.FULL_BRIGHT);
        }
        private void petal(CreatureMesh d,int i) {
            float flutter=.05F*Mth.sin(.11F*time+i*1.59F);
            float curl=.86F-.99F*open+flutter+(i%2==0?0:.14F);
            d.pose.pushPose();
            d.pose.mulPose(Axis.ZP.rotation(i*Mth.PI/4+.079F));
            d.begin(new Vec3(0,-4.43,-2.31),curl,0,0);
            d.box(WINE,0,-3.89,0,4.96,7.78,2.8);
            d.box(CRIMSON,0,-4.94,-.69,5.81,4.77,1.98);
            d.box(CORAL,0,-6.4,-.8,4.86,3.24,1.97);
            d.box(EDGE,0,-7.8,-.72,3.94,1.12,1.65);
            d.line(WINE,0,-.17,-1.54,0,-5.43,-1.91,.76);
            for (int s:new int[]{-1,1}) {
                d.line(CORAL,s*.52,-1.07,-1.61,s*1.86,-5.29,-1.93,.6);
                d.box(BONE,s*1.61,-6.28,-1.89,.8,.67,.37);
                d.box(EDGE,s*2.28,-4.44,-1.76,.49,.58,.28);
            }
            d.begin(new Vec3(0,-7.66,-.82),.39F-.96F*open,0,0);
            d.box(EDGE,0,-1.01,0,2.66,2.62,1.39);
            d.line(BONE,0,-1.36,-.11,0,-3.08,-.46,1.22);
            d.end(); d.end(); d.pose.popPose();
        }
        private void throat(CreatureMesh d) {
            d.box(WINE,0,0,-3.02,9.11,9.11,3.58);
            d.box(MOUTH,0,0,-4.94,7.66,7.66,1.28);
            for(int i=0;i<12;i++) {
                d.pose.pushPose();
                d.pose.mulPose(Axis.ZP.rotation(i*Mth.PI/6));
                d.box(CRIMSON,0,-4.28,-4.51,2.52,1.81,2.67);
                d.line(BONE,0,-4.32,-5.57,0,-2.52-open*.88,-7.43,.92);
                d.line(EDGE,0,-3.74,-5.74,0,-2.23-open*.53,-7.84,.44);
                double r=1.51+open*.79+burst*.21;
                d.boxLit(i%2==0?0xffbb17:0xf1741d,0,-r,-5.94,.79,.93,1.13,LightTexture.FULL_BRIGHT);
                d.pose.popPose();
            }
            d.boxLit(0xffcf46,0,0,-5.76,1.42+burst*.65,1.42+open,1,LightTexture.FULL_BRIGHT);
        }
    }
}
