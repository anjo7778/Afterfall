package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

/**
 * Compiled only by tools/alpha3-chute-watch.init.gradle, next to the unchanged gun visits. Logs whether the client can
 * still find the chunk of each Create smart chute that it keeps ticking. chute_fault_report.py reads the lines.
 *
 * <p>It only reads. It handles no exception, loads no chunk and changes no block, block entity or packet.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class ClientChuteWatch {
    private static final String CHUTE = "create:smart_chute";
    /** Client thread only. The chunk objects that hold a smart chute, with the last logged state of each. */
    private static final Map<LevelChunk, Map<BlockPos, String>> CHUNKS = new LinkedHashMap<>();
    private static volatile int pass;

    private ClientChuteWatch() {}

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        pass++;
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk
                && chunk.getBlockEntities().values().stream().anyMatch(ClientChuteWatch::chute)) {
            CHUNKS.putIfAbsent(chunk, new HashMap<>());
        }
    }

    /** Packets are handled between ticks, so the block entities of this tick see the same chunks. */
    @SubscribeEvent
    public static void tick(ClientTickEvent.Pre event) {
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level == null) {
            CHUNKS.clear();
            return;
        }
        var player = client.player == null ? "none" : client.player.chunkPosition().x + "," + client.player.chunkPosition().z;
        for (var entries = CHUNKS.entrySet().iterator(); entries.hasNext();) {
            var entry = entries.next();
            var chunk = entry.getKey();
            boolean held = false;
            for (var entity : chunk.getBlockEntities().values()) {
                if (!chute(entity)) continue;
                held = true;
                var pos = entity.getBlockPos();
                var found = level.getChunkSource().getChunk(chunk.getPos().x, chunk.getPos().z, ChunkStatus.FULL, false);
                var state = "cached=" + (found == chunk ? "same" : found == null ? "none" : "other") + " own=" + chunk.getBlockState(pos)
                        + " seen=" + level.getBlockState(pos) + " entity=" + entity.getBlockState();
                if (state.equals(entry.getValue().put(pos, state))) continue;
                LogUtils.getLogger().info("AF_CLIENT_CHUTE pass={} time={} pos={},{},{} player={} {}",
                        pass, level.getGameTime(), pos.getX(), pos.getY(), pos.getZ(), player, state);
            }
            if (!held) {
                LogUtils.getLogger().info("AF_CLIENT_CHUTE cleared pass={} chunk={},{} player={}",
                        pass, chunk.getPos().x, chunk.getPos().z, player);
                entries.remove();
            }
        }
    }

    private static boolean chute(BlockEntity entity) {
        return CHUTE.equals(String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType())));
    }
}
