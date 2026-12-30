package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import static dev.afterfall.GutmawAnatomy.*;

/** Opposing toothed leaves pivot outwards. All anchors share the server's local coordinates. */
final class GutmawRenderer extends MobRenderer<Gutmaw,GutmawRenderer.Model> {
    private static final int PINE=0x123d39, JADE=0x217154, TEAL=0x389973, LIME=0x9cce58,
            BLACK=0x210f22, BARK=0x452033, PLUM=0x661b42, WINE=0x851739, SCARLET=0xc63241,
            CORAL=0xef6355, CUT=0xff947a, BONE=0xf8d9a1, IVORY=0xfff3d4, AMBER=0xf89121,
            NECTAR=0xffdc62, PULP=0xa4c435, FULL=LightTexture.FULL_BRIGHT;
    GutmawRenderer(EntityRendererProvider.Context ctx) { super(ctx,new Model(),.94F); }
    @Override public ResourceLocation getTextureLocation(Gutmaw g) { return ColonyPlantRenderer.SKIN; }
    @Override protected float getFlipDegrees(Gutmaw g) { return 0; }

    private static Vec3 px(Vec3 v) { return new Vec3(v.x*16,24-v.y*16,-v.z*16); }
    // Keep the detached blades recognizable when they land among other debris.
    static void blade(CreatureMesh d,int s,float open,boolean chip) {
        for(int j=-3;j<=3;j++) {
            double curve=j*j*.237;
            double x=-s*curve,y=j*2.72,z=curve*.93;
            double width=7.36-.29*curve;
            d.box(Math.abs(j)==3?PLUM:BARK,x+s*.8,y,z+2.22,width,2.89,9.32-curve);
            d.box(j%2==0?0xb32743:0x9a1c41,x+s*.42,y,z-1.75,width-.92,2.84,4.85);
            d.box(j%2==0?CORAL:0xde444c,x-s*2.07,y,z-3.12,2.66,2.77,3.81);
            d.box(0x67122d,x-s*2.53,y,z-2.1,1.97,2.74,2.83);
            double reach=2.68+open*1.24+(j%2==0?.55:0);
            // Offset the two rows by half a tooth, like the teeth of a sprung trap.
            var base=new Vec3(x-s*2.8,y+s*.55,z-4.16);
            var bend=base.add(-s*1.4,-.27*j,-1.43);
            d.link(BONE,base,bend,1.68,1.41);
            d.link(IVORY,bend,bend.add(-s*reach*.64,-j*.26+.31*s,.83),.88,.91);
            if (chip) continue;
            d.box(j%2==0?PLUM:WINE,x+s*3.83,y,z+1.91,2.38,2.73,6.87);
            d.line(j%2==0?0xa62d51:0xcb3553,x+s*3.41,y,z-2.89,x+s*5.12,y-.52,z+2.58,1.09);
            d.line(0x851d43,x+s*5.01,y,z+2.58,x+s*3.68,y-1.01,z+7.76,.95);
            if (j%2==0) {
                d.box(BLACK,x+s*1.68,y-.16,z-4.24,1.95,1.69,.84);
                d.boxLit(AMBER,x+s*1.68,y-.16,z-4.71,1.16,1.03,.29,FULL);
                d.boxLit(NECTAR,x+s*1.84,y-.38,z-4.91,.46,.49,.25,FULL);
                d.line(PLUM,x+s*4,y,z+1.62,x+s*7.17,y+j*.47,z+4.68,2.12);
                d.line(CORAL,x+s*6.84,y+j*.44,z+4.36,x+s*8.22,y+j*.73,z+7.72,1.13);
            }
        }
        for(int j:new int[]{-1,1}) {
            d.line(PLUM,-s,8.52*j,2.47,s*.45,j*10.92,4.19,3.12);
            d.line(SCARLET,s*.45,10.87*j,4.03,-s*1.88,j*12.11,6.54,1.74);
            d.line(BONE,-s*1.87,12.11*j,6.52,-s*3.71,j*12.16,8.03,.91);
        }
    }
    static final class Model extends EntityModel<Gutmaw> {
        private Gutmaw maw;
        private float open,time,partial,breath,fall,feed;
        private boolean gore,dead;
        @Override public void setupAnim(Gutmaw g,float swing,float amount,float age,float yaw,float pitch) {
            maw=g;time=age;partial=age-g.tickCount;
            gore=AfterfallConfig.GORE_DETAILS.get();dead=g.isDeadOrDying();
            float f=dead?Mth.clamp((g.deathTime+partial)/28,0,1):0;
            fall=f*f*(3-2*f);
            breath=Mth.sin(age*.116F)*(1-fall);
            open=Mth.lerp(fall,g.openness(partial),1.02F);
            float m=g.elapsed()+partial;
            feed=g.mode()==Gutmaw.DIGEST?Mth.clamp(Math.min(m/12,(Gutmaw.MEAL-m)/18),0,1)*(1-fall):0;
        }
        @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int light,int overlay,int tint) {
            var d=new CreatureMesh(ColonyPlantRenderer.CUBE,pose,out,light,dead?OverlayTexture.NO_OVERLAY:overlay,tint);
            roots(d);
            body(d);
            for(int s:new int[]{1,-1}) {
                sac(d,s);
                jaw(d,s);
            }
            proboscis(d);
        }
        private void roots(CreatureMesh d) {
            d.box(PINE,0,20.91,.22,13.67,6.06,12.24);
            for(int i=0;i<6;i++) {
                int s=i%2==0?1:-1;
                d.begin(Vec3.ZERO,0,-(i+.5F)*Mth.PI/3,0);
                d.line(PINE,0,16.3,-2.27,0,18.96,-9.44,5.84);
                d.line(TEAL,.54,14.51,-3,.41,17.36,-9,1.64);
                if (maw.lost(ROOT+i)) tear(d,new Vec3(0,18.65,-9.87),4.5);
                else {
                    d.line(JADE,0,18.7,-9.3,.58*s,21.91,-14.3,3.84);
                    d.line(PINE,.58*s,21.91,-14.3,4.35*s,23.22,-18.67,1.77);
                    d.line(TEAL,.29*s,20.22,-13.84,-2.82*s,22.88,-17.67,1.42);
                    d.line(LIME,0,18.12,-9.74,0,20.64,-14.21,.96);
                }
                d.end();
            }
            // A low rosette in front, taller serrated fronds behind the jaws.
            for (int i=0;i<11;i++) {
                float angle=i*2*Mth.PI/11;
                float height=(4+(1-Mth.cos(angle))*10+i%3)*(1-.75F*fall);
                d.begin(new Vec3(0,19.64,0),0,angle,.045F*breath);
                Vec3 a=new Vec3(0,0,-3), b=new Vec3(0,-height*.41,-11.7);
                Vec3 c=new Vec3(i%2==0?1.82:-1.82,-height*.84,-16.7);
                Vec3 end=c.add(1.11,-height*.26,-2.84);
                if (i!=0) {
                    d.link(PINE,a,b,4.53,2.28);
                    d.link(i%2==0?JADE:TEAL,b,c,5.8,1.66);
                    d.link(JADE,c,end,2.71,1.17);
                    d.link(LIME,b.add(0,-1.02,1.03),end.add(0,0,.69),.68,.71);
                    for(int s:new int[]{-1,1}) d.link(TEAL,b.add(1.75*s,0,0),c.add(3.51*s,1.34,-.71),1.51,.98);
                }
                d.end();
            }
        }
        private void tear(CreatureMesh d,Vec3 p,double w) {
            d.box(gore?WINE:BARK,p,w,w*.85,w*.65);
            if (!gore) return;
            for(int i=-1;i<=1;i++) {
                var start=p.add(i*w*.31,0,-w*.36);
                var tip=start.add(i*.51,2.77+i,-1.29);
                d.link(i==0?CUT:SCARLET,start,tip,1.24,.98);
                d.link(i==0?PULP:WINE,tip,tip.add(.63*i,2.43,-.67),.58,.59);
            }
        }
        private void body(CreatureMesh d) {
            Vec3 throat=px(THROAT).add(0,9.98*fall,1.61*fall);
            d.box(BARK,0,12.64+fall*3.27,2.4,13.23,12.82-4.4*fall,11.56);
            d.box(PLUM,throat.add(0,-2.61,2.61),13.93,15.44-5.31*fall,9.6);
            d.box(BLACK,throat.add(0,-2.29,.15),10.6,10.36,3.71);
            for (int i=0;i<10;i++) {
                d.begin(throat.add(0,-2.26,-1.39),0,0,i*Mth.PI/5);
                d.box(WINE,0,-4.92,0,3.24,2.19,1.97);
                d.line(CORAL,0,-4.92,-1,0,-3.71,-1.63,1.18);
                d.line(BONE,0,-4.14,-1.43,0,-3.06,-2.41,.73);
                d.end();
            }
            Vec3 gut=px(center(GUT,open)).add(0,.95*fall,0);
            if (maw.lost(GUT) || dead) {
                d.box(BLACK,gut,11.75,8.58,3.21);
                if (gore) for (int i=-2;i<=2;i++) {
                    var top=gut.add(i*1.96,-3,-1.63);
                    var elbow=top.add(i*.91,5-.72*i,-2.88);
                    var low=new Vec3(elbow.x+.74,20.52-i*.78,-11.47-4.41*fall);
                    d.link(i%2==0?WINE:SCARLET,top,elbow,2.33,2.14);
                    d.link(i%2==0?CORAL:WINE,elbow,low,1.59,1.38);
                    d.link(CUT,elbow.add(0,0,-1),low.add(-.53,-.48,-1.12),.53,.61);
                    d.link(PULP,low,low.add(.32,1.88,-.5),.68,.64);
                }
            } else {
                double swell=feed*(2.44+.62*Mth.sin(time*.42F))+.25*breath;
                d.box(PLUM,gut,11.67+swell,8.76+swell,7.07+swell);
                for(int i=-2;i<=2;i++) {
                    double x=i*1.88;
                    d.box(i%2==0?WINE:SCARLET,gut.add(x,0,-3.01-swell*.54),1.83,6.74+swell-Math.abs(i),2.41);
                    d.boxLit(feed>0?NECTAR:AMBER,x,gut.y,gut.z-4.32-swell*.56,.83,2.48+swell*.96,.34,FULL);
                }
            }
            for(int s:new int[]{-1,1}) for(int i=0;i<3;i++) {
                double edge=maw.lost(GUT)?8.88:5.07;
                d.line(BONE,s*6,7.82+2.4*i,-1.94,s*edge,9.24+2.4*i,-7.71,1.33);
                if (!maw.lost(GUT)) d.line(IVORY,s*edge,9.24+2.4*i,-7.71,s*3.62,9.73+2.4*i,-10.06,.71);
            }
            Vec3 heart=px(center(HEART,open));
            d.box(BLACK,heart,7.46,6.44,4.64);
            if (maw.lost(HEART) || dead) {
                if (gore) for (int s:new int[]{-1,1}) {
                    d.line(SCARLET,2.68*s,14.6,-11.81,2.24*s,19.1,-12.53,1.37);
                    d.line(CUT,2.24*s,19.1,-12.53,3.11*s,22.41,-13.92,.95);
                }
            } else {
                double beat=Math.max(0,Mth.sin(time*.34F))*.5;
                for(int s:new int[]{1,-1}) {
                    d.boxLit(0xee2638,1.24*s,16.45,-11.58,2.71+beat,3.14+beat,2.77,FULL);
                    d.boxLit(0xff9c79,1.51*s,15.79,-13.04,1.15,.72,.44,FULL);
                    d.line(WINE,1.77*s,16.55,-10.24,4.44*s,14.11,-7.71,1.19);
                }
                d.boxLit(0xb81830,0,18.38,-11.72,3.41,2.34,2.06,FULL);
                d.boxLit(0xfd4353,0,19.58,-11.72,1.78,1.17,1.65,FULL);
            }
        }
        private void sac(CreatureMesh d,int s) {
            int id=s>0?SAC_L:SAC_R;
            Vec3 a=new Vec3(6*s,16,.1),p=px(center(id,open)).add(s*fall*2,7*fall,-3*fall);
            d.link(PINE,a,p,3.76,3.61);
            if (maw.lost(id)) {
                tear(d,p,4.45);
                if (gore) {
                    for (int i:new int[]{-1,1})
                        d.link(AMBER,p.add(i,-.18,-1.94),p.add(i*1.7,6.2+i,-3.07),.89,1.05);
                }
                return;
            }
            d.box(0x72332b,p,6.62,7.79,5.93);
            d.box(AMBER,p.add(0,-.52,-.89),5.83,6.44+.4*breath,5.72);
            d.boxLit(0xffc32c,p.x,p.y-.93,p.z-3.91,3.53,4.42,.62,FULL);
            d.boxLit(IVORY,p.x+.59,p.y-1.95,p.z-4.33,1.25,1.52,.39,FULL);
            for(int k:new int[]{-1,1}) {
                d.link(PINE,p.add(.7*k,4,0),p.add(3.02*k,2.01,-3.36),1.26,1.26);
                d.link(JADE,p.add(3.02*k,2.01,-3.36),p.add(2.6*k,-3.26,-3.11),.98,.95);
            }
            d.link(PLUM,p.add(0,-3.7,0),new Vec3(7.18*s,3.5+fall*11.51,-2),2.11,2.21);
        }
        private void jaw(CreatureMesh d,int s) {
            int id=s>0?LEFT:RIGHT;
            Vec3 hub=new Vec3(s*5.31,1.97+fall*11.6,1.88);
            if (maw.lost(id)) {
                tear(d,hub.add(s,0,-3.62),6.17);
                if (gore) for(int j=0;j<3;j++) {
                    Vec3 a=hub.add(0,j*2.6-5,-2.96);
                    d.link(BONE,a,a.add(4.25*s,-2,-3.79),1.83,1.57);
                    d.link(SCARLET,a.add(s,0,-2),a.add(4*s,6.47+j,-4.85),.98,1.06);
                }
                return;
            }
            var p=px(center(id,open)).add(.31*s*breath,.43*breath,0).lerp(new Vec3(12.14*s,18.19,-13.13),fall);
            d.link(BARK,hub,p,5.82,6.63);
            d.link(SCARLET,hub.add(s*1.21,-2,-3.14),p.add(s*1.16,-2,-3.89),1.85,2.21);
            d.begin(p,-1.39F*fall,-s*.29F*open,.07F*s*open+.16F*s*fall);
            blade(d,s,open,false);
            if (gore && !dead) {
                d.line(0xf2bb82,-s*2.31,3.57,-4.92,-s*2.57,9.69+1.51*breath,-5.51,.39);
                d.box(NECTAR,-s*2.57,9.69+1.51*breath,-5.51,.81,1.14,.84);
            }
            d.end();
        }
        private void proboscis(CreatureMesh d) {
            if (maw.lost(TONGUE)) {
                tear(d,px(THROAT).add(0,fall*9,-3),3.33);
                return;
            }
            Vec3 end=maw.tip(partial);
            if (dead) end=end.lerp(new Vec3(.18,.11,1.43),fall);
            Vec3 prev=px(THROAT).add(0,fall*9,0);
            for(int i=1;i<=14;i++) {
                double f=i/14.0;
                var pt=px(tongue(end,f)).add(0,fall*9*(1-f),0);
                d.link(i%3==0?CORAL:SCARLET,prev,pt,2.22,2.34);
                d.link(CUT,prev.add(0,-.95,0),pt.add(0,-.95,0),.62,.59);
                prev=pt;
            }
            d.box(WINE,prev,3.84,3.34,3.87);
            d.box(CORAL,prev.add(0,-.6,-.82),3.25,2.84,3.64);
            for(int s:new int[]{1,-1}) {
                d.link(IVORY,prev.add(s*.71,-.47,0),prev.add(s*2.61,-1.49,2.72),.87,.87);
            }
            if (maw.holding()) {
                var e=maw.level().getEntity(maw.captive());
                if (e==null) return;
                double r=e.getBbWidth()*8.89+.92;
                for (int i=0;i<16;i++) {
                    double a=i*Math.PI/6,b=(i+1)*Math.PI/6;
                    var q=prev.add(r*Math.sin(a),i*.35-2.31,r*Math.cos(a));
                    d.link(i%3==0?CORAL:SCARLET,q,prev.add(r*Math.sin(b),i*.35-1.96,r*Math.cos(b)),1.48,1.52);
                    if (i%3==0) d.link(BONE,q,q.add(.86*Math.sin(a),-1.38,1.16*Math.cos(a)),.67,.74);
                }
            }
        }
    }
}
