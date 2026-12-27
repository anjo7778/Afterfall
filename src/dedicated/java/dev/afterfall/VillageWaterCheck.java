package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Observe the no-drinks village comparison. Do not provide bottles or set player data. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class VillageWaterCheck {
    private static final int PASS = Integer.getInteger("afterfall.restartPass", 0);
    private static final Path SNAPSHOT = Path.of("afterfall-water-check.txt");
    private static int samples;

    private VillageWaterCheck() {}

    @SubscribeEvent
    public static void damage(LivingDamageEvent.Post event) {
        if (PASS != 3 || !(event.getEntity() instanceof ServerPlayer player)) return;
        LogUtils.getLogger().info("AF_ROUTE injury tick={} source={} damage={} water={} health={}",
                player.level().getDayTime(), event.getSource().getMsgId(), event.getNewDamage(),
                ThirstApi.thirst(player), player.getHealth());
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) throws IOException {
        if (PASS != 3 && PASS != 4) return;
        var players = event.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        var player = players.getFirst();
        long time = player.level().getDayTime();
        if (PASS == 3) {
            if (time < 24000 ? player.tickCount != 20 : time % 24000 != 20) return;
        } else if (player.tickCount != 80) return;

        int water = ThirstApi.thirst(player);
        int reserve = ThirstApi.quenched(player);
        if (Hydration.read(player).orElse(-1) != water || water < 0 || water > 20 || reserve < 0) {
            throw new IllegalStateException("AF_ROUTE missing or inconsistent water reading");
        }
        long day = 1 + time / 24000;
        LogUtils.getLogger().info("AF_ROUTE water pass={} day={} value={} reserve={} health={} food={} difficulty={}",
                PASS, day, water, reserve, player.getHealth(), player.getFoodData().getFoodLevel(),
                player.level().getDifficulty());
        if (PASS == 3) {
            if (++samples != day) throw new IllegalStateException("AF_ROUTE missed hydration sample");
            if (day == 9) Files.writeString(SNAPSHOT, player.getStringUUID() + " " + water + " " + reserve);
        } else {
            String[] saved = Files.readString(SNAPSHOT).split(" ");
            int waterLoss = Integer.parseInt(saved[1]) - water;
            int reserveLoss = Integer.parseInt(saved[2]) - reserve;
            // At most one point can drain in the short interval around the restart.
            if (day != 9 || !player.getStringUUID().equals(saved[0]) || waterLoss < 0 || reserveLoss < 0
                    || waterLoss + reserveLoss > 1) {
                throw new IllegalStateException("AF_ROUTE hydration changed across village restart");
            }
            LogUtils.getLogger().info("AF_ROUTE water restart PASS water={} reserve={}", water, reserve);
        }
    }
}
