package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.texture.OverlayTexture;
import static dev.afterfall.BloomAnatomy.lost;
import static dev.afterfall.BloomAnatomy.SAC;
import static dev.afterfall.BloomAnatomy.VINE;
import static dev.afterfall.BloomAnatomy.HEART;
import static dev.afterfall.BloomAnatomy.STALK;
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

    @Override protected float getFlipDegrees(Bloom plant) { return 0; }
    static final class Model extends EntityModel<Bloom> {
        private static final int BARK=0x382435, WINE=0x711834, CRIMSON=0xaf2139, CORAL=0xec5039,
                EDGE=0xff9761, BONE=0xffdf9b, MOUTH=0x210f22, STEM=0x485031,
                OLIVE=0x808044, MOSS=0xb8af55, ROOT=0x353329, GILL=0xcd6535;
        private final ModelPart cube;
        private static final int BLOOD=0x82112c, RAW=0xd5383c, TISSUE=0xee8275, SAP=0xe6a42b;
        private float time,open,breath,wind,burst,wilt,fall,sag;
        private int wounds;
        private boolean gore,dead,exposed;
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
            wounds=b.wounds();
            gore=AfterfallConfig.GORE_DETAILS.get();
            dead=b.isDeadOrDying();
            exposed=b.exposed();
            float partial=age-b.tickCount;
            float f=dead?Mth.clamp((b.deathTime+partial)/26F,0,1):0;
            fall=f*f*(3-2*f);
            sag=fall+.076F*Mth.sin(f*4*Mth.PI)*f*(1-f);
            open=Mth.lerp(fall,b.opening(partial),.77F);
            burst=t>=Bloom.WARNING && t<Bloom.END?Mth.sin((clock-Bloom.WARNING)*Mth.PI/20):0;
            breath=Mth.sin(age*.097F+open*.7F);
            wind=Mth.sin(age*.047F);
            wind*=1-fall;
            breath*=1-fall;
            wilt=1-b.getHealth()/b.getMaxHealth();
        }
        @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int light,int overlay,int tint) {
            var d=new CreatureMesh(cube,pose,out,light,dead?OverlayTexture.NO_OVERLAY:overlay,tint);
            root(d);
            Vec3 neck=new Vec3(.88*wind+4*fall,-4-.63*breath+2.3*wilt+15.16*sag,1+.58*burst-17.1*fall);
            d.link(BARK,new Vec3(0,12,1.39),neck,7.2,6.5);
            d.link(STEM,new Vec3(-1,12,-.18),neck.add(-1,0,-1.6),3.6,3.3);
            for(int s:new int[]{-1,1}) {
                d.link(OLIVE,new Vec3(s*2.6,14,0),neck.add(s*3,2,0),1.26,1.26);
                for(int i=0;i<4;i++) {
                    boolean split=lost(wounds,STALK) || dead;
                    double y=7+i*2.36+fall*(4-i);
                    if (split && i<3) {
                        d.line(BONE,s*3.35,y-1.76,1,s*5.38,y,-1.96,1.27);
                        d.line(BONE,s*5.38,y,-1.96,s*(5.85-i*.39),y-.26,-4.91,1.06);
                        continue;
                    }
                    d.line(GILL,s*3.35,y-1.76,1,s*4.45,y,-1.96,1.27);
                    d.line(BONE,s*4.45,y,-1.96,s*.89,y+.98,-3.66,1.07);
                }
            }
            if (gore && (lost(wounds,STALK) || dead)) viscera(d,neck);
            for (int i=0;i<3;i++) stalk(d,i);
            d.begin(neck,-.14F+wilt*.32F+.05F*breath-1.45F*sag,.072F*wind+.21F*fall,.062F*wind+.31F*fall);
            d.box(ROOT,0,0,1.07,12.4,12.4,7.67);
            d.box(STEM,0,-.68,3.74,9.3,10,5.78);
            for (int i=0;i<8;i++) {
                if (lost(wounds,i)) continue;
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
                if (lost(wounds,BloomAnatomy.ROOT+i)) {
                    d.line(BARK,0,15,-2.9,0,17.6,-5.71,3.87);
                    if (gore) {
                        d.box(BLOOD,0,17.9,-6.04,3.67,3.88,1.36);
                        d.line(TISSUE,.54,17.65,-6.71,.35,21.72,-7.54,1.16);
                        d.line(SAP,-.71,18,-6.8,-.77,20.27,-7.52,.69);
                    }
                    d.pose.popPose();
                    continue;
                }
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
        private Vec3 modelPoint(Vec3 p) { return new Vec3(16*p.x,24-16*p.y,-16*p.z); }
        private void stalk(CreatureMesh d,int i) {
            int s=i==0?1:-1;
            double r=i==0?2.96:i==1?2.37:2.15;
            Vec3 a=new Vec3(s*3.15,15.64,1), b=modelPoint(BloomAnatomy.elbow(i)).add(s*2*fall,7*fall,0);
            Vec3 c=modelPoint(BloomAnatomy.pod(i,open)).add(.59*wind,.39*breath,0);
            c=c.lerp(new Vec3(s*(16+i),20,i==2?8:-2.6),fall);
            if (lost(wounds,VINE+i)) {
                var tip=a.lerp(b,.49);
                d.link(ROOT,a,tip,3.1,2.62);
                if (gore) {
                    d.box(BLOOD,tip,3.5,3.14,3.22);
                    d.link(TISSUE,tip,tip.add(2*s,-1,-1),1,1);
                    d.link(RAW,tip.add(s,0,-1),tip.add(2*s,4,-2),1,.81);
                }
                return;
            }
            d.link(ROOT,a,b,3.1,2.62);
            if (lost(wounds,SAC+i)) {
                Vec3 torn=b.lerp(c,.68).add(s*1.03,1.46,0);
                d.link(STEM,b,torn,2.1,1.9);
                d.box(gore?BLOOD:BARK,torn,3.24,1.67,3.12);
                if (gore) {
                    for (int k=-1;k<=1;k++) {
                        Vec3 lip=torn.add(k*1.62,-.24,-1.12);
                        d.link(k==0?TISSUE:RAW,lip,lip.add(.69*k,-1.59-Math.abs(k),.13),.89,1.13);
                        d.link(k==0?SAP:BLOOD,lip,lip.add(.28*k,3.6+1.1*k,-.54),.78,.81);
                    }
                }
                return;
            }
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
            if (lost(wounds,i)) {
                d.box(gore?BLOOD:BARK,0,-5.66,-2.64,4.27,2.73,4.7);
                if (gore) for (int k=-1;k<=1;k++) {
                    double edge=-6.9-Math.abs(k)*1.24;
                    d.line(k==0?RAW:TISSUE,k*1.31,-4.57,-4.84,k*1.68,edge,-5.39,.87);
                    d.line(BLOOD,k*1.68,edge,-5.39,k*1.53,edge-.38,-6.41,.68);
                }
                d.pose.popPose(); return;
            }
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
        private void viscera(CreatureMesh d,Vec3 neck) {
            // A split stalk exposes the tubes feeding the crown. Their ends spill forward as it falls.
            Vec3 cut=new Vec3(0,10+3*fall,-4.04);
            d.box(MOUTH,cut,7.92,7.61,2.71);
            for (int s:new int[]{-1,1}) {
                Vec3 top=neck.add(s*2.31,2,-3.52);
                Vec3 low=cut.add(s*3.02,1.4,-1.11);
                d.link(BLOOD,top,low,1.71,1.98);
                d.link(TISSUE,top.add(0,0,-.82),low.add(s*.58,0,-.74),.64,.72);
                d.box(s==1?RAW:WINE,cut.add(s*1.76,-.96,-1.36),3.33,5.93,2.87);
                d.line(TISSUE,s*2.76,9+3*fall,-7.04,s*1.14,10+3*fall,-7.18,.63);
            }
            for (int i=0;i<4;i++) {
                double x=-3.08+i*1.69;
                Vec3 start=cut.add(x,1,-2.27);
                Vec3 bend=new Vec3(x+.34,16.72+i%2*1.56+4.11*fall,-8.2-i*.78-2.51*fall);
                d.link(i%2==0?RAW:BLOOD,start,bend,1.21,1.47);
                d.link(TISSUE,bend,bend.add(1.32,.17,-.46),1.28,1.42);
                d.link(i%2==0?BLOOD:RAW,bend.add(1.32,.17,-.46),start.add(.61,.08,-1.58),1.01,.99);
            }
        }
        private void heart(CreatureMesh d) {
            if (lost(wounds,HEART) || dead) {
                d.box(MOUTH,0,0,-6.63,5.02,5.42,1.18);
                if (!gore) return;
                for (int s:new int[]{-1,1}) {
                    d.line(BLOOD,s*1.19,-2.96,-6.74,s*2.48,.31,-7.35,1.36);
                    d.line(RAW,s*2.48,.31,-7.35,s*1.43,3.27,-7.83,1.23);
                    d.line(TISSUE,s*1.28,-2.71,-7.41,s*.49,-1.74,-8.09,.58);
                    d.line(BLOOD,s*1.45,2.93,-7.81,s*1.24,5.84+s,-8.41,.91);
                    d.line(RAW,s*1.38,4.36,-7.84,s*2.96,6.85,-7.51,.64);
                }
                d.box(RAW,.44,1.37,-7.37,1.54,1.13,1.2);
                return;
            }
            if (!exposed) {
                d.boxLit(0xffcf46,0,0,-5.76,1.42+burst*.65,1.42+open,1,LightTexture.FULL_BRIGHT);
                return;
            }
            // Two beats and a pause. Keep the glowing target visible with gore disabled.
            float beat=Mth.sin(time*Mth.PI/10);
            float size=1+.14F*Math.max(0,beat)+.083F*Math.max(0,Mth.sin(time*Mth.PI/5));
            d.begin(new Vec3(0,-.2,-7.36),0,0,-.18F);
            d.pose.scale(size,size,size);
            for (int s:new int[]{-1,1}) {
                d.line(BLOOD,s*1.08,-.74,0,s*2.65,-3.46,1.08,1.16);
                d.boxLit(0xf51d39,s*1.22,-1.02,0,2.54,2.83,2.61,LightTexture.FULL_BRIGHT);
                d.boxLit(0xff8865,s*1.36,-1.68,-1.36,1.07,.49,.37,LightTexture.FULL_BRIGHT);
                d.line(BLOOD,s*1.83,.19,-.43,s*.27,2.64,-.43,1.44);
            }
            d.boxLit(0xda1330,0,.88,-.12,3.82,2.06,2.54,LightTexture.FULL_BRIGHT);
            d.boxLit(0xff3d38,.16,2.04,-.29,1.93,1.08,1.97,LightTexture.FULL_BRIGHT);
            if (gore) {
                d.line(WINE,-1.36,-.11,-1.55,.26,.48,-1.61,.46);
                d.line(WINE,.26,.48,-1.61,.69,1.94,-1.53,.4);
                d.line(TISSUE,1.83,-1.09,-1.49,1.12,.4,-1.55,.29);
            }
            d.end();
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
                double r=1.51+open*1.38+burst*.21;
                if (!lost(wounds,HEART) && !dead) d.boxLit(i%2==0?0xffbb17:0xf1741d,0,-r,-5.94,.79,.93,1.13,LightTexture.FULL_BRIGHT);
                d.pose.popPose();
            }
            heart(d);
        }
    }
}
