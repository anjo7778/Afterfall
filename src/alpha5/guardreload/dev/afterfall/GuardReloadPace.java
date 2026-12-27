package dev.afterfall;

import java.util.concurrent.locks.LockSupport;
import net.minecraft.Util;
import net.minecraft.gametest.framework.GameTestServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Holds the test server to its own schedule of 20 ticks a second, like an ordinary server. TaCZ counts milliseconds.
 *
 * <p>Takes the place of GameTestPace, which waits a full tick after the work of every tick. The server then falls behind for
 * good. Minecraft finishes unloading a chunk only in ticks with time left, so no chunk would ever unload.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GuardReloadPace {
    private GuardReloadPace() {}

    @SubscribeEvent
    public static void ticked(ServerTickEvent.Post event) {
        if (!(event.getServer() instanceof GameTestServer server)) return;
        // A single wait may return early. A late server does not wait, so it catches up.
        for (long left; (left = server.getNextTickTime() - Util.getNanos()) > 0; ) LockSupport.parkNanos(left);
    }
}
