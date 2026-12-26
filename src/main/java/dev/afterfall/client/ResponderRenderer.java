package dev.afterfall.client;

import dev.afterfall.Afterfall;
import dev.afterfall.Responder;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ResponderRenderer extends HumanoidMobRenderer<Responder, PlayerModel<Responder>> {
    private final ResourceLocation texture;

    private ResponderRenderer(EntityRendererProvider.Context context, Responder.Role role) {
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false), 0.5F);
        texture = ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "textures/entity/" + role.id + ".png");
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        for (var role : Responder.Role.values()) {
            event.registerEntityRenderer(role.type.get(), context -> new ResponderRenderer(context, role));
        }
    }

    @Override
    public ResourceLocation getTextureLocation(Responder person) {
        return texture;
    }
}
