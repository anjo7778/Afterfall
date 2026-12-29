package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.FastColor;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;

/** Draw tinted cuboids and skeletal segments in native model pixels. */
final class CreatureMesh {
    private final ModelPart cube;
    final PoseStack pose;
    final VertexConsumer out;
    final int light,overlay,color;
    CreatureMesh(ModelPart cube,PoseStack p,VertexConsumer v,int l,int o,int c) { this.cube=cube; pose=p; out=v; light=l; overlay=o; color=c; }
    void begin(Vec3 p,float x,float y,float z) {
        pose.pushPose();
        pose.translate(p.x/16,p.y/16,p.z/16);
        pose.mulPose(new Quaternionf().rotationYXZ(y,x,z));
    }
    double between(Vec3 a,Vec3 b) {
        Vec3 v=b.subtract(a);
        pose.pushPose();
        pose.translate(a.x/16,a.y/16,a.z/16);
        if(v.lengthSqr()>.00001) pose.mulPose(new Quaternionf().rotationTo(0,1,0,(float)v.x,(float)v.y,(float)v.z));
        return v.length();
    }
    void end() { pose.popPose(); }
    void line(int rgb,double x,double y,double z,double a,double b,double c,double w) {
        link(rgb,new Vec3(x,y,z),new Vec3(a,b,c),w,w);
    }
    void link(int rgb,Vec3 a,Vec3 b,double w,double depth) {
        double len=between(a,b);
        box(rgb,0,len*.5,0,w,len+.28,depth);
        end();
    }
    void box(int rgb,Vec3 v,double w,double h,double dep) { box(rgb,v.x,v.y,v.z,w,h,dep); }
    void box(int rgb,double x,double y,double z,double w,double h,double dep) {
        boxLit(rgb,x,y,z,w,h,dep,light);
    }
    void boxLit(int rgb,double x,double y,double z,double w,double h,double dep,int packed) {
        pose.pushPose();
        pose.translate(x/16,y/16,z/16);
        pose.scale((float)w,(float)h,(float)dep);
        cube.render(pose,out,packed,overlay,FastColor.ARGB32.multiply(color,0xff000000|rgb));
        pose.popPose();
    }
}
