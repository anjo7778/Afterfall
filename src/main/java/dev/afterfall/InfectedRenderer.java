package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.ZombieModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.AbstractZombieRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.Zombie;

final class InfectedRenderer extends AbstractZombieRenderer<Zombie, ZombieModel<Zombie>> {
    private static final ResourceLocation CLOTH =
            ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");

    InfectedRenderer(EntityRendererProvider.Context context) {
        super(context, new InfectedModel(context.bakeLayer(ModelLayers.ZOMBIE)),
                new ZombieModel<>(context.bakeLayer(ModelLayers.ZOMBIE_INNER_ARMOR)),
                new ZombieModel<>(context.bakeLayer(ModelLayers.ZOMBIE_OUTER_ARMOR)));
        // Vanilla armor resets visibility for every slot, so apply the injury mask after that reset.
        layers.removeIf(layer -> layer instanceof HumanoidArmorLayer || layer instanceof ItemInHandLayer);
        addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()) {
            @Override protected void renderArmWithItem(LivingEntity mob, ItemStack item, ItemDisplayContext display,
                    HumanoidArm arm, PoseStack pose, MultiBufferSource buffers, int light) {
                if ((arm == HumanoidArm.LEFT ? model.leftArm : model.rightArm).visible)
                    super.renderArmWithItem(mob, item, display, arm, pose, buffers, light);
            }
        });
        addLayer(new HumanoidArmorLayer<>(this, new ZombieModel<Zombie>(context.bakeLayer(ModelLayers.ZOMBIE_INNER_ARMOR)),
                new ZombieModel<Zombie>(context.bakeLayer(ModelLayers.ZOMBIE_OUTER_ARMOR)), context.getModelManager()) {
            @Override protected void setPartVisibility(ZombieModel<Zombie> armor, EquipmentSlot slot) {
                super.setPartVisibility(armor, slot);
                armor.leftArm.visible &= model.leftArm.visible;
                armor.rightArm.visible &= model.rightArm.visible;
                armor.leftLeg.visible &= model.leftLeg.visible;
                armor.rightLeg.visible &= model.rightLeg.visible;
            }
        });
        addLayer(new PlateLayer<>(this));
    }

    @Override public ResourceLocation getTextureLocation(Zombie entity) { return CLOTH; }

    void corpse(AfterfallRagdoll body, Infected mob, PoseStack pose, MultiBufferSource buffers, int light, float partial) {
        body.draw(mob, model, CLOTH, layers, pose, buffers, light, partial);
    }

    @Override protected void scale(Zombie entity, PoseStack pose, float partial) {
        if (((Infected) entity).strain().heavy()) pose.scale(1.32F, 1.14F, 1.32F);
    }
}
