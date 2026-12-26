package dev.afterfall;

import com.corosus.zombieawareness.ZombieAwareness;
import com.mojang.logging.LogUtils;
import java.util.Set;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/** Only compiled inside the external comparison. Verify the provider after each fresh launch. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class ProviderRuntime {
    private ProviderRuntime() {}

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        var mods = ModList.get();
        var enabled = Set.copyOf(ZombieAwareness.instance().getEnhancedMobs());
        if (!mods.isLoaded("coroutil") || !mods.isLoaded("zombieawareness") ||
                !enabled.equals(Set.of("minecraft:zombie", "minecraft:husk", "minecraft:zombie_villager"))) {
            throw new IllegalStateException("AF_PROVIDER unexpected effective mob list " + enabled);
        }
        LogUtils.getLogger().info("AF_PROVIDER ready dedicated={} pass={} mobs={}",
                event.getServer().isDedicatedServer(), Integer.getInteger("afterfall.restartPass", 0), enabled);
    }
}
