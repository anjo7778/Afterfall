package dev.afterfall.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.afterfall.client.RoxyModel.Ring;
import dev.afterfall.SurvivorLook;
import dev.afterfall.client.RoxyModel.Surface;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Vector3f;
import static net.minecraft.util.Mth.*;

/** Roxy's hair, modelled as broad tapered locks after docs/reference/roxy-concept.png.
 * Built once. Loose locks are displaced per vertex by the wearer's hair chains. */
final class Sculpt {
    private Sculpt(){}
    interface Deform { void apply(Vector3f v); }
    private static final int BASE=0x342b2f,ALT=0x3d3337,LIGHT=0x4a3e42,DEEP=0x251e22,CLIP=0xf4eef2;
    private static final int[] TONES={BASE,ALT,BASE,LIGHT,DEEP,ALT};
    private static final Vector3f X=new Vector3f(1,0,0);
    static final float TIE_X=-2.0f,TIE_Y=-7.7f,TIE_Z=3.7f;
    // Shapes last. Their builders read the constants above.
    private static final Tailoring.Cloth CAP=cap(),FRINGE=fringe(),SIDES=sides(),TAIL=tail();

    /** One lock. Each knot is x,y,z,width,depth. across is the direction of its flat side. */
    private static void lock(Tailoring.Cloth c,int color,Vector3f across,float[]... knots){
        c.color(color).lock(11,across,knots);
    }
    private static float[] k(float... v){return v;}

    private static Tailoring.Cloth cap(){
        var c=new Tailoring.Cloth();
        // A continuous shell stops the scalp showing between the locks from any angle.
        c.color(DEEP).loft(11,new Ring(-9.02f,0,.35f,6.3f,6.2f),new Ring(-8.45f,0,.25f,8.35f,8.2f),
                new Ring(-5.55f,0,.3f,8.75f,8.45f));
        c.color(DEEP).loft(11,new Ring(-5.6f,0,2.05f,8.7f,5),new Ring(-1.9f,0,2.2f,8.35f,4.85f),new Ring(-.55f,0,2.35f,7.3f,3.9f));
        // Crown locks sweep from the hairline to the tie.
        for(int i=0;i<7;i++){
            float x=(i-3)*1.24f,rise=.16f*(i%2)-.045f*(i-3)*(i-3);
            lock(c,TONES[i%6],X,k(x*1.02f,-7.9f-rise*.4f,-4.35f,1.42f,.9f),k(x,-9.28f-rise,-2.7f,1.44f,.95f),
                    k(x*.94f,-9.55f-rise,.2f,1.42f,.95f),k(x*.72f-.2f,-9.18f-rise,2.7f,1.3f,.95f),k(x*.45f-1.1f,-8.2f,4.1f,1.05f,.9f));
        }
        for(int s:new int[]{-1,1}){
            var side=new Vector3f(0,0,1);
            // Temple to tie, pulled back over the ear.
            for(int i=0;i<3;i++){
                float y=-8.15f+i*1.32f;
                lock(c,TONES[(i*2+(s>0?1:0))%6],new Vector3f(0,1,0),k(s*4.12f,y+.1f,-3.5f,1.36f,.8f),k(s*(4.55f+.08f*i),y+.35f,-.8f,1.44f,.8f),
                        k(s*(4.4f-.05f*i),y+.25f,2.1f,1.4f,.8f),k(s*2.7f,y+.1f-.25f*i,4.45f,1.15f,.8f));
            }
            // Short layers behind the ear with broken ends.
            for(int i=0;i<3;i++){
                float z=.55f+i*1.5f,len=(i==1?-.05f:-.75f)+(s>0?.35f:0);
                lock(c,TONES[(i+(s>0?3:1))%6],side,k(s*4.2f,-5.1f,z,1.5f,.85f),k(s*4.55f,-2.9f,z+.15f,1.45f,.9f),k(s*4.32f,len,z+.35f,.8f,.55f));
            }
        }
        // Nape.
        for(int i=0;i<6;i++){
            float x=(i-2.5f)*1.38f,end=(i%2==0?.55f:-.2f)-.09f*Math.abs(i-2.5f);
            lock(c,TONES[(i+2)%6],X,k(x*.96f,-7.4f,4.15f,1.5f,.85f),k(x*1.02f,-4.4f,4.75f,1.52f,.95f),
                    k(x,-1.7f,4.6f,1.42f,.9f),k(x*.94f,end,4.25f,.85f,.55f));
        }
        return c;
    }
    private static Tailoring.Cloth fringe(){
        var c=new Tailoring.Cloth();
        // x at the root, x at the tip, tip height. The long centre lock falls between the eyes.
        float[][] f={{-3.35f,-3.15f,-3.95f,1.3f},{-2.2f,-2.05f,-4.55f,1.35f},{-1.0f,-.95f,-4.05f,1.3f},
                {.05f,.22f,-1.95f,1.22f},{1.2f,1.42f,-4.35f,1.35f},{2.35f,2.6f,-4.05f,1.35f},{3.4f,3.5f,-3.5f,1.2f}};
        for(int i=0;i<f.length;i++){
            float[] b=f[i];
            float mid=(b[2]-7.6f)*.5f,out=i%2==0?-.18f:0;
            lock(c,TONES[(i+1)%6],X,k(b[0]*.94f,-8.75f,-3.35f,1.4f,1),k(b[0],-7.75f,-4.42f+out,1.5f,.85f),
                    k((b[0]+b[1])*.5f,mid,-4.62f+out,b[3],.72f),k(b[1],b[2]-.55f,-4.5f+out,b[3]*.72f,.6f),k(b[1]+.12f,b[2],-4.38f+out,.34f,.42f));
        }
        // Two clips above her left eye.
        for(int i=0;i<2;i++){
            float y=-6.15f+i*.92f;
            c.color(CLIP).lock(11,new Vector3f(0,1,0),k(2.35f,y+.13f,-5.16f,.42f,.26f),k(4.0f,y-.12f,-5.12f,.42f,.26f));
        }
        return c;
    }
    private static Tailoring.Cloth sides(){
        var c=new Tailoring.Cloth();
        for(int s:new int[]{-1,1}){
            var side=new Vector3f(.35f*s,0,1).normalize();
            lock(c,s<0?ALT:BASE,side,k(s*3.95f,-7.6f,-3.35f,1.5f,.9f),k(s*4.32f,-4.9f,-3.55f,1.55f,.9f),
                    k(s*4.28f,-1.9f,-3.45f,1.35f,.85f),k(s*4.1f,.75f,-3.2f,.55f,.45f));
            lock(c,s<0?DEEP:LIGHT,side,k(s*4.2f,-7.1f,-2.2f,1.35f,.8f),k(s*4.6f,-4.6f,-2.2f,1.25f,.8f),
                    k(s*4.52f,-2.3f,-2.1f,.95f,.65f),k(s*4.35f,-.9f,-1.95f,.35f,.35f));
        }
        return c;
    }
    private static Tailoring.Cloth tail(){
        var c=new Tailoring.Cloth();
        float x=TIE_X,y=TIE_Y,z=TIE_Z;
        c.color(0x1b1619).lock(11,X,k(x*.8f,y-.35f,z-.7f,2.5f,2.3f),k(x,y-.7f,z+.75f,2.25f,2.1f));
        // Fan of stiff, blunt locks. Angle around the tie, arch, reach and drop.
        float[][] fan={{-1.95f,1.7f,4.2f,4.6f},{-1.5f,2.6f,5.2f,6.2f},{-1.02f,3.1f,5.6f,7.6f},{-.55f,3.2f,5.5f,8.4f},
                {-.08f,2.8f,5.0f,7.6f},{.42f,2.1f,4.3f,5.9f},{-1.25f,1.3f,4.2f,7.2f},{-.32f,1.4f,4.0f,8.3f},{.2f,.9f,3.3f,6.4f},{-1.75f,.5f,3.2f,5.7f}};
        for(int i=0;i<fan.length;i++){
            float[] f=fan[i];
            float dx=sin(f[0]),dz=cos(f[0]);
            var across=new Vector3f(dz,0,-dx);
            float w=i<6?1.75f:1.5f;
            lock(c,TONES[(i*2+1)%6],across,
                    k(x+dx*.4f,y-.5f,z+.5f+dz*.4f,w*.75f,1.15f),
                    k(x+dx*f[2]*.42f,y-.5f-f[1],z+.6f+dz*f[2]*.42f,w,1.35f),
                    k(x+dx*f[2]*.82f,y-f[1]*.62f+f[3]*.12f,z+.6f+dz*f[2]*.82f,w*1.04f,1.4f),
                    k(x+dx*f[2]*1.02f,y+f[3]*.55f-f[1]*.3f,z+.6f+dz*f[2]*1.02f,w*.86f,1.15f),
                    k(x+dx*f[2]*.96f,y+f[3]-f[1]*.3f,z+.55f+dz*f[2]*.96f,.42f,.42f));
        }
        return c;
    }

    /** Displace the tail in head space. Gravity keeps pulling down when the head tips. */
    private static Deform swing(Motion mo,float pitch,float roll){
        if(mo==null)return null;
        float p=mo.partial;
        return v->{
            float dx=v.x-TIE_X,dy=v.y-TIE_Y,dz=v.z-TIE_Z;
            float t=clamp((sqrt(dx*dx+dy*dy+dz*dz)-.9f)*.125f,0,1);
            float hang=-pitch*.72f*t,tip=-roll*.72f*t;
            float c=cos(hang),s=sin(hang);
            float y=dy*c-dz*s,z=dy*s+dz*c;
            float c2=cos(tip),s2=sin(tip);
            float x=dx*c2-y*s2;y=dx*s2+y*c2;
            float back=mo.hairBack.sample(t,p),rise=mo.hairLift.sample(t,p);
            v.set(TIE_X+x+mo.hairSide.sample(t,p)*1.25f,TIE_Y+y-rise*1.25f-Math.max(0,back)*.42f,TIE_Z+Math.max(-.6f,z+back*1.05f));
        };
    }
    private static Deform loose(Motion mo){
        if(mo==null)return null;
        float p=mo.partial;
        return v->{
            float t=clamp((v.y+6.4f)*.13f,0,1);
            t*=t;
            v.x+=mo.hairSide.sample(t,p)*.34f;
            v.y-=Math.max(0,mo.hairLift.sample(t,p))*.22f;
            // Locks beside the face blow back along the cheek but never into it.
            v.z+=clamp(mo.hairBack.sample(t,p),-.4f,2)*.26f;
        };
    }
    private static Deform brush(Motion mo){
        if(mo==null)return null;
        float p=mo.partial;
        return v->{
            float t=clamp((v.y+7)*.17f,0,1);
            v.x+=mo.hairSide.sample(t,p)*.17f*t;
            v.y-=Math.max(0,mo.hairLift.sample(t,p))*.13f*t;
        };
    }
    // The rig owns no per-person mutable geometry. Cache each cut once,
    // then sample only the current wearer's motion when drawing its tips.
    private record Cut(Tailoring.Cloth crown,Tailoring.Cloth front,Tailoring.Cloth ends,Tailoring.Cloth face){}
    private static final java.util.EnumMap<SurvivorLook,Cut> CUTS=new java.util.EnumMap<>(SurvivorLook.class);

    private static Cut cut(SurvivorLook look){
        var crown=new Tailoring.Cloth();
        var front=new Tailoring.Cloth();
        var ends=new Tailoring.Cloth();
        var face=new Tailoring.Cloth();
        int hair=look.hair,shadow=SurvivorPalette.blend(hair,0,.3f);
        int shine=SurvivorPalette.blend(hair,0xffcfb1,.13f);
        boolean curls=look==SurvivorLook.EZRA || look==SurvivorLook.SAGE;
        boolean bob=look==SurvivorLook.MARA || look==SurvivorLook.IRIS;
        boolean beanie=look==SurvivorLook.NICO || look==SurvivorLook.FINN;
        boolean braids=look==SurvivorLook.JULES;
        int top=beanie?look.accent:hair;
        crown.color(top).loft(11,new Ring(-9.05f,0,.1f,6.9f,6.6f),new Ring(-8.21f,0,.1f,8.56f,8.38f),
                new Ring(-5.72f,0,.1f,8.5f,8.25f));
        crown.color(shadow).loft(11,new Ring(-6,0,2.36f,8.38f,4.12f),
                new Ring(-3.1f,0,2.36f,8.26f,4.05f),new Ring(-.91f,0,2.46f,7.96f,3.39f));
        for(int s:new int[]{-1,1}){
            crown.box(shadow,s*3.97f,-4.98f,-.36f,.55f,2.94f,6.82f);
            if(!bob)front.box(hair,s*3.71f,-4.54f,-3.38f,.56f,1.99f,1.12f);
        }
        if(curls){
            for(int i=-3;i<=3;i++)for(int j=-3;j<=3;j++){
                float radius=i*i+j*j;
                if(radius>15)continue;
                float stagger=((i+j)&1)*.29f;
                crown.box((i+2*j)%3==0?shine:hair,i*1.28f,-9.38f+.105f*radius+stagger,j*1.28f,
                        1.77f,1.93f,1.75f);
            }
            for(int i=-3;i<=3;i++)
                front.box((i&1)==0?shadow:hair,i*1.18f,-6.27f+.35f*(i&1),-3.83f,1.49f,1.63f,1.49f);
            if(look==SurvivorLook.SAGE){
                crown.box(look.accent,0,-6.93f,-4.74f,7.89f,.59f,.36f);
                crown.box(hair,0,-8.73f,4.17f,5.1f,4.83f,4.34f);
            }
        }else if(beanie){
            int brim=SurvivorPalette.blend(top,0,.23f);
            crown.box(brim,0,-6.01f,.05f,9.15f,1.62f,9.02f);
            for(int i=-4;i<=4;i++)crown.box(top,i,-6,-4.49f,.48f,1.33f,.13f);
            crown.box(0xe8dac4,2.76f,-6,-4.65f,1.38f,.91f,.16f);
            crown.box(brim,2.76f,-6,-4.76f,.71f,.27f,.11f);
            for(int i=-2;i<=2;i++)lock(front,(i&1)==0?hair:shine,X,
                    k(i*1.33f,-6.1f,-4.04f,1.62f,.78f),k(i*1.31f+.42f,-4.9f,-4.21f,.67f,.44f));
        }else if(bob){
            int dir=look==SurvivorLook.MARA?1:-1;
            for(int i=-3;i<=3;i++){
                float x=i*1.14f,tip=i==-1?-3.78f:i==3?-3.3f:-4.74f+.18f*(i&1);
                lock(front,i==-1?shine:(i&1)==0?hair:shadow,X,
                        k(dir*(x*.76f-.4f),-8.62f,-3.1f,1.54f,1.36f),
                        k(dir*x,-6.88f,-4.45f,1.62f,.98f),
                        k(dir*(x+.72f),tip,-4.43f,.48f,.45f));
            }
            for(int s:new int[]{-1,1})for(int j=0;j<5;j++){
                float z=-3.31f+j*1.53f;
                lock(ends,j==1?shine:j%2==0?hair:shadow,new Vector3f(0,0,1),
                        k(s*3.9f,-7.86f,z,1.58f,1.17f),k(s*4.45f,-4.01f,z,1.89f,1.03f),
                        k(s*4.26f,(dir==1?.69f:1.82f)-j*.17f,z+.37f,1.24f,.54f));
            }
            ends.box(shadow,0,-2.4f,3.83f,8,5.61f,1.23f);
            front.box(look.accent,-dir*3.07f,-5.8f,-5.03f,1.45f,.3f,.2f);
        }else if(braids){
            for(int i=-3;i<=3;i++)lock(crown,(i&1)==0?hair:shine,X,
                    k(i*1.21f,-6.25f,-4.21f,1.26f,.88f),k(i*1.17f,-9.31f,-1.93f,1.47f,.95f),
                    k(i*1.13f,-9.25f,2.68f,1.4f,.95f),k(i*1.13f,-6.6f,4.34f,1.28f,.9f));
            crown.box(look.accent,0,-5.98f,.12f,8.87f,1.06f,9.4f);
            for(int s:new int[]{-1,1}){
                for(int j=0;j<7;j++)ends.box((j&1)==0?hair:shadow,s*(3.66f+.3f*(j&1)),
                        -5.65f+j*1.2f,4.49f+j*.13f,1.64f-j*.079f,1.58f,1.65f);
                ends.box(look.accent,s*3.67f,1.71f,5.28f,1.24f,.52f,1.81f);
            }
        }else{
            for(int i=-3;i<=3;i++)lock(crown,i==0?shine:(i&1)==0?hair:shadow,X,
                    k(i*1.18f,-6.18f,-4.1f,1.6f,1.1f),k(i*1.08f-.36f,-8.98f,-3.81f,1.72f,1.61f),
                    k(i*.94f+.53f,-10.09f,-1.39f,1.48f,1.27f),k(i*.73f+1,-8.4f,3.74f,.79f,.75f));
            front.box(hair,0,-6.16f,-4.02f,7.7f,.75f,.6f);
        }
        if(look==SurvivorLook.COLE || look==SurvivorLook.FINN){
            face.box(shadow,0,-.21f,-3.61f,6.91f,.84f,.49f);
            for(int s:new int[]{-1,1}){
                face.box(hair,3.12f*s,-.87f,-3.7f,1.41f,1.66f,.39f);
                face.box(shadow,s*3.75f,-1.24f,-.18f,.47f,2.74f,6.95f);
            }
        }
        if(look==SurvivorLook.MARA || look==SurvivorLook.SAGE){
            for(int s:new int[]{-1,1})for(int i=0;i<4;i++)
                face.box(0x9f5a46,s*(1.42f+i*.43f),-1.66f+.23f*(i&1),-3.82f,.17f,.16f,.08f);
        }
        if(look==SurvivorLook.NICO || look==SurvivorLook.IRIS){
            int frame=0x302934;
            for(int s:new int[]{-1,1}){
                for(int i:new int[]{-1,1}){
                    face.box(frame,s*1.87f,-2.99f+i*1.23f,-4.25f,3.02f,.16f,.21f);
                    face.box(frame,s*1.87f+i*1.45f,-2.99f,-4.25f,.16f,2.49f,.21f);
                }
                face.box(frame,s*3.73f,-3.57f,-2.98f,.15f,.18f,2.7f);
                face.box(frame,s*3.54f,-3.57f,-4.24f,.61f,.18f,.24f);
            }
            face.box(frame,0,-3.17f,-4.23f,.94f,.18f,.22f);
        }
        return new Cut(crown,front,ends,face);
    }

    static void hair(PoseStack stack,VertexConsumer out,int light,int uv,ModelPart head,Motion mo,boolean covered,int tint,SurvivorLook look){
        stack.pushPose();
        head.translateAndRotate(stack);
        if(look!=null){
            var cut=CUTS.computeIfAbsent(look,Sculpt::cut);
            cut.front.draw(stack,out,light,uv,tint,brush(mo));
            cut.face.draw(stack,out,light,uv,tint,null);
            if(!covered){
                cut.crown.draw(stack,out,light,uv,tint,null);
                cut.ends.draw(stack,out,light,uv,tint,loose(mo));
            }
            stack.popPose();
            return;
        }
        FRINGE.draw(stack,out,light,uv,tint,brush(mo));
        if(!covered){
            CAP.draw(stack,out,light,uv,tint,null);
            SIDES.draw(stack,out,light,uv,tint,loose(mo));
            TAIL.draw(stack,out,light,uv,tint,swing(mo,head.xRot,head.zRot));
        }
        stack.popPose();
    }
}
