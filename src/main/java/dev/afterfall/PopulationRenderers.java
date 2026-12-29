package dev.afterfall;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class PopulationRenderers {
    @SubscribeEvent
    public static void layers(EntityRenderersEvent.AddLayers event) {
        for (var skin:event.getSkins()) {
            Object renderer=event.getSkin(skin);
            if (renderer instanceof net.minecraft.client.renderer.entity.player.PlayerRenderer player)
                player.addLayer(new PlateLayer<>(player));
        }
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(Population.ROVER.get(),RoverRenderer::new);
        event.registerEntityRenderer(Population.ZOMBIE.get(), InfectedRenderer::new);
        event.registerEntityRenderer(Population.HUMAN.get(), context ->
                new HumanoidMobRenderer<Survivor, HumanoidModel<Survivor>>(context,
                        new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER)), 0.5F) {
                    { addLayer(new PlateLayer<>(this)); }
                    @Override public ResourceLocation getTextureLocation(Survivor npc) {
                        String skin = switch (npc.role()) {
                            case Survivor.MEDIC -> "sunny";
                            case Survivor.GUARD -> "kai";
                            default -> "steve";
                        };
                        return ResourceLocation.withDefaultNamespace("textures/entity/player/wide/" + skin + ".png");
                    }
                });
    }
}
