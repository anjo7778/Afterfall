package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

final class SeedPodRenderer extends EntityRenderer<SeedPod> {
    SeedPodRenderer(EntityRendererProvider.Context context) { super(context); }
    @Override public ResourceLocation getTextureLocation(SeedPod pod) { return ColonyPlantRenderer.SKIN; }
    @Override public void render(SeedPod pod,float yaw,float partial,PoseStack pose,MultiBufferSource buffers,int light) {
        var out=buffers.getBuffer(RenderType.entityCutoutNoCull(getTextureLocation(pod)));
        var mesh=new CreatureMesh(ColonyPlantRenderer.CUBE,pose,out,light,OverlayTexture.NO_OVERLAY,-1);
        Vec3 v=pod.getDeltaMovement().normalize();
        mesh.begin(Vec3.ZERO,(float)Math.asin(v.y),(float)Math.atan2(-v.x,-v.z),(pod.tickCount+partial)*.65F);
        mesh.box(0x337037,0,0,0,3.53,3.45,5.1);
        mesh.box(0x84ba37,0,-.3,-1.1,3.03,3,4.4);
        mesh.box(0xdcef65,0,-.5,-3.32,1.79,1.92,1.18);
        for(int s:new int[]{-1,1}) mesh.line(0xabc83e,s,0,.5,s*1.75,.27,3.9,.92);
        mesh.end();
    }
}
