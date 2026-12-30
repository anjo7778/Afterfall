package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;

/** Use the squad atlas and rig on native outbreak NPCs, preserving items and field armor. */
final class SurvivorRenderer extends HumanoidMobRenderer<Survivor, RoxyModel<Survivor>> {
    private final SurvivorPalette palette;

    SurvivorRenderer(EntityRendererProvider.Context ctx) {
        super(ctx, new RoxyModel<>(false), .5F);
        palette = new SurvivorPalette(ResourceLocation.fromNamespaceAndPath(
                Afterfall.MOD_ID, "textures/entity/roxy.png"), false);
        addLayer(new PlateLayer<>(this));
    }

    @Override protected void scale(Survivor npc, PoseStack pose, float partial) {
        float scale = RoxyModel.SCALE;
        pose.translate(0, -scale * RoxyModel.LEG_EXTRA / 16, 0);
        pose.scale(scale, scale, scale);
    }

    @Override protected void setupRotations(Survivor npc, PoseStack pose, float age, float yaw, float partial, float scale) {
        var target=AfterfallRagdoll.gripped(npc);
        if (target!=null) yaw=AfterfallRagdoll.facing(npc,target,partial);
        super.setupRotations(npc,pose,age,yaw,partial,scale);
        if (FieldRescue.down(npc) && npc.isAlive()) {
            pose.translate(0,.29F,-.88F);
            pose.mulPose(Axis.XP.rotationDegrees(90));
        }
    }

    @Override public ResourceLocation getTextureLocation(Survivor npc) {
        return palette.forLook(SurvivorLook.of(npc));
    }

    void lifted(Survivor npc,Gutmaw maw,net.neoforged.neoforge.client.event.RenderLivingEvent.Pre<?,?> event) {
        GutmawLift.draw(npc,maw,model,getTextureLocation(npc),layers,event);
    }

    void corpse(AfterfallRagdoll body, Survivor npc, PoseStack pose, MultiBufferSource buffers, int light, float partial) {
        body.draw(npc, model, getTextureLocation(npc), layers, pose, buffers, light, partial);
    }
}
