package dev.afterfall.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.afterfall.Afterfall;
import net.minecraft.client.model.ZombieModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.ZombieRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Public zombie details follow the existing biped pose without cancelling the renderer or hiding gear. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class OutbreakDetails extends RenderLayer<Zombie, ZombieModel<Zombie>> {
    private final ModelPart hair, fringe, longHair, cap, badge, brows, eyes, jaw, collar, pockets;

    @SubscribeEvent
    public static void attach(EntityRenderersEvent.AddLayers event) {
        Object candidate = event.getRenderer(EntityType.ZOMBIE);
        if (candidate instanceof ZombieRenderer renderer) {
            renderer.addLayer(new OutbreakDetails(renderer));
        }
    }

    private static CubeListBuilder part() {
        return CubeListBuilder.create().texOffs(0, 32);
    }

    private static ModelPart bake(CubeListBuilder shape) {
        var mesh = new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("detail", shape, PartPose.ZERO);
        return LayerDefinition.create(mesh, 64, 64).bakeRoot().getChild("detail");
    }

    private OutbreakDetails(ZombieRenderer renderer) {
        super(renderer);
        hair = bake(part().addBox(-4.24f, -8.69f, -4.27f, 8.48f, 2.17f, 8.54f)
                .addBox(-3.9f, -7.17f, 3.51f, 7.8f, 5.84f, 1.5f));
        fringe = bake(part().addBox(-3.8f, -7.2f, -4.5f, 2.8f, 2.7f, .65f)
                .addBox(-1.4f, -7.1f, -4.4f, 2.2f, 1.34f, .61f));
        longHair = bake(part().addBox(-4.34f, -6.7f, -.9f, .76f, 7.4f, 5.58f)
                .addBox(3.58f, -6.7f, -.9f, .76f, 7.4f, 5.58f));
        cap = bake(part().addBox(-4.6f, -9.05f, -4.6f, 9.2f, 2.77f, 9.2f)
                .addBox(-4.37f, -6.34f, -6.4f, 8.74f, .42f, 2.14f));
        badge = bake(part().addBox(-.7f, -8.52f, -4.74f, 1.4f, 1.76f, .28f));
        brows = bake(part().addBox(-2.95f, -5.08f, -4.18f, 2.23f, .28f, .24f)
                .addBox(.72f, -5.08f, -4.18f, 2.23f, .28f, .24f));
        eyes = bake(part().addBox(-2.72f, -4.38f, -4.13f, 1.7f, .75f, .23f)
                .addBox(1.02f, -4.38f, -4.13f, 1.7f, .75f, .23f));
        jaw = bake(part().addBox(-.94f, -2.18f, -4.23f, 1.88f, 1.18f, .27f));
        collar = bake(part().addBox(-3.82f, -.18f, -2.5f, 2.8f, 1.63f, .77f)
                .addBox(1.02f, -.18f, -2.5f, 2.8f, 1.63f, .77f));
        pockets = bake(part().addBox(-3.6f, 6.37f, -2.75f, 2.2f, 2.3f, .86f)
                .addBox(1.4f, 6.37f, -2.75f, 2.2f, 2.3f, .86f));
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, Zombie z, float swing,
            float amount, float partial, float age, float yaw, float pitch) {
        if (!OutbreakLook.active(z)) return;
        var look = OutbreakLook.style(z);
        if (!OutbreakLook.resolve(look)) return;
        int job = (look.slot() % 32) / 4;
        int overlay = LivingEntityRenderer.getOverlayCoords(z, 0);
        VertexConsumer v = buffers.getBuffer(RenderType.entityCutoutNoCull(OutbreakLook.key(look)));
        pose.pushPose();
        getParentModel().head.translateAndRotate(pose);
        if (z.getItemBySlot(EquipmentSlot.HEAD).isEmpty()) {
            if (job == 3 || job == 4) {
                cap.render(pose, v, light, overlay, job == 3 ? 0xff20314b : 0xffe97e26);
                badge.render(pose, v, light, overlay, 0xffe5c573);
            } else {
                int shade = 0xff000000 | look.hair();
                hair.render(pose, v, light, overlay, shade);
                if (look.cut() % 4 != 0) fringe.render(pose, v, light, overlay, shade);
                if (look.cut() >= 24) longHair.render(pose, v, light, overlay, shade);
            }
        }
        brows.render(pose, v, light, overlay, 0xff231e24);
        eyes.render(pose, v, light, overlay, 0xffe9e2ce);
        jaw.render(pose, v, light, overlay, 0xff301e22);
        pose.popPose();
        if (z.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) {
            pose.pushPose();
            getParentModel().body.translateAndRotate(pose);
            collar.render(pose, v, light, overlay, 0xff554e47);
            pockets.render(pose, v, light, overlay, 0xff343738);
            pose.popPose();
        }
    }
}
