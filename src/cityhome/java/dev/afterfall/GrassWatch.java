package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityMobGriefingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-city-home.init.gradle. A sheep that eats turns grass into dirt without announcing it, so BlockTrace
 * misses it. Right before, the game asks this event whether the sheep may. A place counts only if it was grass then and is dirt at
 * the end of the same tick. It only reads and never answers the event.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class GrassWatch {
    private static final Set<BlockPos> ASKED = new HashSet<>(); // Server thread only.

    private GrassWatch() {}

    @SubscribeEvent
    public static void asked(EntityMobGriefingEvent event) {
        if (!(event.getEntity() instanceof Sheep sheep) || !(sheep.level() instanceof ServerLevel level)) return;
        var ground = sheep.blockPosition().below();
        if (level.getBlockState(ground).is(Blocks.GRASS_BLOCK)) ASKED.add(ground);
    }

    @SubscribeEvent
    public static void ticked(ServerTickEvent.Post event) {
        if (ASKED.isEmpty()) return;
        var level = event.getServer().overworld();
        for (var pos : ASKED) {
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null && chunk.getBlockState(pos).is(Blocks.DIRT)) {
                LogUtils.getLogger().info("AF_ZCT_GRASS eaten x={} y={} z={}", pos.getX(), pos.getY(), pos.getZ());
            }
        }
        ASKED.clear();
    }
}
