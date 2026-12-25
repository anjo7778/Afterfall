package dev.afterfall;

import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

@Mod(Afterfall.MOD_ID)
public final class Afterfall {
    public static final String MOD_ID = "afterfall";

    public Afterfall(ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, AfterfallConfig.SPEC);
    }
}
