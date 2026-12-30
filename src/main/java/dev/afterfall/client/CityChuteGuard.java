package dev.afterfall.client;

import com.mojang.logging.LogUtils;
import dev.afterfall.Afterfall;
import dev.afterfall.AfterfallConfig;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;

/**
 * Part of alpha3Worldgen, off by default. Works around a crash in Create that leaves the save intact.
 *
 * <p>After a long teleport the client can keep a chunk that it no longer finds. Create's chutes then fail in their first tick.
 * This drops only the client's own copy of those chutes, with the calls that Minecraft makes when a chunk unloads. Every
 * other block entity in the chunk goes on ticking. The server sends the whole chunk again when the player returns.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CityChuteGuard {
    private static final Set<String> CHUTES = Set.of("create:chute", "create:smart_chute");
    /** Client thread only. Chunks that were still found in the last tick. */
    private static final Set<LevelChunk> HELD = new LinkedHashSet<>();

    private CityChuteGuard() {}

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) HELD.add(chunk);
    }

    @SubscribeEvent
    public static void unloaded(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ClientLevel && event.getChunk() instanceof LevelChunk chunk) HELD.remove(chunk);
    }

    /** Packets are handled before this, and block entities tick after it. */
    @SubscribeEvent
    public static void tick(ClientTickEvent.Pre event) {
        var level = Minecraft.getInstance().level;
        if (level == null || !AfterfallConfig.ALPHA3_WORLDGEN.get()) {
            HELD.clear();
            return;
        }
        for (var chunks = HELD.iterator(); chunks.hasNext();) {
            var chunk = chunks.next();
            if (chunk.getLevel() == level
                    && level.getChunkSource().getChunk(chunk.getPos().x, chunk.getPos().z, ChunkStatus.FULL, false) == chunk) continue;
            chunks.remove();
            for (var chute : chunk.getBlockEntities().values().stream().filter(CityChuteGuard::chute).toList()) {
                var pos = chute.getBlockPos();
                chute.onChunkUnloaded();
                chunk.removeBlockEntity(pos);
                LogUtils.getLogger().info("AF_CHUTE_GUARD dropped pos={},{},{}", pos.getX(), pos.getY(), pos.getZ());
            }
        }
    }

    private static boolean chute(BlockEntity entity) {
        return CHUTES.contains(String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType())));
    }
}
