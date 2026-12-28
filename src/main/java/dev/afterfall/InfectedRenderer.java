package dev.afterfall;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.ZombieModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.AbstractZombieRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.Zombie;

final class InfectedRenderer extends AbstractZombieRenderer<Zombie, ZombieModel<Zombie>> {
    private static final ResourceLocation CLOTH =
            ResourceLocation.withDefaultNamespace("textures/block/white_concrete.png");

    InfectedRenderer(EntityRendererProvider.Context context) {
        super(context, new InfectedModel(context.bakeLayer(ModelLayers.ZOMBIE)),
                new ZombieModel<>(context.bakeLayer(ModelLayers.ZOMBIE_INNER_ARMOR)),
                new ZombieModel<>(context.bakeLayer(ModelLayers.ZOMBIE_OUTER_ARMOR)));
        addLayer(new PlateLayer<>(this));
    }

    @Override public ResourceLocation getTextureLocation(Zombie entity) { return CLOTH; }

    @Override protected void scale(Zombie entity, PoseStack pose, float partial) {
        if (((Infected) entity).strain().heavy()) pose.scale(1.32F, 1.14F, 1.32F);
    }
}
