package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class LogisticsTrial {
    private static int ticks;
    private static int reloaded;

    static void require(boolean ok, String detail) {
        if (!ok) throw new IllegalStateException("AF5 " + detail);
    }

    @SubscribeEvent
    public static void check(ServerTickEvent.Post event) throws Exception {
        String profile = System.getProperty("afterfall.trial");
        if (profile == null) return;
        int pass = Integer.getInteger("afterfall.pass", 0);
        var level = event.getServer().overworld();
        int chunk = 64;
        if (++ticks == 1) {
            require(AfterfallConfig.ALPHA5_LOGISTICS.get() && AfterfallConfig.ALPHA1_OUTBREAK.get(), "flags");
            level.setChunkForced(chunk, chunk, true);
            level.getChunk(chunk, chunk);
        }
        if (ticks == 60 || ticks == 80) ProviderTrial.run(level, pass, ticks);
        if (pass == 1) {
            if (ticks == 80) level.setChunkForced(chunk, chunk, false);
            if (ticks > 80 && reloaded == 0) {
                require(ticks < 480, "chunk stayed loaded");
                if (!level.hasChunk(chunk, chunk)) reloaded = ticks + 40;
            }
            if (reloaded == 0) return;
            if (ticks == reloaded) {
                require(!level.hasChunk(chunk, chunk), "chunk returned early");
                level.setChunkForced(chunk, chunk, true);
                level.getChunk(chunk, chunk);
            }
            if (ticks == reloaded + 60) {
                ProviderTrial.run(level, pass, ticks);
                LogUtils.getLogger().info("AF5 chunk reloaded {}", profile);
            }
        }
        if (ticks == (pass == 1 ? reloaded + 80 : 100)) {
            LogUtils.getLogger().info("AF5 PASS {} {}", profile, pass);
            Files.createFile(Path.of("pass" + pass));
            event.getServer().halt(false);
        }
    }
}
