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
        mesh.begin(Vec3.ZERO,0,(pod.tickCount+partial)*.4F,0);
        pea(mesh);
        mesh.end();
    }
    // Use exactly the same faceted pea while it is in the chamber and in flight.
    static void pea(CreatureMesh mesh) {
        int full=net.minecraft.client.renderer.LightTexture.FULL_BRIGHT;
        mesh.boxLit(0x82cb31,0,0,0,4.02,4.02,4.02,full);
        mesh.boxLit(0xadf447,0,-.28,0,4.93,2.73,2.94,full);
        mesh.boxLit(0x99df2d,0,-.21,0,2.97,2.94,4.92,full);
        mesh.boxLit(0xd6fa53,0,-2.03,0,2.86,.81,2.89,full);
        mesh.boxLit(0x62951c,0,1.97,0,2.95,.88,2.92,full);
        mesh.boxLit(0xf9ffb4,-.62,-.97,-2.49,1.19,.91,.18,full);
        mesh.boxLit(0xf5ffb6,2.47,-.94,.68,.14,.96,1.22,full);
    }
}
