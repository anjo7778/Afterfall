package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Read-only village observation in a fresh normal world without recruitment or construction. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class SnowRoofCheck {
    private static final BlockPos[] ROOFS = {new BlockPos(-919, 70, -452), new BlockPos(-921, 70, -442)};
    private static final Map<BlockPos, UUID> trapped = new HashMap<>();
    private static final Map<BlockPos, Float> initial = new HashMap<>();
    private static int ticks;

    private SnowRoofCheck() {}

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (Integer.getInteger("afterfall.alpha4Pass", 0) != 5) return;
        var level = event.getServer().overworld();
        if (++ticks == 1) {
            if (AfterfallConfig.ALPHA4_SETTLEMENTS.get() || AfterfallConfig.ALPHA1_OUTBREAK.get()) {
                throw new IllegalStateException("Expected disabled baseline");
            }
            for (var roof : ROOFS) level.setChunkForced(roof.getX() >> 4, roof.getZ() >> 4, true);
        }
        if (ticks > 900) throw new IllegalStateException("Snow baseline inconclusive " + trapped);
        int confirmed = 0;
        for (var roof : ROOFS) {
            if (!level.hasChunkAt(roof) || !level.getBlockState(roof).is(Blocks.SNOW_BLOCK)) continue;
            for (var v : level.getEntitiesOfClass(Villager.class, new AABB(roof).inflate(1))) {
                if (!v.isInWall() || !BlockPos.containing(v.getEyePosition()).equals(roof)) continue;
                if (trapped.putIfAbsent(roof, v.getUUID()) == null) {
                    initial.put(roof, v.getHealth());
                    LogUtils.getLogger().info("AF4 snow roof {} feet={} eyes={} health={}",
                            roof, v.position(), v.getEyePosition(), v.getHealth());
                }
                if (trapped.get(roof).equals(v.getUUID()) && v.getHealth() < initial.get(roof)) confirmed++;
            }
        }
        if (confirmed == 2) {
            LogUtils.getLogger().info("AF4 PASS 5 both villagers losing health in snow roofs with settlements off");
            event.getServer().halt(false);
        }
    }
}
