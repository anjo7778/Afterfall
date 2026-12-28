package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * Draws the guns that really are on the worn pack, on everyone with a humanoid body, by Minecraft's own item renderer. The stack is
 * the mounted gun with all its data, so the weapon mod draws its model and attachments itself. No model is imitated here.
 *
 * <p>The numbers for place and size are first values. Nobody has looked at them yet.
 */
final class PackLayer<T extends LivingEntity, M extends HumanoidModel<T>> extends RenderLayer<T, M> {
    /** In blocks from the middle of the shoulders. In a model, down and backwards are positive. */
    private static final float PACK_DOWN = 0.38F, PACK_BACK = 0.29F, PACK_SCALE = 1.8F;
    private static final float GUN_DOWN = 0.38F, GUN_BACK = 0.5F, GUN_APART = 0.17F, GUN_SCALE = 0.6F, GUN_TILT = 75;

    /** For the client check only: how many guns were handed to the renderer, by whose back. */
    static int playerGuns, otherGuns;

    private PackLayer(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, T wearer, float limbSwing, float limbSwingAmount,
                       float partialTick, float age, float headYaw, float headPitch) {
        var host = PackHost.current();
        if (host == null || wearer.isInvisible()) return;
        var pack = host.worn(wearer);
        if (pack.isEmpty() || host.kind(pack).isEmpty()) return;
        pose.pushPose();
        getParentModel().body.translateAndRotate(pose);
        if (!host.drawsPack()) draw(pose, buffers, light, wearer, pack, 0, PACK_DOWN, PACK_BACK, 0, PACK_SCALE);
        // Copies, so that a renderer that changes its stack cannot change the pack.
        var guns = PackMounts.guns(pack);
        for (int mount = 0; mount < guns.size(); mount++) {
            if (guns.get(mount).isEmpty()) continue;
            // One gun in the middle, two beside each other and leaning apart.
            int side = guns.size() == 1 && host.kind(pack).get().mounts == 1 ? 0 : mount == 0 ? -1 : 1;
            draw(pose, buffers, light, wearer, guns.get(mount), side * GUN_APART, GUN_DOWN, GUN_BACK,
                    side == 1 ? 180 - GUN_TILT : GUN_TILT, GUN_SCALE);
            if (wearer instanceof Player) playerGuns++;
            else otherGuns++;
        }
        pose.popPose();
    }

    private static void draw(PoseStack pose, MultiBufferSource buffers, int light, LivingEntity wearer, ItemStack stack, float right,
                             float down, float back, float tilt, float scale) {
        pose.pushPose();
        pose.translate(right, down, back);
        pose.mulPose(Axis.ZP.rotationDegrees(tilt));
        // Models are upside down. This is half a turn, so the item is not mirrored.
        pose.scale(scale, -scale, -scale);
        Minecraft.getInstance().getItemRenderer().renderStatic(wearer, stack, ItemDisplayContext.FIXED, false, pose, buffers,
                wearer.level(), light, OverlayTexture.NO_OVERLAY, wearer.getId());
        pose.popPose();
    }

    @EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void add(EntityRenderersEvent.AddLayers event) {
            for (var skin : event.getSkins()) {
                EntityRenderer<?> renderer = event.getSkin(skin);
                add(renderer);
            }
            for (var type : event.getEntityTypes()) {
                EntityRenderer<?> renderer = event.getRenderer(type);
                add(renderer);
            }
        }

        /** Soldiers, zombies and other humanoid bodies. A body of another shape has no known place for a pack. */
        @SuppressWarnings({"unchecked", "rawtypes"})
        private static void add(EntityRenderer<?> renderer) {
            if (renderer instanceof LivingEntityRenderer living && living.getModel() instanceof HumanoidModel)
                living.addLayer(new PackLayer(living));
        }
    }
}
