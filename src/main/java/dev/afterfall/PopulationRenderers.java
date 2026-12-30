package dev.afterfall;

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
        event.registerEntityRenderer(Population.REMAINS.get(),RemainsRenderer::new);
        event.registerEntityRenderer(Population.ROVER.get(),RoverRenderer::new);
        event.registerEntityRenderer(Population.ZOMBIE.get(), InfectedRenderer::new);
        event.registerEntityRenderer(Population.RATTLEPOD.get(),ColonyPlantRenderer::new);
        event.registerEntityRenderer(Population.SUNVEIL.get(),ColonyPlantRenderer::new);
        event.registerEntityRenderer(Population.SEED_POD.get(),SeedPodRenderer::new);
        event.registerEntityRenderer(Population.GUTMAW.get(),GutmawRenderer::new);
        event.registerEntityRenderer(Population.BLOOM.get(), BloomRenderer::new);
        event.registerEntityRenderer(Population.HOUND.get(), CarrionHoundRenderer::new);
        event.registerEntityRenderer(Population.PALLBEARER.get(), PallbearerRenderer::new);
        event.registerEntityRenderer(Population.KNELLBACK.get(), KnellbackRenderer::new);
        event.registerEntityRenderer(Population.HUMAN.get(), SurvivorRenderer::new);
    }
}
