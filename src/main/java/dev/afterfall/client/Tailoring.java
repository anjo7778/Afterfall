package dev.afterfall.client;

import com.mojang.blaze3d.vertex.*;
import dev.afterfall.Style;
import dev.afterfall.Inner;
import dev.afterfall.Hoodie;
import dev.afterfall.RoxyWardrobe.Slot;
import static dev.afterfall.Style.*;
import java.util.*;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.LivingEntity;
import static dev.afterfall.client.RoxyModel.*;

// Baked in torso, upper arm, elbow, thigh and knee space. One shape per cut and fit,
// shared across all entities. Colors multiply the neutral part of the fabric atlas.
final class Tailoring {
    static final int TORSO=0,ARM=1,CUFF=2,THIGH=3,CALF=4,FOLDED=5,YOKE=6,KNEE=7,ELBOW=8,SEAT=9;
    private static final int PARTS=20;
    private static final int INK=0x23202b,LIGHT=0xf6eddf;
    static final class Cloth {
        final Map<Integer,Surface> parts=new LinkedHashMap<>();
        Surface color(int rgb){return parts.computeIfAbsent(rgb,k->new Surface());}
        void box(int rgb,float x,float y,float z,float w,float h,float d){
            color(rgb).loft(11,new Ring(y-h/2,x,z,w,d),new Ring(y+h/2,x,z,w,d));
        }
        void draw(PoseStack stack,VertexConsumer out,int light,int overlay,int tint,Sculpt.Deform deform){
            for(var pair:parts.entrySet())pair.getValue().draw(stack,out,light,overlay,
                    net.minecraft.util.FastColor.ARGB32.multiply(tint,0xff000000|pair.getKey()),deform);
        }
        void draw(PoseStack stack,VertexConsumer out,int light,int overlay,ClothMotion motion,boolean string){
            draw(stack,out,light,overlay,motion,string,false);
        }
        void draw(PoseStack stack,VertexConsumer out,int light,int overlay,ClothMotion motion,boolean string,boolean pallid){
            for(var pair:parts.entrySet()){
                int color=pallid && pair.getKey()==BARE?PALLID:pair.getKey();
                pair.getValue().draw(stack,out,light,overlay,0xff000000|color,ORIGIN,motion,string);
            }
        }
    }
    private static final ModelPart ORIGIN=new ModelPart(List.of(),Map.of());
    private static final Map<Integer,Cloth[]> CACHE=new HashMap<>();
    private final Cloth[][] worn=new Cloth[6][];
    // Skin seen through torn cloth. The infected share the garment but not the complexion.
    private static final int BARE=0xf3c3a4,PALLID=0xa79c86;
    boolean pallid;
    boolean fit;
    Style coat,shirt,pants,shoes;
    boolean covers,baseTop,baseBottom;
    ClothMotion motion;
    private Cloth strings,raised;
    private static final Map<Integer,Cloth> HOODS=new HashMap<>();
    // Half-pattern from the crown to the collar. The opening recedes at
    // the cheeks. Each column continues over the crown into the back seam.
    private static Cloth hoodUp(Hoodie h,boolean ash){
        Cloth c=new Cloth();
        boolean fleece=h!=null && h.cut==Hoodie.Cut.SHERPA;
        int main=ash?0xc9c2cb:h==null?0x228682:h.main;
        int trim=fleece?h.accent:shade(main,.82f), lining=shade(main,.43f);
        float[][] shape={
            {0,-9.17f,-5.48f},{1.66f,-9.13f,-5.34f},{3.25f,-8.87f,-5.19f},
            {4.34f,-8.26f,-4.98f},{4.91f,-7.29f,-4.65f},{5.07f,-5.72f,-3.47f},
            {5.01f,-3.93f,-2.72f},{4.86f,-2.33f,-2.38f},{4.98f,-1.66f,-2.67f},
            {4.76f,-1.25f,-2.98f},{4.9f,-.89f,-3.27f},{4.31f,-.09f,-3.78f},
            {3.47f,.67f,-3.35f},{2.21f,1.04f,-2.95f}};
        for(int sign:new int[]{-1,1}){
            org.joml.Vector3f[] prev=null;
            for(int i=0;i<shape.length;i++){
                float[] row=shape[i];
                float x=row[0]*sign,y=row[1],z=row[2];
                float tuck=(y+4)*.13f;
                float crease=i==9?-.24f:i==10?.15f:0;
                float seam=i<3?1-i*.5f:0;
                float r=fleece?.84f:.89f;
                float back=5.38f-Math.max(0,y+2)*.54f;
                var rowPoints=new org.joml.Vector3f[]{
                    new org.joml.Vector3f(x*.82f,y-tuck*1.6f,z+1.35f),
                    new org.joml.Vector3f(x*r,y-tuck,z-.06f),
                    new org.joml.Vector3f(x*.96f,y-tuck*.4f,z-.24f),
                    new org.joml.Vector3f(x,y,z-.09f),
                    new org.joml.Vector3f(x*1.013f,y+tuck*.08f,z+.18f),
                    new org.joml.Vector3f(x*.99f,y-tuck*.1f,z+.48f),
                    new org.joml.Vector3f(x*1.021f,y-.13f*seam,z+1.11f),
                    new org.joml.Vector3f(x*1.067f,y-.36f*seam+crease-.31f,.35f),
                    new org.joml.Vector3f(x*1.04f,y-.44f*seam+crease-.63f,3.47f),
                    new org.joml.Vector3f(x*.94f,y+.24f+crease,back-.94f),
                    new org.joml.Vector3f(x*.73f,y+.34f,back-.27f),
                    new org.joml.Vector3f(x*.42f,y+.4f,back+.12f),
                    new org.joml.Vector3f(x*.024f,y+.45f,back+.17f),
                    new org.joml.Vector3f(0,y+.45f,back+.25f)};
                if(prev!=null)for(int j=1;j<rowPoints.length;j++){
                    int color=switch(j){
                        case 1 -> lining;
                        case 2 -> trim;
                        case 3,4 -> shade(fleece?trim:main,1.17f);
                        case 5,13 -> shade(main,.76f);
                        case 6 -> shade(main,.92f);
                        default -> i==9?shade(main,.78f):i==11?shade(main,1.08f):main;
                    };
                    var mesh=c.color(color);
                    if(sign>0)mesh.quad(11,prev[j-1],rowPoints[j-1],rowPoints[j],prev[j]);
                    else mesh.quad(11,prev[j],rowPoints[j],rowPoints[j-1],prev[j-1]);
                }
                prev=rowPoints;
            }
        }
        return c;
    }
    void head(ModelPart part,PoseStack stack,VertexConsumer out,int light,int uv,float scale){
        if(raised==null)return;
        stack.pushPose();
        part.translateAndRotate(stack);
        stack.scale(scale,scale,scale);
        raised.draw(stack,out,light,uv,motion,false);
        stack.popPose();
    }
    private static final Map<Integer,Cloth> CORDS=new HashMap<>();
    private static final Cloth racerBack=backPanel(0x982a20);
    private static final Cloth lowered=loweredHood();
    private static Cloth loweredHood(){
        var c=new Cloth();
        // Deep folded pouch with a heavy rolled lip.
        c.color(0x968f9a).loft(11,new Ring(-1.0f,0,2.75f,6.6f,2.2f),new Ring(-.2f,0,3.2f,7.0f,2.4f));
        c.color(0xc9c2cb).loft(11,new Ring(-.6f,0,3.3f,8.1f,2.9f),new Ring(.7f,0,3.9f,8.7f,3.6f),new Ring(2.2f,0,3.95f,7.3f,3.2f),
            new Ring(3.6f,0,3.6f,5.0f,2.2f),new Ring(4.3f,0,3.3f,2.9f,1.3f));
        c.color(0xe4dee4).loft(11,new Ring(-1.25f,0,3.35f,7.5f,1.9f),new Ring(-.75f,0,3.75f,8.4f,2.7f),new Ring(-.2f,0,3.8f,8.5f,2.9f));
        c.color(0xb3acb6).loft(11,new Ring(1.6f,0,5.6f,.22f,.24f),new Ring(3.7f,0,4.72f,.22f,.24f));
        return c;
    }
    private static final Cloth tealBack=backPanel(0x126768);
    private Cloth loose;
    private static Cloth backPanel(int color){
        Cloth c=new Cloth();
        c.color(color).loft(11,new Ring(5.42f,0,2.34f,7.36f,.35f),new Ring(7.96f,0,2.63f,7.69f,.35f),
            new Ring(8.91f,0,2.76f,7.86f,.42f));
        c.box(INK,0,8.83f,2.79f,7.98f,.43f,.52f);
        return c;
    }
    void select(LivingEntity owner,boolean hoodie){
        fit=dev.afterfall.RoxyWardrobe.contoured(owner);
        coat=Style.of(Slot.COAT.get(owner));
        shirt=Style.of(Slot.SHIRT.get(owner));
        pants=Style.of(Slot.PANTS.get(owner));
        shoes=Style.of(Slot.SHOES.get(owner));
        var hood=Hoodie.of(Slot.COAT.get(owner));
        boolean up=dev.afterfall.Garment.raised(Slot.COAT.get(owner));
        raised=up?HOODS.computeIfAbsent(coat==ALLEY?-2:hood==null?-1:hood.ordinal(),k->hoodUp(hood,coat==ALLEY)):null;
        covers=hoodie || hood!=null || coat!=null && coat.closed();
        loose=coat==ALLEY?(up?null:lowered):hoodie?tealBack:hood==null && coat==null && !Slot.COAT.get(owner).isEmpty()?racerBack:null;
        strings=hoodie || hood!=null?CORDS.computeIfAbsent((hood==null?0:1+hood.ordinal())*2+(fit?1:0),
                k->cords(hood==null?LIGHT:hood.accent,fit && hood!=null)):null;
        if(coat==ALLEY)strings=CORDS.computeIfAbsent(fit?-2:-1,k->cords(0xd9d2da,fit));
        worn[0]=hood==null?cut(coat,0,fit):CACHE.computeIfAbsent(500+hood.ordinal()*4+(fit?1:0)+(up?2:0),k->hoodie(hood,fit,up));
        worn[1]=covers?null:cut(shirt,1,fit);
        worn[2]=cut(pants,2,false);
        worn[3]=cut(shoes,3,false);
        Inner upper=Inner.of(Slot.UNDER_TOP.get(owner)),lower=Inner.of(Slot.UNDER_BOTTOM.get(owner));
        baseTop=upper!=null && !covers && Slot.SHIRT.get(owner).isEmpty();
        baseBottom=lower!=null && Slot.PANTS.get(owner).isEmpty();
        worn[4]=baseTop?under(upper,fit):null;
        worn[5]=baseBottom?under(lower,fit):null;
    }
    private static Cloth[] under(Inner layer,boolean fit){
        return CACHE.computeIfAbsent(800+layer.ordinal()*2+(fit?1:0),k->{
            Cloth[] result=new Cloth[PARTS];
            var c=result[0]=new Cloth();
            int p=layer.color,a=layer.edge;
            if(layer.slot==Slot.UNDER_TOP){
                boolean longCut=layer.cut>=2;
                float end=longCut?9.51f:6.34f;
                float w=longCut?6.83f:6.61f;
                if(longCut)panel(c,p,0,w,4.17f,end,fit);
                else {
                    var cloth=c.color(p);
                    cloth.loft(11,new Ring(1.98f,0,-bust(2,fit)/2,w,4.14f+bust(2,fit)),
                        new Ring(3.42f,0,-bust(3.42f,fit)/2,w+.13f,4.21f+bust(3.42f,fit)),
                        new Ring(4.34f,0,-bust(4.34f,fit)/2,w+.19f,4.18f+bust(4.34f,fit)),
                        new Ring(5.14f,0,-bust(5.14f,fit)/2,w,4.11f+bust(5.14f,fit)),
                        new Ring(end,0,0,w-.07f,4.03f));
                    c.box(a,0,2.07f,-2.22f-bust(2,fit),6.47f,.23f,.18f);
                    for(int sign:new int[]{-1,1})c.box(p,sign*2.46f,1.03f,-.13f,layer.cut==1?.64f:1.22f,2.29f,4.31f);
                }
                c.box(a,0,end-.13f,0,w+.12f,.52f,4.43f);
                c.box(shade(p,.57f),0,end+.17f,0,w+.08f,.14f,4.36f);
                c.box(a,0,3.68f,-2.25f-bust(3.68f,fit),.81f,.27f,.2f);
                if(longCut)for(int side=0;side<2;side++){
                    int sign=2*side-1;
                    var arm=result[ARM*2+side]=new Cloth();
                    arm.box(p,sign*.62f,-.24f,0,3.46f,3.83f,3.96f);
                    arm.box(a,sign*.62f,1.41f,0,3.53f,.35f,4.06f);
                }
            }else{
                float end=switch(layer.cut){case 0->1.46f;case 1->2.37f;case 2->3.03f;default->3.67f;};
                c.color(p).loft(11,new Ring(9.72f,0,0,7.64f,4.19f),
                    new Ring(11.41f,0,0,7.98f,4.32f),new Ring(12.51f,0,0,7.93f,4.22f));
                c.box(a,0,9.93f,0,7.81f,.6f,4.38f);
                c.box(p,0,9.94f,-2.27f,1.31f,.41f,.15f);
                for(int side=0;side<2;side++){
                    int sign=2*side-1;
                    var leg=result[THIGH*2+side]=new Cloth();
                    leg.color(p).loft(11,new Ring(-.3f,0,0,4.13f,4.31f),
                        new Ring(end,0,0,4.01f,4.25f));
                    leg.box(a,0,end-.09f,0,4.08f,.19f,4.32f);
                    leg.box(shade(p,.67f),sign*2.02f,end/2,0,.15f,end,.26f);
                }
                var waist=result[YOKE*2]=new Cloth();
                waist.box(p,0,13.4f,0,8.65f,3.8f,6.34f);
                waist.box(a,0,11.67f,0,8.74f,.61f,6.41f);
            }
            return result;
        });
    }
    private static Cloth[] cut(Style style,int slot,boolean fit){
        if(style==null)return null;
        int key=style.ordinal()*8+slot*2+(fit?1:0);
        return CACHE.computeIfAbsent(key,k->bake(style,slot,fit));
    }
    void draw(int part,int side,PoseStack stack,VertexConsumer out,int light,int uv){
        int index=part*2+(side>0?1:0);
        for(var garment:worn)if(garment!=null && garment[index]!=null)
            garment[index].draw(stack,out,light,uv,part==TORSO && garment==worn[0]?motion:null,false,pallid);
        if(part==TORSO && strings!=null)strings.draw(stack,out,light,uv,motion,true);
        if(part==TORSO && loose!=null)loose.draw(stack,out,light,uv,motion,false);
    }
    // The articulated rig gives footwear its own joint. Other rigs draw both together.
    void calf(int side,PoseStack stack,VertexConsumer out,int light,int uv){
        int index=CALF*2+(side>0?1:0);
        for(int i=0;i<worn.length;i++)if(i!=3 && worn[i]!=null && worn[i][index]!=null)worn[i][index].draw(stack,out,light,uv,null,false);
    }
    void shoes(int side,PoseStack stack,VertexConsumer out,int light,int uv){
        int index=CALF*2+(side>0?1:0);
        if(worn[3]!=null && worn[3][index]!=null)worn[3][index].draw(stack,out,light,uv,null,false);
    }
    // Trouser seat, drawn at half the angle between the trunk and the pelvis.
    private static Cloth seat(int color){
        var c=new Cloth();
        c.color(color).loft(11,new Ring(-1.7f,0,0,7.2f,4.0f),new Ring(-.6f,0,.05f,7.9f,4.5f),new Ring(.9f,0,.08f,7.9f,4.6f),new Ring(2.0f,0,.05f,6.6f,4.2f));
        return c;
    }
    private static Cloth bend(int color,float x,float w,float d,float half){
        var c=new Cloth();
        c.color(color).loft(11,new Ring(-half,x,0,w*.93f,d*.93f),new Ring(-half*.35f,x,0,w,d),new Ring(half*.35f,x,0,w,d),new Ring(half,x,0,w*.93f,d*.93f));
        return c;
    }
    private static Cloth cords(int color,boolean fitted){
        var draw=new Cloth();
        for(int s:new int[]{-1,1}){
            float end=5.15f+s*.34f;
            for(int i=0;i<8;i++){
                float a=1.51f+(end-1.51f)*i/8,b=1.51f+(end-1.51f)*(i+1)/8;
                draw.color(i==7?INK:color).loft(11,
                    new Ring(a,s*(1.06f-i*.027f),-3.34f-bust(a,fitted),.15f,.16f),
                    new Ring(b,s*(1.06f-(i+1)*.027f),-3.34f-bust(b,fitted),.15f,.16f));
            }
        }
        return draw;
    }

    private static Cloth[] hoodie(Hoodie h,boolean fit,boolean up){
        var result=new Cloth[PARTS];
        var c=result[0]=new Cloth();
        int p=h.main,a=h.accent,r=h.rib;
        boolean sherpa=h.cut==Hoodie.Cut.SHERPA,sun=h.cut==Hoodie.Cut.SUN;
        float w=sherpa?8.04f:sun?7.35f:7.73f;
        float bottom=sherpa?11.27f:sun?8.92f:10.28f;
        panel(c,p,0,w,5.13f,bottom,fit);
        c.box(r,0,bottom-.12f,0,w+.33f,.95f,5.46f);
        c.box(shade(p,1.13f),0,bottom-.65f,0,w+.21f,.24f,5.4f);
        // A rolled, lined hood with a raised edge and a creased back.
        if(!up){
        c.color(p).loft(11,new Ring(-.44f,0,2.4f,7.98f,3.21f),new Ring(1.4f,0,3.32f,8.16f,3.17f),
            new Ring(3.68f,0,3.5f,6.39f,2.26f),new Ring(4.81f,0,3.11f,3.31f,1.35f));
        c.box(sherpa?a:r,0,.47f,3.96f,7.71f,1.44f,1.38f);
        c.box(shade(p,.78f),0,2.52f,4.63f,.13f,2.21f,.14f);
        }
        for(int s:new int[]{-1,1}){
            c.color(sherpa?a:r).loft(11,new Ring(-.56f,s*2.87f,.36f,2.11f,5.56f),
                    new Ring(.75f,s*2.03f,-1.51f,2.04f,3.88f),new Ring(2.18f,s*.85f,-2.99f,1.24f,1.44f));
            c.box(0xb8aba0,s*1.08f,1.6f,-3.63f,.39f,.4f,.21f);
            float x=s*.62f;
            c.box(p,s*3.64f,1.34f,0,2.71f,3.06f,3.67f);
            var arm=result[ARM*2+(s>0?1:0)]=new Cloth();
            float length=sun?3.78f:5.84f;
            arm.color(p).loft(11,new Ring(-2.25f,x,0,3.88f,4.47f),
                    new Ring(-1.42f,x,0,sherpa?4.61f:4.21f,4.69f),
                    new Ring(length-2.23f,x,0,3.97f,4.4f));
            arm.box(sun?r:shade(p,.79f),x,length-2.38f,0,4.09f,.53f,4.52f);
            if(h.cut==Hoodie.Cut.TRACK || h.cut==Hoodie.Cut.CAMPUS){
                for(int j=0;j<2;j++)arm.box(a,x,.02f+j*.85f,0,4.25f,.41f,4.63f);
            }
            if(!sun){
                var lower=result[CUFF*2+(s>0?1:0)]=new Cloth();
                lower.box(p,0,1.22f,0,3.91f,3.08f,4.26f);
                result[ELBOW*2+(s>0?1:0)]=bend(shade(p,.9f),0,4.02f,4.38f,1.12f);
                lower.box(shade(p,1.14f),0,.32f,0,4.09f,.48f,4.44f);
                lower.box(shade(p,.77f),0,.77f,0,3.99f,.34f,4.37f);
                lower.box(r,0,2.66f,0,3.65f,1.08f,4.04f);
            }
            var folded=result[FOLDED*2+(s>0?1:0)]=new Cloth();
            folded.box(p,6*s,sun?.2f:2,0,4.57f,sun?4.64f:8.78f,4.69f);
            folded.box(r,6*s,sun?2:5.49f,0,4.68f,.81f,4.75f);
        }
        if(h.cut==Hoodie.Cut.TRAIL || h.cut==Hoodie.Cut.TRACK){
            for(int j=0;j<11;j++){
                float y=2.48f+j*.71f;
                c.box(a,0,y,-2.79f-bust(y,fit),.18f,.82f,.19f);
            }
            c.box(r,2.36f,4.02f,-2.77f-bust(4,fit),1.87f,1.49f,.43f);
            c.box(a,2.36f,3.65f,-3.02f-bust(4,fit),1.9f,.21f,.22f);
        }else if(h.cut==Hoodie.Cut.CAMPUS){
            for(int s:new int[]{-1,1})for(int i=0;i<6;i++){
                float y=3.38f+i*.44f;
                c.box(a,s*(1.21f-.19f*i),y,-2.87f-bust(y,fit),.52f,.52f,.23f);
            }
        }else if(sun){
            for(int j=0;j<3;j++)c.box(a,0,6.46f+j*.56f,-2.76f,5.97f,.25f,.23f);
        }
        if(!sun){
            c.color(shade(p,.84f)).loft(11,new Ring(6.58f,0,-2.68f,3.86f,.49f),
                new Ring(8.34f,0,-2.74f,6.1f,.6f),new Ring(bottom-.64f,0,-2.66f,5.79f,.46f));
            c.box(shade(p,1.15f),0,6.61f,-2.91f,3.91f,.21f,.15f);
            for(int s:new int[]{-1,1})c.color(r).loft(11,new Ring(6.68f,s*1.93f,-2.99f,.22f,.17f),new Ring(8.29f,s*2.99f,-3.05f,.24f,.16f));
        }
        return result;
    }
    private static int shade(int color,float factor){
        return Math.min(255,(int)((color>>16)*factor))<<16 |
                Math.min(255,(int)((color>>8&255)*factor))<<8 | Math.min(255,(int)((color&255)*factor));
    }
    // Open jacket, dropped hood and cargo hardware for the reference outfit.
    // All four pieces can be worn separately. The existing garment solver moves
    // the hem and drawstrings and the elbows and knees own their lower pieces.
    private static Cloth[] alley(int slot,boolean fit){
        var parts=new Cloth[PARTS];
        int outer=0x3a3236,fold=0x292327,light=0x51474c,deep=0x1f1a1d,metal=0xb9b2ba,ash=0xc9c2cb,pale=0xe4dee4,off=0xf0ebee;
        if(slot==0){
            var c=parts[TORSO*2]=new Cloth();
            c.color(outer).loft(11,new Ring(.04f,0,1.95f,7.9f,1.72f),new Ring(2.4f,0,2.15f,7.7f,1.7f),
                    new Ring(5.1f,0,2.0f,7.45f,1.5f),new Ring(7.4f,0,2.35f,8.1f,1.5f),new Ring(8.5f,0,2.3f,8.0f,1.35f));
            // Gathered hem band, with the ash shirt tail hanging below it.
            c.color(fold).loft(11,new Ring(8.05f,0,2.42f,8.45f,1.35f),new Ring(8.75f,0,2.5f,8.6f,1.45f),new Ring(9.25f,0,2.4f,8.35f,1.3f));
            c.color(ash).loft(11,new Ring(9.0f,0,2.2f,7.7f,1.2f),new Ring(9.8f,.1f,2.36f,7.95f,1.15f),new Ring(10.15f,.16f,2.34f,7.85f,1.05f));
            c.box(0x8f8790,-1.9f,10.75f,2.62f,.86f,2.5f,.22f);
            c.box(metal,-1.9f,11.75f,2.78f,.98f,.66f,.2f);
            c.box(fold,-1.9f,11.75f,2.9f,.5f,.3f,.1f);
            for(int s:new int[]{-1,1}){
                float chest=fit?1:0;
                c.color(outer).loft(11,new Ring(.1f,s*3.02f,0,2.5f,5.5f),
                        new Ring(2.2f,s*3.22f,-.2f*chest,2.6f,5.75f+.5f*chest),new Ring(4.1f,s*3.28f,-.42f*chest-.06f,2.5f,5.6f+.95f*chest),
                        new Ring(6.4f,s*3.22f,-.1f,2.05f,5.35f),new Ring(7.7f,s*3.42f,-.06f,2.6f,6.0f),new Ring(8.4f,s*3.36f,0,2.5f,5.8f));
                c.color(fold).loft(11,new Ring(8.05f,s*3.34f,0,2.55f,5.95f),new Ring(8.75f,s*3.36f,0,2.7f,6.15f),new Ring(9.25f,s*3.28f,.04f,2.45f,5.8f));
                // Thick front facing and strap with a square buckle.
                c.color(light).loft(11,new Ring(.4f,s*2.24f,-2.62f,.66f,.62f),new Ring(3.9f,s*2.12f,-2.78f-.98f*chest,.34f,.34f),
                        new Ring(6.4f,s*2.3f,-2.74f,.3f,.3f),new Ring(8.95f,s*2.16f,-2.98f,.34f,.34f));
                c.color(deep).loft(11,new Ring(1.3f,s*3.3f,-2.78f-.2f*chest,.86f,.26f),new Ring(3.4f,s*3.34f,-2.86f-.75f*chest,.86f,.26f));
                c.box(metal,s*3.34f,3.3f,-2.98f-.72f*chest,.92f,.86f,.2f);
                c.box(deep,s*3.34f,3.3f,-3.1f-.72f*chest,.5f,.44f,.12f);
                c.color(fold).loft(11,new Ring(6.1f,s*4.02f,-2.5f,.5f,.3f),new Ring(7.5f,s*2.9f,-2.98f,.62f,.26f));
                // The hood wraps the neck as one soft roll, thickest at the shoulder.
                c.color(ash).loft(11,new Ring(-1.15f,s*2.95f,1.15f,2.3f,4.7f),new Ring(-.45f,s*3.05f,.6f,3.3f,6.5f),
                        new Ring(.35f,s*2.72f,.05f,3.0f,6.9f),new Ring(1.15f,s*2.2f,-1.0f,1.9f,4.9f),new Ring(2.35f,s*1.72f,-2.62f,.74f,1.25f));
                c.color(0x9b939d).loft(11,new Ring(-.7f,s*1.75f,-.4f,1.0f,5.2f),new Ring(.9f,s*1.6f,-1.7f,.9f,2.6f),new Ring(2.1f,s*1.42f,-2.9f,.4f,.5f));
                for(int i=0;i<2;i++){
                    float a=i==0?4.35f:5.88f,b=a+1.27f;
                    c.color(pale).loft(11,new Ring(a,s*(a-5.78f),2.98f,.78f,.17f),new Ring(b,s*(b-5.78f),2.98f,.78f,.18f));
                }
                int k=s>0?1:0;
                // The torso still needs a shoulder cap when the arm reaches the fore-end.
                c.box(outer,s*3.64f,1.34f,0,2.71f,3.06f,3.67f);
                var arm=parts[ARM*2+k]=new Cloth();
                float x=.62f*s;
                // Two soft volumes with a pinched fold between them.
                arm.color(outer).loft(11,new Ring(-2.35f,x-.1f*s,0,3.1f,3.7f),new Ring(-1.55f,x+.12f*s,0,4.2f,4.7f),
                    new Ring(.1f,x+.3f*s,0,4.65f,5.0f),new Ring(1.25f,x+.24f*s,.05f,4.35f,4.75f));
                arm.color(fold).loft(11,new Ring(1.15f,x+.22f*s,.05f,4.3f,4.7f),new Ring(1.6f,x+.22f*s,.05f,4.2f,4.6f));
                arm.color(outer).loft(11,new Ring(1.5f,x+.22f*s,.05f,4.35f,4.75f),new Ring(2.4f,x+.34f*s,.1f,4.95f,5.3f),new Ring(3.5f,x+.2f*s,.12f,4.6f,5.0f));
                // Pale stripe over the shoulder and down the outside, cut on the bias.
                arm.color(off).loft(11,new Ring(-1.9f,x+1.75f*s,-.1f,1.2f,1.5f),new Ring(-1.2f,x+2.2f*s,-.05f,.5f,1.62f),
                    new Ring(.1f,x+2.62f*s,0,.36f,1.62f),new Ring(1.25f,x+2.4f*s,.2f,.36f,1.4f));
                arm.color(pale).loft(11,new Ring(1.55f,x+2.42f*s,.35f,.34f,1.3f),new Ring(2.5f,x+2.8f*s,.75f,.34f,1.2f),new Ring(3.3f,x+2.5f*s,1.05f,.34f,.8f));
                arm.box(light,x+2.72f*s,-.5f,.05f,.3f,.8f,.95f);
                arm.box(deep,x+2.86f*s,-.5f,.05f,.14f,.42f,.5f);
                parts[ELBOW*2+k]=bend(fold,.05f*s,4.5f,4.95f,1.15f);
                var cuff=parts[CUFF*2+k]=new Cloth();
                cuff.color(outer).loft(11,new Ring(-.5f,.1f*s,.05f,4.5f,4.9f),new Ring(.35f,.1f*s,.05f,4.95f,5.3f),new Ring(1.15f,.04f*s,0,4.45f,4.8f));
                cuff.color(light).loft(11,new Ring(.95f,.04f*s,0,4.3f,4.65f),new Ring(1.35f,0,0,4.5f,4.8f),new Ring(1.75f,0,0,4.05f,4.4f));
                cuff.box(deep,0,1.78f,0,3.4f,.12f,3.8f);
                parts[FOLDED*2+k]=new Cloth();
                parts[FOLDED*2+k].box(outer,6*s,2,0,4.31f,8.31f,4.59f);
            }
        }else if(slot==1){
            var c=parts[TORSO*2]=new Cloth();
            panel(c,0xb9b1ba,0,6.84f,4.33f,8.63f,fit);
            c.box(0xa39ba5,0,8.4f,0,7.1f,.5f,4.62f);
            c.color(0xb9b1ba).loft(11,new Ring(7.1f,0,0,6.8f,4.36f),new Ring(8.0f,-.1f,0,7.25f,4.95f),new Ring(8.75f,-.16f,-.04f,7.05f,4.7f));
            // Soft pull lines from the hem.
            for(int i=-1;i<=1;i++)c.color(0xa39ba5).loft(11,new Ring(6.4f,i*1.5f+.3f,-2.2f,.2f,.14f),new Ring(8.2f,i*1.9f,-2.5f,.34f,.14f));
            c.box(0x8d8590,0,.74f,-2.21f,2.76f,.4f,.21f);
            for(int s:new int[]{-1,1})for(int i=0;i<9;i++){
                float y=.77f+i*.26f;
                c.box(i%2==0?deep:light,s*(1.04f-i*.115f),y,-2.33f-bust(y,fit),.2f,.34f,.2f);
            }
            float z=-2.6f-bust(3.75f,fit);
            c.box(deep,0,3.85f,z,1.12f,1.62f,.34f);
            c.box(light,0,3.92f,z-.2f,.78f,1.16f,.1f);
            c.box(metal,0,3.0f,z-.04f,.42f,.24f,.4f);
        }else for(int side=0;side<2;side++){
            int s=side==0?-1:1;
            var lower=parts[CALF*2+side]=new Cloth();
            if(slot==2){
                var thigh=parts[THIGH*2+side]=new Cloth();
                thigh.color(outer).loft(11,new Ring(-.4f,s*.02f,.02f,4.0f,4.3f),new Ring(1.3f,s*.3f,.02f,4.25f,4.6f),
                    new Ring(3.4f,s*.46f,.02f,4.45f,4.85f),new Ring(5.9f,s*.34f,0,4.45f,4.75f));
                // Flapped pocket with a strap, standing proud of the leg.
                thigh.color(fold).loft(11,new Ring(2.3f,2.55f*s,.05f,1.5f,3.7f),new Ring(3.6f,2.95f*s,.05f,1.75f,3.95f),new Ring(5.05f,2.85f*s,.05f,1.6f,3.8f));
                thigh.color(light).loft(11,new Ring(1.85f,2.45f*s,.05f,1.5f,3.8f),new Ring(2.2f,2.86f*s,.05f,1.95f,4.2f),new Ring(3.05f,2.92f*s,.05f,1.95f,4.2f));
                thigh.box(s<0?metal:deep,3.92f*s,3.35f,.05f,.2f,1.9f,.62f);
                thigh.box(metal,3.96f*s,2.75f,.05f,.26f,.5f,1.0f);
                thigh.box(deep,4.08f*s,2.75f,.05f,.1f,.22f,.5f);
                thigh.box(metal,2.75f*s,2.62f,-2.12f,.62f,.62f,.24f);
                thigh.box(deep,2.75f*s,2.62f,-2.26f,.32f,.28f,.12f);
                thigh.box(metal,2.75f*s,3.7f,-2.02f,.34f,1.5f,.2f);
                thigh.box(metal,2.75f*s,4.55f,-2.06f,.6f,.36f,.26f);
                // Slash pocket and creases pulling from the crotch.
                thigh.color(fold).loft(11,new Ring(.2f,1.35f*s,-2.2f,1.5f,.28f),new Ring(.85f,1.75f*s,-2.3f,1.3f,.3f));
                thigh.color(light).loft(11,new Ring(1.5f,1.5f*s,-2.3f,1.3f,.2f),new Ring(1.85f,.4f*s,-2.34f,1.4f,.22f));
                thigh.color(fold).loft(11,new Ring(4.75f,.9f*s,-2.4f,2.2f,.2f),new Ring(5.1f,-.1f*s,-2.4f,2.4f,.22f));
                if(s==1){
                    // Webbing belt end with its slide.
                    thigh.box(0x9a929c,-.62f,1.75f,-2.5f,.78f,4.3f,.24f);
                    thigh.box(metal,-.62f,3.75f,-2.54f,1.0f,.72f,.3f);
                    thigh.box(deep,-.62f,3.75f,-2.72f,.55f,.34f,.12f);
                    // Loose strap tail below the pocket.
                    thigh.box(deep,2.9f,5.75f,-1.7f,.62f,2.2f,.24f);
                }else for(int j=0;j<2;j++){
                    float y=3.62f+j*.86f;
                    thigh.box(deep,.32f,y,-2.4f,2.7f-j*.4f,.78f,.22f);
                    thigh.box(BARE,.36f-j*.16f,y+.02f,-2.52f,2.24f-j*.5f,.5f,.12f);
                    thigh.box(light,1.1f-j*1.5f,y+.02f,-2.6f,.5f,.16f,.12f);
                    thigh.box(fold,-.3f+j*.9f,y-.4f,-2.58f,.8f,.2f,.14f);
                }
                parts[SEAT*2]=seat(outer);
                parts[KNEE*2+side]=bend(outer,s*.34f,4.55f,4.85f,1.4f);
                // Ballooned over the shin, drawn in above the shoe.
                lower.color(outer).loft(11,new Ring(-.5f,s*.34f,0,4.45f,4.75f),new Ring(.55f,s*.42f,.02f,5.1f,5.35f),
                    new Ring(1.35f,s*.36f,.02f,5.25f,5.55f),new Ring(2.2f,s*.18f,0,4.9f,5.0f),new Ring(2.75f,s*.08f,0,4.2f,4.3f));
                lower.color(light).loft(11,new Ring(.35f,s*.9f,-2.5f,2.6f,.34f),new Ring(.62f,s*.1f,-2.72f,3.4f,.36f),new Ring(.95f,-s*.6f,-2.62f,2.6f,.28f));
                lower.color(fold).loft(11,new Ring(1.5f,-s*.2f,-2.72f,3.2f,.26f),new Ring(1.8f,s*.5f,-2.62f,2.8f,.26f));
                lower.color(fold).loft(11,new Ring(2.6f,s*.06f,0,4.25f,4.35f),new Ring(2.95f,0,0,4.35f,4.45f),new Ring(3.25f,0,0,3.95f,4.05f));
                if(s<0)lower.box(metal,-2.1f,2.75f,.6f,.3f,.55f,.7f);
                var yoke=parts[YOKE*2]=new Cloth();
                yoke.box(outer,0,15,0,8.87f,6.41f,6.87f);
            }else{
                // High top: padded collar, tall tongue, strap, toe cap and a deep sole.
                float x=s*.14f;
                lower.color(deep).loft(11,new Ring(2.95f,x,.1f,3.7f,4.0f),new Ring(3.7f,x,0,4.1f,4.5f),new Ring(5.0f,x,-.1f,4.3f,5.0f),new Ring(5.3f,x,-.1f,4.3f,5.1f));
                lower.color(fold).loft(11,new Ring(4.25f,x,-2.3f,3.3f,1.7f),new Ring(4.75f,x,-2.5f,4.0f,2.6f),new Ring(5.3f,x,-2.55f,4.3f,2.9f));
                lower.color(pale).loft(11,new Ring(2.55f,x,-2.15f,2.1f,.6f),new Ring(3.2f,x,-2.3f,2.35f,.75f),new Ring(4.1f,x,-2.55f,2.2f,.8f));
                lower.color(off).loft(11,new Ring(4.45f,x,-3.45f,2.9f,.9f),new Ring(4.8f,x,-3.75f,3.9f,1.5f),new Ring(5.35f,x,-3.75f,4.35f,1.75f));
                lower.color(off).loft(11,new Ring(5.12f,x,-.72f,4.42f,7.4f),new Ring(5.35f,x,-.74f,4.56f,7.6f),new Ring(6.03f,x,-.72f,4.48f,7.45f));
                lower.box(0xcfc8cf,x,5.72f,-.72f,4.6f,.12f,7.64f);
                for(int j=0;j<2;j++){
                    lower.box(deep,x,3.72f+.5f*j,-2.92f-.36f*j,2.9f,.24f,.34f);
                    lower.box(off,x,3.96f+.5f*j,-3.0f-.38f*j,2.5f,.2f,.3f);
                }
                for(int side2:new int[]{-1,1}){
                    lower.box(ash,x+side2*2.06f,3.55f,-1.3f,.4f,.95f,1.9f);
                    lower.box(off,x+side2*2.16f,4.75f,1.5f,.32f,.95f,1.5f);
                }
                lower.box(ash,x,4.35f,2.35f,2.2f,1.5f,.4f);
                lower.box(deep,x,3.1f,2.1f,1.0f,.9f,.34f);
            }
        }
        return parts;
    }

    private static Cloth[] bake(Style style,int slot,boolean fit){
        Cloth[] parts=new Cloth[PARTS];
        if(style==ALLEY)return alley(slot,fit);
        int main=style.fabric[slot],accent=style.accent;
        if(slot<2)top(parts[TORSO*2]=new Cloth(),style,main,accent,slot==0,fit);
        for(int side=0;side<=1;side++){
            int sign=side==0?-1:1;
            if(slot<2){
                boolean coat=slot==0;
                if(coat?style.vest():style==HIBISCUS || style==CITRUS || style==SPRINT || style==DUNE || style==CABANA || style==COAST || style==MOTO || style==DENIM || style==FESTIVAL || style==BALLET)continue;
                float x=sign*.62f,w=coat?3.84f:3.23f,d=coat?4.38f:3.85f;
                int sleeve=coat && style==VARSITY?accent:main;
                if(coat)parts[TORSO*2].box(sleeve,sign*3.64f,1.34f,0,2.71f,3.06f,3.67f);
                var arm=parts[ARM*2+side]=new Cloth();
                boolean longSleeve=coat?!style.summer():style.winter();
                float h=longSleeve?5.81f:coat?4.13f:3.66f;
                if(style.summer() && coat)arm.box(accent,x,h-2.43f,0,w+.21f,.74f,d+.24f);
                if(style.winter() && coat){
                    for(int i=0;i<3;i++){
                        float y=-1.25f+i*1.88f;
                        if(style.quilted())arm.color(main).loft(11,new Ring(y-.93f,x,0,3.87f,4.42f),
                            new Ring(y,x,0,4.36f,4.85f),new Ring(y+.89f,x,0,3.93f,4.45f));
                        else if(i==1)arm.box(accent,x+2*sign,y,0,.35f,1.54f,1.64f);
                    }
                }
                arm.box(sleeve,x,h/2-2.07f,0,w,h,d);
                arm.box(shade(sleeve,.73f),x,h-2.31f,0,w+.09f,.48f,d+.12f);
                if(style==TRACK||style==RESCUE||style==VARSITY||style==STORM||style==ALPINE)
                    arm.box(accent,x,.01f,0,w+.08f,.45f,d+.07f);
                if(coat && longSleeve && style.ordinal()>=COURIER.ordinal()){
                    arm.box(shade(main,.72f),x,2.84f,0,w+.13f,.45f,d+.16f);
                    arm.box(shade(main,1.13f),x,3.15f,0,w+.24f,.29f,d+.24f);
                    if(style==DENIM||style==FLIGHT||style==COURIER||style==ARCADE){
                        arm.box(shade(main,.79f),x+sign*1.93f,.64f,0,.36f,2.28f,2.33f);
                        arm.box(accent,x+sign*2.14f,.37f,0,.11f,.51f,1.82f);
                    }
                }
                if(longSleeve){
                    var cuff=parts[CUFF*2+side]=new Cloth();
                    cuff.box(main,0,1.23f,0,3.61f,3.23f,3.99f);
                    parts[ELBOW*2+side]=bend(shade(sleeve,.9f),0,3.72f,4.16f,1.05f);
                    cuff.box(style==RESCUE?accent:shade(main,.61f),0,2.49f,0,3.71f,.85f,4.12f);
                    if(style==ALPINE||style==RESCUE||style.winter())cuff.box(accent,0,1.14f,0,3.68f,.5f,4.1f);
                }
                var folded=parts[FOLDED*2+side]=new Cloth();
                folded.box(sleeve,sign*6,longSleeve?2:0,0,coat?4.48f:4.27f,longSleeve?8.6f:4.33f,coat?4.53f:4.25f);
                folded.box(accent,sign*6,longSleeve?4.51f:1.72f,0,coat?4.58f:4.31f,.59f,coat?4.66f:4.29f);
            }
            if(slot==2){
                var thigh=parts[THIGH*2+side]=new Cloth();
                float end=style.shortLeg()?style.pleats()?5.62f:style==SPRINT?3.85f:style==BOARDWALK || style==DUNE?5.43f:4.45f:6.17f;
                float flare=style.pleats()?.77f:0;
                thigh.color(main).loft(11,new Ring(-.11f,0,0,4.01f,4.28f),
                    new Ring(2,sign*.1f,0,4.11f,4.37f),new Ring(end,sign*(.1f+flare*.48f),0,4.04f+flare,4.28f+flare));
                thigh.box(shade(main,.72f),0,.35f,0,4.17f,.82f,4.48f);
                if(style.shortLeg()){
                    thigh.box(accent,sign*(.12f+flare*.48f),end-.26f,0,4.16f+flare,.46f,4.39f+flare);
                    if(style.pleats())for(int j=0;j<3;j++)thigh.box(shade(main,.7f),sign*(j*1.38f-.93f),3,-2.44f,.28f,4.53f,.22f);
                }else{
                    var calf=parts[CALF*2+side]=new Cloth();
                    calf.box(main,0,1.61f,0,4.04f,3.51f,4.2f);
                    calf.box(style==RESCUE?accent:shade(main,.79f),0,1.39f,0,4.13f,.56f,4.33f);
                    calf.box(shade(main,1.13f),0,2.78f,0,4.1f,.38f,4.32f);
                    parts[SEAT*2]=seat(main);
                    parts[KNEE*2+side]=bend(shade(main,.92f),0,4.16f,4.4f,1.35f);
                }
                if(style.pleats()){
                    // Overlapping pleats bridge the two animated legs at rest.
                    for(int dir:new int[]{-1,1}){
                        thigh.box(main,-sign*1.94f,2.94f,dir*2.24f,2.18f,5.16f,.41f);
                        thigh.box(shade(main,.69f),-sign*1.56f,2.95f,dir*2.47f,.34f,4.72f,.19f);
                        thigh.box(accent,-sign*1.91f,5.36f,dir*2.32f,2.25f,.46f,.41f);
                    }
                }
                if(style==TACTICAL||style==FOREST||style==UTILITY||style==COURIER||style==DUNE||style==NIGHTFALL||style==PATROL){
                    thigh.box(shade(main,.87f),sign*1.94f,3.6f,-.5f,1.31f,2.92f,3.99f);
                    thigh.box(shade(main,1.23f),sign*1.98f,2.77f,-.56f,1.41f,.71f,4.12f);
                    thigh.box(accent,sign*1.98f,2.94f,-2.67f,.36f,.34f,.13f);
                }
                if(style==PUNK || style==MOTO || style==TRACK || style==SPRINT || style==EMBER || style==TIDAL || style==LOUNGE)
                    thigh.box(accent,sign*1.51f,end*.52f,-2.18f,.26f,end-.47f,.17f);
                if(style==PUNK)for(int j=0;j<3;j++)thigh.box(j==1?INK:0xbfa5a2,0,4.3f+j*.53f,-2.22f,2.85f-j*.34f,.27f,.18f);
                if(style.ordinal()>=COURIER.ordinal()){
                    // Outer seam, slashed pockets and heel cuff.
                    int stitch=shade(main,1.34f);
                    thigh.box(stitch,sign*2.13f,end/2+.23f,.21f,.14f,end-.58f,.23f);
                    for(int j=0;j<4;j++)thigh.box(shade(main,.61f),sign*(1.63f-j*.32f),1.81f-j*.21f,-2.2f,.46f,.21f,.17f);
                    if(style==FOUNDRY || style==ARCADE || style==FESTIVAL)
                        thigh.box(style==FESTIVAL?accent:shade(main,.63f),sign*.48f,end-1.31f,-2.29f,2.78f,1.64f,.3f);
                    if(style==METRO || style==KITCHEN){
                        for(int j=0;j<4;j++)thigh.box(stitch,j*.87f-1.32f,3.42f,-2.21f,.11f,5.14f,.08f);
                        if(style==KITCHEN)for(int j=0;j<5;j++)thigh.box(stitch,0,1.51f+j*.94f,-2.23f,3.74f,.15f,.08f);
                    }
                    if(!style.shortLeg()){
                        var calf=parts[CALF*2+side];
                        calf.box(style==DENIM?0x97b3c8:shade(main,.79f),0,2.48f,0,4.21f,.72f,4.45f);
                        calf.box(stitch,0,2.2f,-2.26f,3.78f,.1f,.07f);
                    }
                }
                if(style.winter()){
                    thigh.box(shade(main,.76f),0,5.19f,-2.12f,3.58f,1.85f,.64f);
                    thigh.box(style==NIGHTFALL?accent:shade(main,1.3f),0,4.47f,-2.49f,3.17f,.16f,.14f);
                }
                if(side==0){
                    var yoke=parts[YOKE*2]=new Cloth();
                    yoke.box(main,0,15,0,8.87f,6.43f,6.95f);
                    yoke.box(INK,0,12.39f,0,9,1.28f,7.09f);
                    yoke.box(accent,0,12.4f,-3.59f,1.72f,.94f,.16f);
                }
            }
            if(slot==3){
                var foot=parts[CALF*2+side]=new Cloth();
                boolean boot=style.boot(),lace=style!=CLINIC&&style!=LOUNGE&&style!=COAST&&style!=STORM&&style!=ACADEMY;
                float h=boot?3.48f:2.19f;
                foot.box(main,0,5.32f-h/2,0,boot?4.21f:3.99f,h,boot?4.48f:4.28f);
                foot.box(main,0,4.59f,-1.82f,4.04f,1.63f,3.04f);
                foot.box(boot?INK:LIGHT,0,5.58f,-.62f,4.15f,style==PUNK?1.39f:.9f,5.68f);
                foot.box(accent,0,5.56f-h,0,boot?4.3f:4.07f,.49f,boot?4.54f:4.34f);
                if(style.ordinal()>=COURIER.ordinal()){
                    foot.box(shade(main,.59f),0,4.41f,2.17f,3.54f,1.39f,.45f);
                    foot.box(shade(main,1.27f),0,4.04f,-2.89f,3.55f,.38f,1.08f);
                    if(boot){
                        foot.box(INK,0,5.93f,1.08f,4.03f,.42f,2.27f);
                        for(int j=0;j<3;j++)foot.box(INK,0,5.99f,-1.02f-j*.92f,4.06f,.28f,.47f);
                    }
                }
                if(style==DUNE || style==CABANA){
                    foot.box(accent,0,4.35f,-2.67f,4.2f,.98f,.52f);
                    foot.box(INK,0,3.74f,-1.51f,4.21f,.45f,1.03f);
                    lace=false;
                }
                if(style.winter()){
                    foot.box(accent,0,1.93f,0,4.46f,.85f,4.69f);
                    foot.box(INK,0,4.67f,-3.19f,4.18f,.94f,.57f);
                }
                if(lace)for(int j=0;j<(boot?4:2);j++)foot.box(boot?shade(accent,.83f):LIGHT,0,3.66f-j*.42f,-2.36f,2.23f,.21f,.32f);
                if(style==UTILITY||style==RESCUE||style==VARSITY||style==TRACK)
                    foot.box(boot?INK:LIGHT,0,4.87f,-3.1f,3.98f,.81f,.72f);
            }
        }
        return parts;
    }
    // The front changes depth across the chest, then tapers into the waist.
    // Open fronts and stitching follow the same cross sections as the fabric.
    // Elliptical front profile under tension. The two arcs blend at the sternum.
    static float profile(float x,float y,boolean fitted){
        if(!fitted)return 0;
        float a=Math.abs(x);
        float t=(y-4.11f)/(y<4.11f?3.32f:2.37f);
        float falloff=Math.max(0,1-t*t);
        float side=Math.clamp((3.24f-a)/1.88f,0f,1f);
        float arc=a<1.36f?.77f+.23f*(float)Math.sin(a*1.155f):side*(1.54f-.54f*side);
        return 1.43f*falloff*falloff*arc;
    }
    private static float bust(float y,boolean fit){
        return profile(.66f,y,fit)*.91f;
    }
    private static void panel(Cloth c,int rgb,float x,float w,float depth,float bottom,boolean fit){
        var surface=c.color(rgb);
        surface.loft(11,new Ring(.16f,x,0,w,depth),
                new Ring(1.52f,x,-bust(1.52f,fit)/2,w,depth+bust(1.52f,fit)),
                new Ring(3.53f,x,-bust(3.53f,fit)/2,w,depth+bust(3.53f,fit)),
                new Ring(4.61f,x,-bust(4.61f,fit)/2,w,depth+bust(4.61f,fit)),
                new Ring(6.79f,x,0,w-.16f,depth-.07f),
                new Ring(bottom,x,0,w+.13f,depth+.16f));
    }
    // Extra structure on the second collection. Keep trims at the same height
    // as the contoured cloth so insignia and seams stay visible on both fits.
    private static void finish(Cloth c,Style style,int main,int accent,boolean coat,boolean fit,float bottom){
        int dark=shade(main,.68f),edge=shade(main,1.16f);
        boolean apron=style==BOTANIC || style==FOUNDRY;
        if(coat){
            if(apron){
                panel(c,main,0,6.5f,5.08f,12.51f,fit);
                c.box(dark,0,7.81f,0,7.19f,.9f,5.43f);
                c.box(accent,0,7.83f,-2.86f,1.24f,.68f,.19f);
                c.box(dark,0,9.99f,-2.77f,4.79f,2.91f,.47f);
                c.box(edge,0,10.14f,-2.99f,4.49f,2.22f,.26f);
                for(int i=-1;i<=1;i++)c.box(accent,i*1.72f,10.21f,-3.17f,.085f,2.34f,.13f);
                c.box(style==BOTANIC?0xb8cd75:0xadbac7,-1.31f,8.84f,-2.99f,.43f,1.3f,.19f);
            }
            if(style==SUMMIT){
                for(int i=0;i<5;i++){
                    float y=1.46f+i*1.87f;
                    c.box(dark,0,y,2.76f,7.62f,.19f,.29f);
                    for(int s:new int[]{-1,1}){
                        float z=-2.79f-bust(y,fit);
                        c.box(edge,1.99f*s,y,z,3.49f,1.56f,.4f);
                        c.box(dark,1.99f*s,y+.79f,z+.08f,3.44f,.18f,.22f);
                    }
                }
                c.box(dark,0,.08f,0,7.93f,1.6f,5.87f);
            }
            if(style==KITCHEN){
                for(int s:new int[]{-1,1})for(int j=0;j<5;j++){
                    float y=1.51f+1.68f*j;
                    c.box(INK,s*1.41f,y,-2.81f-bust(y,fit),.31f,.32f,.22f);
                }
                c.box(INK,0,9,0,8.01f,.92f,5.62f);
            }
            if(style==BALLET){
                for(int s:new int[]{-1,1})for(int i=0;i<12;i++){
                    float y=1.54f+i*.6f;
                    c.box(main,s*(1.79f-.19f*i),y,-2.63f-bust(y,fit),1.09f,.89f,.23f);
                    c.box(accent,s*(1.35f-.19f*i),y,-2.82f-bust(y,fit),.3f,.72f,.24f);
                }
                c.box(accent,0,8.54f,0,7.95f,.89f,5.52f);
            }
            for(int s:new int[]{-1,1}){
                if(style==FLIGHT){
                    c.box(accent,2.53f*s,.54f,.09f,3.34f,2.05f,6.09f);
                    c.box(accent,2.73f*s,bottom-.4f,0,2.71f,1.08f,5.62f);
                    c.box(accent,0,.48f,2.62f,7.66f,2.33f,1.58f);
                }
                if(style==DENIM || style==PATROL || style==EXPEDITION || style==COURIER){
                    float z=-2.75f-bust(4,fit);
                    c.box(dark,2.72f*s,4.1f,z,1.98f,2.14f,.43f);
                    c.box(edge,2.72f*s,3.57f,z-.21f,2.04f,.82f,.28f);
                    c.box(accent,2.72f*s,3.74f,z-.39f,.26f,.24f,.15f);
                    c.box(edge,2.6f*s,5,2.76f,.16f,9.08f,.12f);
                    for(int j=0;j<6;j++)c.box(accent,1.64f*s,1.91f+j*1.08f,-2.81f-bust(1.91f+j*1.08f,fit),.11f,.57f,.17f);
                }
                if(style==NIGHT || style==METRO){
                    c.box(dark,2.79f*s,8.54f,0,2.69f,1.02f,5.71f);
                    c.box(accent,2.36f*s,8.54f,-2.91f,.65f,.59f,.23f);
                    for(int j=0;j<4;j++)c.box(accent,2.11f*s,3.6f+j*1.27f,-2.84f-bust(3.6f+j*1.27f,fit),.26f,.29f,.25f);
                }
                if(style==FESTIVAL)for(int j=0;j<6;j++)
                    c.box(j%2==0?accent:dark,s*(1.73f+j*.41f),9.32f,-2.47f,.26f,2.58f-j%3*.35f,.21f);
                if(style==ARCADE || style==COURIER || style==MARINA || style==VELO){
                    c.box(accent,0,3.19f,2.93f,7.91f,.6f,.19f);
                    c.box(dark,0,4.07f,2.93f,7.91f,.28f,.2f);
                    c.box(accent,s*2.74f,4.04f,-2.82f-bust(4.04f,fit),2.42f,.5f,.24f);
                }
            }
        }else{
            if(style==METRO || style==NIGHT || style==SUMMIT)
                c.box(dark,0,-.04f,0,4.9f,1.57f,4.43f);
            if(style==ARCADE || style==PATROL || style==BOTANIC){
                String[] mark=style==ARCADE?new String[]{"0110110","1111111","1111111","0111110","0011100","0001000"}:
                        style==PATROL?new String[]{"0001000","0111110","0111110","0111110","0011100","0001000"}:
                        new String[]{"0000011","0000111","1101110","1111000","0011000","0001000"};
                for(int j=0;j<6;j++)for(int i=0;i<7;i++)if(mark[j].charAt(i)=='1'){
                    float y=2.67f+j*.43f;
                    c.box(style==ARCADE?0xff669b:style==BOTANIC?0x51754e:accent,(i-3)*.42f,y,-2.24f-bust(y,fit),.43f,.45f,.23f);
                }
            }
            if(style==MARINA || style==VELO || style==COURIER){
                for(int j=0;j<5;j++){
                    float y=2.03f+j*1.37f;
                    c.box(accent,0,y,-2.18f-bust(y,fit),6.47f,.4f,.26f);
                    c.box(accent,0,y,2.15f,6.55f,.41f,.22f);
                }
            }
            if(style==FLIGHT || style==SUMMIT || style==EXPEDITION)
                for(int j=0;j<7;j++){
                    float y=.76f+j*.54f;
                    c.box(dark,0,y,-2.22f-bust(y,fit),.35f,.61f,.25f);
                    if(j%2==1)c.box(accent,0,y,-2.43f-bust(y,fit),.18f,.19f,.14f);
                }
        }
    }
    private static void seasonal(Cloth c,Style s,int main,int a,boolean fit,float bottom){
        int dark=shade(main,.65f),lit=shade(main,1.17f);
        if(s.summer()){
            for(int k:new int[]{-1,1}){
                float x=k*2.68f;
                // Rolled placket, piping and snap closures.
                for(int j=0;j<9;j++){
                    float y=1.06f+j*(bottom-1.58f)/8;
                    c.box(s==SPRINT?a:dark,1.52f*k,y,-2.69f-bust(y,fit),.22f,1.11f,.2f);
                    if(k==1 && j%2==1)c.box(LIGHT,1.57f,y,-2.85f-bust(y,fit),.22f,.22f,.14f);
                }
                if(s==HIBISCUS || s==CITRUS){
                    for(int j=0;j<3;j++){
                        float y=2.52f+j*2.22f+k*.27f,xx=x+.27f*(j%2==0?1:-1);
                        float z=-2.85f-bust(y,fit);
                        c.box(LIGHT,xx,y,z,1.13f,.37f,.21f);
                        c.box(LIGHT,xx,y,z,.39f,1.16f,.23f);
                        c.box(s==CITRUS?0xe47c31:a,xx,y,z-.14f,.4f,.4f,.14f);
                    }
                }else if(s==CABANA || s==SORBET){
                    for(int j=0;j<3;j++)for(int l=0;l<8;l++){
                        float y=.82f+l*(bottom-1.1f)/8;
                        c.box(a,k*(2+j*.65f),y,-2.69f-bust(y,fit),.17f,1.37f,.15f);
                    }
                }else if(s==DUNE || s==TIDAL || s==BOARDWALK){
                    float z=-2.82f-bust(4,fit);
                    c.box(dark,x,4,z,1.82f,1.63f,.42f);
                    c.box(lit,x,3.57f,z-.27f,1.96f,.71f,.29f);
                    c.box(a,x,3.7f,z-.47f,.3f,.3f,.16f);
                }else for(int j=0;j<3;j++)c.box(a,x,3.15f+j*.51f,-2.84f-bust(3.15f+j*.51f,fit),1.85f,.25f,.19f);
                c.box(a,x,bottom-.49f,2.77f,2.29f,.17f,.13f);
            }
        }else{
            boolean fuzzy=s==BOREAL || s==NORTHERN || s==MULBERRY;
            int rim=fuzzy?a:dark;
            c.color(rim).loft(11,new Ring(-1.04f,0,.46f,7.47f,5.56f),
                new Ring(-.41f,0,.21f,8.55f,6.45f),new Ring(.85f,0,0,8.11f,5.92f));
            if(fuzzy)for(int j=-5;j<=5;j++)
                c.box(j%2==0?a:shade(a,.87f),.68f*j,.49f+.17f*(j%2),-2.97f,.75f,1.18f,.57f);
            if(s.quilted()){
                for(int j=0;j<6;j++){
                    float y=.81f+j*(bottom-1.06f)/6,dy=(bottom-1.06f)/6;
                    c.color(j%2==0?main:lit).loft(11,new Ring(y,0,-bust(y,fit)/2,7.96f,5.39f+bust(y,fit)),
                        new Ring(y+dy*.48f,0,-bust(y+dy*.48f,fit)/2,8.46f,6.17f+bust(y+dy*.48f,fit)),
                        new Ring(y+dy-.07f,0,-bust(y+dy,fit)/2,8.02f,5.46f+bust(y+dy,fit)));
                }
            }
            if(s==EMBER || s==POLAR){
                for(int j=0;j<4;j++)for(int k:new int[]{-1,1}){
                    float y=2.43f+j*.43f;
                    c.box(j==0?a:s==EMBER?INK:LIGHT,k*(3.44f-j*.94f),y,-2.88f-bust(y,fit),1.09f,1.18f,.43f);
                }
                c.box(dark,0,7.53f,-2.86f,6.01f,2.42f,.66f);
                c.box(lit,0,6.68f,-3.22f,6.19f,.86f,.41f);
                c.box(a,0,6.84f,-3.5f,1.16f,.37f,.13f);
            }
            if(s!=NORTHERN){
                for(int j=0;j<14;j++){
                    float y=.82f+j*(bottom-.92f)/14;
                    c.box(dark,0,y,-3.16f-bust(y,fit),s==TUNDRA?.72f:.32f,1.06f,.23f);
                    if(s==TUNDRA && j%3==1){
                        c.box(INK,0,y,-3.28f,3.08f,.39f,.33f);
                        c.box(a,.63f,y,-3.54f,1.28f,.51f,.35f);
                    }
                }
                c.box(a,0,1.66f,-3.63f,.43f,1.2f,.31f);
            }
            for(int k:new int[]{-1,1}){
                if(s==NIGHTFALL || s==BOREAL){
                    c.box(dark,k*2.37f,4.15f,-2.87f-bust(4,fit),2.1f,1.65f,.46f);
                    c.box(a,k*2.37f,3.86f,-3.13f-bust(4,fit),1.75f,.26f,.12f);
                }
                c.box(rim,k*2.57f,bottom-.12f,0,3.15f,.57f,5.88f);
                if(s.quilted())c.box(dark,k*2.69f,bottom-1.89f,-3.16f,1.82f,1.57f,.4f);
            }
        }
    }
    private static void top(Cloth c,Style style,int main,int accent,boolean coat,boolean fit){
        float bottom=coat?switch(style){
            case CLINIC,RANCH,LOUNGE,STORM,NIGHT,METRO,FOUNDRY,BOTANIC -> 12.46f;
            case PUNK,UTILITY,TACTICAL,FESTIVAL,BALLET,FLIGHT -> 8.63f;
            default ->10.51f;
        }:10.42f;
        int shade=shade(main,.67f),shine=shade(main,1.22f);
        boolean tailored=style.ordinal()>=COURIER.ordinal() && !style.summer() && !style.winter();
        if(coat && (style.summer() || style.winter())){
            bottom=style.cropped()?7.43f:style==SPRINT?8.29f:style==BOREAL || style==TUNDRA || style==MULBERRY || style==NIGHTFALL?12.39f:10.53f;
            seasonal(c,style,main,accent,fit,bottom);
        }
        if(tailored)finish(c,style,main,accent,coat,fit,bottom);
        if(coat){
            if(style.closed()){
                panel(c,main,0,7.83f,5.19f,bottom,fit);
                c.box(shade,0,1.21f,2.67f,7.6f,3.95f,2.23f);
                c.box(style==ALPINE?accent:shine,0,.19f,0,7.87f,1.59f,5.4f);
                for(int j=0;j<10;j++)c.box(shade,0,j+1,-2.68f-bust(j+1,fit),.28f,1.09f,.25f);
                c.box(accent,0,7.03f,0,7.96f,.64f,5.37f);
                if(style==ALPINE)for(int j=0;j<4;j++)c.box(shade,0,2.2f+j*1.95f,-2.61f-bust(2.2f+j*1.95f,fit),7.2f,.19f,.32f);
            }else{
                c.box(main,0,bottom/2,2.13f,7.73f,bottom,1.18f);
                c.box(shade,0,bottom-.26f,2.19f,7.91f,.61f,1.26f);
                for(int s:new int[]{-1,1}){
                    float x=s*2.72f;
                    panel(c,main,x,2.47f,5.21f,bottom,fit);
                    c.box(shade,x,bottom-.22f,0,2.68f,.64f,5.47f);
                    if(style!=FOUNDRY && style!=BOTANIC && style!=BALLET)for(int j=0;j<5;j++){
                        float y=.54f+j*.59f;
                        c.box(style==TAILORED?INK:accent,s*(1.22f+j*.18f),y,-2.73f-bust(y,fit),.82f,.74f,.31f);
                    }
                    if(style==PUNK||style==MOTO)for(int j=0;j<5;j++)
                        c.box(0xc6c2be,s*1.85f,3.36f+j*.92f,-2.74f-bust(3.36f+j*.92f,fit),.28f,.28f,.19f);
                    if(style==UTILITY){
                        c.box(accent,x,4,-3.37f,1.03f,2.97f,.31f);
                        c.box(accent,x,7.15f,0,2.56f,.67f,5.49f);
                        c.box(accent,s*2.5f,4.01f,2.81f,1.07f,7.12f,.19f);
                    }
                }
            }
            for(int s:new int[]{-1,1}){
                float y=bottom-2.04f;
                c.box(shade,s*2.82f,y,-2.79f,1.83f,1.91f,.42f);
                c.box(shine,s*2.82f,y-.61f,-2.94f,1.93f,.57f,.32f);
                if(style==FOREST||style==TACTICAL||style==CLINIC){
                    c.box(shade,s*2.79f,4.19f,-2.74f-bust(4.1f,fit),1.79f,1.54f,.44f);
                    c.box(shine,s*2.79f,3.71f,-2.91f-bust(3.71f,fit),1.86f,.48f,.36f);
                }
            }
            if(style==CLINIC||style==ACADEMY||style==VARSITY){
                float z=-3.17f-bust(4,fit);
                c.box(accent,2.75f,4,z,1.23f,.43f,.21f);
                c.box(accent,2.75f,4,z,.43f,1.23f,.23f);
            }
            return;
        }
        boolean tank=style==HIBISCUS || style==CITRUS || style==SPRINT || style==DUNE || style==CABANA || style==COAST || style==MOTO || style==DENIM || style==FESTIVAL || style==BALLET;
        if(tank){
            // A cut edge across the front panel, with the side seams held at the same
            // place for both builds. Each strip has independent normals and top binding.
            c.box(main,0,5.52f,0,6.56f,5.65f,3.97f);
            for(int s:new int[]{-1,1})c.box(main,s*2.65f,1.53f,0,1.31f,2.67f,4.02f);
            c.box(main,0,1.54f,1.91f,6.42f,2.57f,.34f);
            float[] columns={-3.31f,-2.59f,-1.92f,-1.39f,-.72f,0,.72f,1.39f,1.92f,2.59f,3.31f};
            float[] levels={0,.18f,3.11f,3.78f,4.38f,5.08f,5.92f,6.78f,7.89f,8.38f};
            var grid=new org.joml.Vector3f[columns.length][levels.length];
            for(int i=0;i<columns.length;i++){
                float x=columns[i],a=Math.abs(x);
                float edge=Math.max(.22f,2.67f-a*1.17f);
        
                for(int j=0;j<levels.length;j++){
                    float y=j<2?edge+levels[j]:levels[j];
                    float depth=2.06f+profile(x,y,fit)+.06f*(1-a/3.32f);
                    grid[i][j]=new org.joml.Vector3f(x,y,-depth);
                    if(i>0 && j==0){
                        var left=grid[i-1][0];
                        var right=grid[i][0];
                        c.color(accent).quad(11,new org.joml.Vector3f(left.x,left.y,-1.71f),left,right,new org.joml.Vector3f(right.x,right.y,-1.71f));
                    }
                    if(i>0 && j>0)c.color(j==1?accent:main).quad(11,grid[i-1][j-1],grid[i-1][j],grid[i][j],grid[i][j-1]);
                }
            }
            c.box(shade,0,8.39f,0,6.73f,.43f,4.28f);
            return;
        }
        panel(c,main,0,6.72f,4.21f,bottom,fit);
        c.box(shade,0,10.24f,0,6.98f,.58f,4.47f);
        c.box(shade,0,.51f,-2.12f,3.24f,.73f,.31f);
        if(style.winter()){
            c.box(shade,0,0,0,6.91f,1.34f,4.81f);
            for(int j=0;j<3;j++){
                float y=2.79f+j*.91f;
                c.box(j==1?accent:shade,0,y,-2.26f-bust(y,fit),6.71f,.29f,.24f);
            }
            if(style==BOREAL || style==MULBERRY || style==TUNDRA)for(int j=-4;j<=4;j++)
                c.box(accent,j*.69f,3.22f,-2.45f-bust(3.22f,fit),.32f,.59f,.29f);
        }else if(style.summer()){
            for(int j=0;j<3;j++)c.box(accent,0,3.23f+j*.6f,-2.34f-bust(3.23f+j*.6f,fit),3.71f-j*.72f,.31f,.27f);
        }else if(style==TAILORED || style==ACADEMY){
            for(int j=0;j<(style==ACADEMY?4:8);j++){
                float y=1+j*.92f;
                c.box(accent,0,y,-2.28f-bust(y,fit),j==0?1.14f:.72f,1.08f,.38f);
            }
            if(style==ACADEMY)c.box(accent,0,1.32f,-2.36f,2.69f,1.17f,.31f);
        }else if(style==RANCH||style==STORM||style==ALPINE){
            for(int j=0;j<6;j++){
                float y=1.42f+1.51f*j;
                c.box(style==RANCH?shade:accent,0,y,-2.17f-bust(y,fit),6.53f,.38f,.24f);
                if(style==RANCH)for(int s:new int[]{-1,1})
                    c.box(INK,s*1.87f,y,-2.18f-bust(y,fit),.36f,1.61f,.2f);
            }
        }else if(style==PUNK||style==LOUNGE||style==TRACK||style==VARSITY){
            String[] art=switch(style){
                case PUNK -> new String[]{"01110","11111","10101","01110","01010"};
                case LOUNGE -> new String[]{"00100","11111","01110","01010","10001"};
                case TRACK -> new String[]{"10111","10001","10010","10100","10100"};
                default -> new String[]{"10001","10001","01010","01010","00100"};
            };
            for(int y=0;y<5;y++)for(int x=0;x<5;x++)if(art[y].charAt(x)=='1'){
                float h=2.96f+y*.55f;
                c.box(accent,(x-2)*.53f,h,-2.19f-bust(h,fit),.56f,.58f,.19f);
            }
        }else if(style==TACTICAL){
            for(int i=0;i<15;i++){
                float y=1.61f+(i*17%23)*.33f;
                c.box(i%2==0?shade:accent,((i*7)%11-5)*.48f,y,-2.15f-bust(y,fit),1.39f,.64f,.25f);
            }
        }else if(!tailored || style==KITCHEN || style==FOUNDRY){
            c.box(shade,1.83f,4.34f,-2.16f-bust(4.34f,fit),1.85f,1.61f,.19f);
            c.box(accent,1.83f,3.63f,-2.32f-bust(3.63f,fit),1.91f,.35f,.18f);
            for(int j=0;j<3;j++)c.box(shine,0,1.4f+j*.99f,-2.24f-bust(1.4f+j*.99f,fit),.24f,.22f,.19f);
        }
    }
}
