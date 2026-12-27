package dev.afterfall;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

/** Connects TaCZ if it is installed. Names no TaCZ class itself, so it also loads without the mod. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class TaczGuard {
    private TaczGuard() {}

    // Single-player starts a new server for every world in the same game.
    private static boolean connected;

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        if (connected || !ModList.get().isLoaded("tacz")) return;
        connected = true;
        GuardWeapon.KNOWN.add(new TaczGuardWeapon());
    }
}
