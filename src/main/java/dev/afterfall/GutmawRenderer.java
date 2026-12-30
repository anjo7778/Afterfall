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

/** A hinged pitcher with a flexible stalk. The server shares its jaw pivots and tongue path. */
final class GutmawRenderer extends MobRenderer<Gutmaw,GutmawRenderer.Model> {
    private static final int PINE=0x123d39, JADE=0x217154, TEAL=0x389973, LIME=0x9cce58,
            BLACK=0x210f22, BARK=0x452033, PLUM=0x661b42, WINE=0x851739, SCARLET=0xc63241,
            CORAL=0xef6355, CUT=0xff947a, BONE=0xf8d9a1, IVORY=0xfff3d4, AMBER=0xf89121,
            NECTAR=0xffdc62, PULP=0xa4c435, FULL=LightTexture.FULL_BRIGHT;
    GutmawRenderer(EntityRendererProvider.Context ctx) { super(ctx,new Model(),.94F); }
    @Override public ResourceLocation getTextureLocation(Gutmaw g) { return ColonyPlantRenderer.SKIN; }
    @Override protected float getFlipDegrees(Gutmaw g) { return 0; }

    private static Vec3 px(Vec3 v) { return new Vec3(v.x*16,24-v.y*16,-v.z*16); }
    private static final int INK=0x291838, DAMSON=0x422056, IRIS=0x643080, VIOLET=0x8948a1,
            LILAC=0xc476c8, GUM=0xb32e54, RIM=0xf36d6a;

    // Overlapping tiers give the shell a rounded profile with a stepped voxel edge.
    private static void tier(CreatureMesh d,int color,double y,double z,double w,double h,double depth) {
        d.box(color,0,y,z,w,h,depth*.49);
        d.box(color,0,y,z,w*.86,h+.016,depth*.79);
        d.box(color,0,y,z,w*.61,h+.031,depth*.94);
        d.box(color,0,y,z,w*.32,h+.046,depth);
    }
    // Local origin is the hinge. The same shell and hooked teeth travel with severed jaws.
    static void shell(CreatureMesh d,int part,boolean detached) {
        boolean upper=part==UPPER;
        int s=upper?1:-1;
        double size=upper?1:.92;
        tier(d,BLACK,-s*1.98,-7.05,24*size,1.56,21.7*size);
        tier(d,INK,-s*3.31,-6.88,26*size,2.36,23.7*size);
        if (upper) {
            tier(d,DAMSON,-5.25,-6.63,26.84,2.68,24.81);
            tier(d,IRIS,-7.32,-6.34,25.14,2.41,23.46);
            tier(d,VIOLET,-9.21,-6.12,21.21,1.78,19.63);
            tier(d,0x9b56b2,-10.5,-5.72,15.71,1.21,14.66);
            tier(d,LILAC,-11.22,-5.25,8.14,.51,8.48);
        } else {
            tier(d,DAMSON,5.01,-6.72,22.65,2.31,19.76);
            tier(d,IRIS,6.43,-6.45,17.53,1.22,15.26);
            tier(d,0x72388a,7.33,-6.41,11.79,.67,10.29);
        }
        for(int i=-7;i<=(upper?7:6);i++) {
            float a=(i+(upper?0:.5F))*.263F;
            double edge=Mth.cos(a), side=Mth.sin(a);
            double y=1.12+.56*edge;
            d.begin(new Vec3(side*12.43*size,-s*y,-7.07-edge*11.62*size),0,-a,0);
            d.box(i%2==0?GUM:0xc13b5b,0,-s*1.25,0,3.51,3.24,2.55);
            d.box(RIM,0,-s*.33,-1.07,3.46,1.42,1.36);
            d.box(0x7b2142,0,-s*2.66,-.56,3.35,1.13,1.69);
            double fang=upper && Math.abs(i)==3?1.72:0;
            double len=(upper?3.71:2.8)+edge*.66+fang+(i%2==0?.23:0);
            d.box(0xe7b07c,0,s*.61,-.18,2.56,1.69,1.87);
            d.box(IVORY,0,s*len*.43,-.29,2.09,len*.58,1.55);
            d.link(IVORY,new Vec3(0,s*len*.64,-.33),new Vec3(-.42*side,s*len,.57),.98,1.07);
            if (!detached) {
                d.box(WINE,0,-s*.47,2.02,3.05,1.96,2.24);
                d.line(i%2==0?SCARLET:GUM,0,0,2,0,-s*.62,5.76,1.02);
            }
            d.end();
        }
        for(int k:new int[]{-1,1}) {
            // The back of each cheek wraps around the pivot.
            d.box(INK,9.1*k,-s*1.52,1.29,5.1,4.38,7.17);
            d.box(IRIS,11.29*k,-s*1.76,1.87,2.1,4.29,5.39);
            if (!upper) {
                for(int i=0;i<3;i++) d.line(VIOLET,10.53*k,4.9,-9.67+i*3.2,6.42*k,7.1,-7.6+i*3.21,1.01);
                continue;
            }
            // Amber sensory gills, angled across the temples, above the coral gum line.
            for(int i=0;i<3;i++) {
                float a=k*(.64F+.285F*i);
                d.begin(new Vec3(12.59*Mth.sin(a),-6.76,-6.56-11.86*Mth.cos(a)),0,-a,0);
                d.begin(Vec3.ZERO,-.28F,0,k*.35F);
                double len=3.97-i*.43;
                d.box(INK,0,0,0,2.31,len+1.16,1.76);
                d.boxLit(AMBER,0,.05,-.94,1.28,len,.48,FULL);
                d.boxLit(NECTAR,0,.38,-1.21,.61,len*.64,.22,FULL);
                d.end();
                d.end();
            }
            // Swept leaf fins emerge from the rear seam of the hood.
            for(int i=0;i<3;i++) {
                var base=new Vec3(k*(5.1+3.26*i),-8.3+i*2.13,-1.32);
                var mid=new Vec3(k*(7.42+3.18*i),-10.6+3.29*i,5.21);
                var tip=new Vec3(k*(9.18+3.42*i),-13.27+4.13*i,10.82-i*.92);
                d.link(PINE,base,mid,4.13,3.02);
                d.link(i==1?TEAL:JADE,mid,tip,2.62,1.87);
                d.link(LIME,mid.add(k*.62,-.95,-1),tip.add(k*.37,-.89,.32),.76,.85);
            }
            d.line(LILAC,2.1*k,-10.84,-12,6.91*k,-10.19,-9.64,1.14);
            d.line(LILAC,6.91*k,-10.19,-9.64,9.8*k,-9.88,-5.1,1.02);
            d.line(VIOLET,1.9*k,-9.55,-15.46,4.95*k,-8.94,-15.45,1.13);
        }
    }
    static final class Model extends EntityModel<Gutmaw> {
        private Gutmaw maw;
        private Head head;
        private float open,time,partial,breath,fall,feed;
        private boolean gore,dead;
        @Override public void setupAnim(Gutmaw g,float swing,float amount,float age,float yaw,float pitch) {
            maw=g;time=age;partial=age-g.tickCount;
            gore=AfterfallConfig.GORE_DETAILS.get();dead=g.isDeadOrDying();
            float f=dead?Mth.clamp((g.deathTime+partial)/28,0,1):0;
            fall=f*f*(3-2*f);
            head=g.head(partial).towards(new Head(new Vec3(0,.87,-.02),0),fall);
            breath=Mth.sin(age*.116F)*(1-fall);
            open=Mth.lerp(fall,g.openness(partial),1.02F);
            float m=g.elapsed()+partial;
            feed=g.mode()==Gutmaw.INSIDE?ease((m-6)/11)*(1.5F+.37F*(g.load()-1)+.35F*Mth.cos(m*.31416F))*(1-fall):
                    g.mode()==Gutmaw.DIGEST?Mth.clamp(Math.min(m/12,(Gutmaw.MEAL-m)/18),0,1)*(1-fall):0;
        }
        @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int light,int overlay,int tint) {
            var d=new CreatureMesh(ColonyPlantRenderer.CUBE,pose,out,light,dead?OverlayTexture.NO_OVERLAY:overlay,tint);
            roots(d);
            stalk(d);
            body(d);
            for(int s:new int[]{1,-1}) {
                sac(d,s);
                jaw(d,s);
            }
            throat(d);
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
                float height=(4+(1-Mth.cos(angle))*4.67F+i%3)*(1-.75F*fall);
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
        private void stalk(CreatureMesh d) {
            Vec3 root=new Vec3(0,16,2.25), tip=px(head.pivot());
            double spring=1-fall, bend=Math.max(0,4-tip.z);
            // Bow backwards before the strike. Keep the first node planted when the crown dives.
            Vec3 a=new Vec3(-1.8*breath,12-13*spring,4.22+4.1*spring);
            Vec3 b=new Vec3(2.4*breath,tip.y+spring*(5-bend*1.65),tip.z+spring*(11+bend*.12));
            double pulse=maw.mode()==Gutmaw.INSIDE?1.08-(maw.elapsed()+partial)/17:
                    maw.mode()==Gutmaw.DIGEST?1.15-(maw.elapsed()+partial)/22:-3;
            Vec3 prev=root;
            for(int i=1;i<=10;i++) {
                double t=i*.1,u=1-t;
                Vec3 node=root.scale(u*u*u).add(a.scale(3*u*u*t)).add(b.scale(3*u*t*t)).add(tip.scale(t*t*t));
                double bulge=Math.max(0,1-Math.abs(t-pulse)*4.6)*spring;
                double width=6.15+u*1.64+bulge*5;
                d.link(i%3==0?JADE:PINE,prev,node,width,width);
                d.box(bulge>.46?WINE:JADE,node,width*.97,width*.82,width*.86);
                for(int s:new int[]{-1,1}) {
                    Vec3 rib=new Vec3(s*width*.39,0,-width*.33);
                    d.link(bulge>.29?CORAL:TEAL,prev.add(rib),node.add(rib),1.64,1.68);
                    if (i==4 || i==6) {
                        Vec3 base=node.add(s*2,0,0);
                        Vec3 mid=base.add(s*(i==4?6:4),-2.44*spring,1.57);
                        Vec3 end=mid.add(s*(i==4?4.71:3.17),-(5.36+s*breath)*spring,4.26);
                        d.link(PINE,base,mid,3.38,2.63);
                        d.link(JADE,mid,end,3.27,1.88);
                        d.link(LIME,mid.add(0,-.71,-.91),end.add(s*.67,-1,-1),.76,.79);
                    }
                }
                d.link(bulge>.42?AMBER:LIME,prev.add(0,0,-width*.49),node.add(0,0,-width*.49),1.08,1.03);
                prev=node;
            }
        }
        private void throat(CreatureMesh d) {
            Vec3 throat=px(head.move(THROAT));
            d.box(INK,throat.add(0,0,3.65),15.45,9.13,9.54);
            d.box(BLACK,throat,12.03,8.36,4.86);
            for (int i=0;i<10;i++) {
                d.begin(throat.add(0,0,-2.24),0,0,i*Mth.PI/5);
                d.box(WINE,0,-3.74,0,2.64,1.71,1.87);
                d.line(CORAL,0,-3.81,-1,0,-2.97,-1.88,1.02);
                d.line(BONE,0,-3.44,-1.43,0,-2.32,-2.41,.67);
                d.end();
            }
        }
        private void body(CreatureMesh d) {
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
            d.link(JADE,p.add(0,-3.7,0),new Vec3(4.51*s,7.52+fall*8.51,5.21),2.11,2.21);
        }
        private void jaw(CreatureMesh d,int s) {
            int id=s>0?UPPER:LOWER;
            Vec3 hub=px(head.pivot());
            if (maw.lost(id)) {
                for(int k:new int[]{-1,1}) {
                    Vec3 stump=hub.add(k*6.41,-s*2.61,-3.71);
                    tear(d,stump,5.44);
                    if (gore) {
                        d.link(BONE,stump,stump.add(k*2.33,-s*1.63,-4.51),1.76,1.84);
                        d.link(SCARLET,stump,stump.add(k*3.11,6.9,-3.47),1.09,.97);
                    }
                }
                return;
            }
            // Separate the two shells as the stalk buckles, keeping the teeth above ground.
            var p=hub.lerp(new Vec3(8.72*s,s>0?19.42:10.76,-7.24),fall);
            float angle=Mth.lerp(fall,pitch(id,open)+head.tilt()+s*.018F*breath,s>0?-.13F:.09F);
            d.begin(p,angle,-s*.83F*fall,.055F*s*fall);
            shell(d,id,false);
            if (gore && !dead && id==UPPER) {
                for (int k:new int[]{-1,1}) {
                    double x=k*10.79,y=6.91+1.83*breath+k*1.21;
                    d.line(0xf2bb82,x,-1.31,-13.61,x,y,-13.93,.34);
                    d.box(NECTAR,x,y,-13.93,.76,1.23,.74);
                }
            }
            d.end();
        }
        private void proboscis(CreatureMesh d) {
            if (maw.mode()==Gutmaw.INSIDE) return;
            if (maw.lost(TONGUE)) {
                tear(d,px(head.move(THROAT)).add(0,0,-5),3.33);
                return;
            }
            Vec3 end=maw.tip(partial);
            if (dead) end=end.lerp(new Vec3(.18,.11,1.43),fall);
            Vec3 start=px(head.move(THROAT)),prev=start;
            for(int i=1;i<=14;i++) {
                double f=i/14.0;
                var pt=px(tongue(head,end,f)).lerp(start.lerp(px(end),f),fall);
                d.link(i%3==0?CORAL:SCARLET,prev,pt,2.22,2.34);
                d.link(CUT,prev.add(0,-.95,0),pt.add(0,-.95,0),.62,.59);
                prev=pt;
            }
            d.box(WINE,prev,3.84,3.34,3.87);
            d.box(CORAL,prev.add(0,-.6,-.82),3.25,2.84,3.64);
            for(int s:new int[]{1,-1}) {
                d.link(IVORY,prev.add(s*.71,-.47,0),prev.add(s*2.61,-1.49,2.72),.87,.87);
            }
            Vec3 fork=prev;
            for(int slot=0;slot<Gutmaw.CAPACITY;slot++) {
                if(maw.occupant(slot)==0) continue;
                var e=maw.level().getEntity(maw.occupant(slot));
                if (e==null) continue;
                if (maw.load()>1) {
                    var delta=e.getPosition(partial).add(0,e.getBbHeight()*.54,0).subtract(maw.position());
                    prev=px(BloomAnatomy.local(delta,Vec3.directionFromRotation(0,maw.yBodyRot)));
                    d.link(SCARLET,fork,prev,1.43,1.54);
                }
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
