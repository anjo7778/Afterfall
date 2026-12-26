package dev.afterfall.client;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3f;
import org.joml.Matrix4f;
import net.minecraft.client.model.geom.ModelPart;

/** Wrist-local geometry in model pixels. Solve once per item model and grip.
 * Mirror the solution at the wrist for the left hand. */
final class FingerContact {
    static final String[] DIGITS={"index","middle","ring","little","thumb"};
    static final float[] LENGTH={1.73f,1.93f,1.79f,1.39f};
    static final class Box {
        final Vector3f center;
        final Vector3f[] axes;
        final float[] half;
        Box(Matrix4f frame,float x,float y,float z,float w,float h,float d){
            center=frame.transformPosition(new Vector3f(x,y,z));
            axes=new Vector3f[]{frame.transformDirection(new Vector3f(1,0,0)),frame.transformDirection(new Vector3f(0,1,0)),frame.transformDirection(new Vector3f(0,0,1))};
            half=new float[]{w*.5f,h*.5f,d*.5f};
        }
        private float extent(float x,float y,float z){
            return half[0]*Math.abs(axes[0].dot(x,y,z))+half[1]*Math.abs(axes[1].dot(x,y,z))+half[2]*Math.abs(axes[2].dot(x,y,z));
        }
        private boolean apart(Box other,float x,float y,float z){
            float norm=x*x+y*y+z*z;
            if(norm<1e-9f)return false;
            float gap=Math.abs((center.x-other.center.x)*x+(center.y-other.center.y)*y+(center.z-other.center.z)*z);
            return gap>=extent(x,y,z)+other.extent(x,y,z)-.00001f*(float)Math.sqrt(norm);
        }
        // Separating axis test for two oriented boxes, including edge cross products.
        boolean overlaps(Box other){
            for(var a:axes)if(apart(other,a.x,a.y,a.z))return false;
            for(var b:other.axes)if(apart(other,b.x,b.y,b.z))return false;
            for(var a:axes)for(var b:other.axes)
                if(apart(other,a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x))return false;
            return true;
        }
    }

    final float[][] angle=new float[5][3];
    final float[] roll=new float[5];
    final boolean[] contact=new boolean[5];
    final boolean clear;
    FingerContact(List<Box> item,float fan,float thumbRoll,float indexLimit){
        float spread=.77f+thumbRoll*.46f;
        var obstacles=new ArrayList<>(item);
        boolean clearPose=true;
        for(int digit=0;digit<5;digit++){
            boolean thumb=digit==4;
            roll[digit]=thumb?-spread:(digit-1.5f)*fan;
            if(blocked(digit,obstacles)){
                // Large objects can start against an open knuckle. Back away before closing.
                for(int n=1;n<=24 && blocked(digit,obstacles);n++)angle[digit][0]=-n*.04f;
            }
            int joints=thumb?2:3;
            // Close the joints together so the knuckle cannot spend the entire
            // range of motion before the fingertip starts to wrap the object.
            boolean[] stopped=new boolean[joints];
            for(int pass=0;pass<32;pass++){
                boolean moving=false;
                for(int j=0;j<joints;j++){
                    if(stopped[j])continue;
                    float limit=thumb?(j==0?1.18f:1.05f):(j==0?1.47f:j==1?1.59f:1.10f);
                    if(digit==0)limit*=indexLimit;
                    float delta=thumb?(j==0?.054f:.065f):(j==0?.053f:j==1?.073f:.043f);
                    float lo=angle[digit][j],hi=Math.min(limit,lo+delta);
                    if(lo>=hi)continue;
                    angle[digit][j]=hi;
                    if(!blocked(digit,obstacles)){
                        moving=true;
                        continue;
                    }
                    for(int n=0;n<9;n++){
                        float mid=(lo+hi)*.5f;
                        angle[digit][j]=mid;
                        if(blocked(digit,obstacles))hi=mid;else lo=mid;
                    }
                    angle[digit][j]=lo;
                    contact[digit]=stopped[j]=true;
                }
                if(!moving)break;
            }
            clearPose &= !blocked(digit,obstacles);
            obstacles.addAll(segments(digit));
        }
        clear=clearPose;
    }
    private boolean blocked(int d,List<Box> obstacles){
        for(var segment:segments(d))for(var b:obstacles)if(segment.overlaps(b))return true;
        return false;
    }
    List<Box> segments(int i){
        var boxes=new ArrayList<Box>(4);
        var m=new Matrix4f();
        float[] a=angle[i];
        if(i==4){
            m.translate(1.26f,.22f,.04f).rotateZ(roll[i]).rotateX(a[0]);
            boxes.add(new Box(m,0,.37f,0,.83f,1.05f,1.03f));
            m.translate(0,.86f,0).rotateZ(.52f).rotateX(a[1]);
            boxes.add(new Box(m,0,.36f,0,.69f,.93f,.74f));
        }else{
            float l=LENGTH[i],w=i==3?.51f:.595f;
            m.translate(-(i-1.5f)*.696f,1.47f-(i==3?.16f:0),-.24f).rotateZ(roll[i]).rotateX(a[0]);
            boxes.add(new Box(m,0,.22f,0,w+.054f,.65f,.92f));
            boxes.add(new Box(m,0,.42f,0,w,l*.42f,.73f));
            m.translate(0,l*.433f,0).rotateX(a[1]);
            boxes.add(new Box(m,0,l*.14f,0,w-.022f,l*.36f,.65f));
            m.translate(0,l*.31f,0).rotateX(a[2]);
            boxes.add(new Box(m,0,l*.119f,0,w-.064f,l*.296f,.57f));
        }
        return boxes;
    }
    void apply(ModelPart wrist,int sign){
        for(int i=0;i<5;i++){
            var root=wrist.getChild(DIGITS[i]);
            root.zRot=-sign*roll[i];
            root.xRot=angle[i][0];
            if(i==4){
                var tip=root.getChild("tip");
                tip.zRot=-sign*.52f;
                tip.xRot=angle[i][1];
            }else{
                var middle=root.getChild("middle");
                middle.xRot=angle[i][1];
                middle.getChild("tip").xRot=angle[i][2];
            }
        }
    }
}
