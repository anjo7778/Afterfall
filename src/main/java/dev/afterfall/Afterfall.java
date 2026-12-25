package dev.afterfall;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

@Mod(Afterfall.MOD_ID)
public final class Afterfall {
    public static final String MOD_ID = "afterfall";

    public Afterfall(ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, AfterfallConfig.SPEC);
        NeoForge.EVENT_BUS.addListener(OutbreakBroadcasts::tick);
        NeoForge.EVENT_BUS.addListener(OutbreakBroadcasts::register);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, EmergencyCare::villagerDeath);
        NeoForge.EVENT_BUS.addListener(EmergencyCare::interact);
    }
}
