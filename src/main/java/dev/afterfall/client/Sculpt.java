package dev.afterfall.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.afterfall.client.RoxyModel.Ring;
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
    static void hair(PoseStack stack,VertexConsumer out,int light,int uv,ModelPart head,Motion mo,boolean covered,int tint){
        stack.pushPose();
        head.translateAndRotate(stack);
        FRINGE.draw(stack,out,light,uv,tint,brush(mo));
        if(!covered){
            CAP.draw(stack,out,light,uv,tint,null);
            SIDES.draw(stack,out,light,uv,tint,loose(mo));
            TAIL.draw(stack,out,light,uv,tint,swing(mo,head.xRot,head.zRot));
        }
        stack.popPose();
    }
}
