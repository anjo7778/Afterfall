package dev.afterfall;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class TrialMagazine {
    static Item item;

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if ("vehicle".equals(System.getProperty("afterfall.trial", System.getProperty("afterfall.provider")))) return;
        event.register(Registries.ITEM, ResourceLocation.parse("afterfall:trial_magazine"),
                () -> item = new Item(new Item.Properties().stacksTo(1)));
    }
}
