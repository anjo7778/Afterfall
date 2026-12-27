package dev.afterfall;

import java.util.concurrent.locks.LockSupport;
import net.minecraft.gametest.framework.GameTestServer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * A GameTest server runs its ticks without waiting, so 80 ticks can pass in well under four seconds. TaCZ measures draw
 * time and burst intervals in milliseconds. This slows the test server down to no more than the normal 20 ticks a second.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class GameTestPace {
    private static final long TICK = 50_000_000;

    private GameTestPace() {}

    @SubscribeEvent
    public static void ticked(ServerTickEvent.Post event) {
        if (!(event.getServer() instanceof GameTestServer)) return;
        // A single wait may return early.
        long start = System.nanoTime();
        for (long left = TICK; left > 0; left = TICK - (System.nanoTime() - start)) LockSupport.parkNanos(left);
    }
}
