package dev.afterfall;

import java.util.List;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.registries.RegisterEvent;

/** A file of its own, afterfall-packmounts.toml, so that the ordinary Afterfall settings stay as they are. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class PackConfig {
    static final int[] PROPOSED = {60, 120, 240, 500, 1000};
    static final ModConfigSpec SPEC;
    static final ModConfigSpec.IntValue[] CAPACITY = new ModConfigSpec.IntValue[PROPOSED.length];
    static final ModConfigSpec.IntValue STOW_TICKS, DRAW_TICKS;
    static final ModConfigSpec.ConfigValue<List<? extends String>> COMPACT_GUNS;

    static {
        var builder = new ModConfigSpec.Builder();
        for (int size = 0; size < PROPOSED.length; size++)
            CAPACITY[size] = builder.comment("Rounds in reserve box " + (size + 1) + ". A box that already holds more keeps them.")
                    .defineInRange("reserveBox" + (size + 1), PROPOSED[size], 1, ReserveBox.LIMIT);
        STOW_TICKS = builder.comment("Ticks to put a gun on the pack. Always at least half a second slower than a rig swap.")
                .defineInRange("stowTicks", 60, 1, 1200);
        DRAW_TICKS = builder.comment("Ticks to take a gun off the pack, with the same lower limit.")
                .defineInRange("drawTicks", 40, 1, 1200);
        COMPACT_GUNS = builder.comment("Guns that fit a day pack besides those TaCZ lists as pistols, for example \"tacz:name\".",
                        "Only add a gun whose size has been checked. No submachine gun counts as compact by itself.")
                .defineListAllowEmpty("compactGuns", List.of(), () -> "", entry -> entry instanceof String);
        SPEC = builder.build();
    }

    private PackConfig() {}

    /** NeoForge posts this event after the mods are constructed and before it loads the settings. */
    @SubscribeEvent
    public static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.ITEM)) ModList.get().getModContainerById(Afterfall.MOD_ID).orElseThrow()
                .registerConfig(ModConfig.Type.COMMON, SPEC, "afterfall-packmounts.toml");
    }
}
