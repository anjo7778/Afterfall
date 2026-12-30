package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

/**
 * Part of alpha3Worldgen, off by default. A burning portable engine of Create Simulated does not mark
 * its chunk as changed, so Minecraft skips the chunk when it unloads and the burned fuel comes back.
 *
 * <p>When a chunk unloads, this compares the BurnTime of its engines with the value last read from or written to disk.
 * Only if one differs, it sets Minecraft's own mark on that chunk. The game saves the chunk right after this event, or
 * skips it as before. Nothing is loaded, no save is started, and no engine or block is changed.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class EngineFuelKeeper {
    /** BurnTime on disk by engine, for loaded chunks with engines. Used on the server thread only. */
    private static final Map<LevelChunk, Map<BlockPos, Tag>> STORED = new WeakHashMap<>();

    /** Looked up on first use, after registration. Null if the mod is absent, and then nothing here does anything. */
    private static final class Engine {
        static final BlockEntityType<?> TYPE =
                BuiltInRegistries.BLOCK_ENTITY_TYPE.get(ResourceLocation.parse("simulated:portable_engine"));
    }

    private EngineFuelKeeper() {}

    private static boolean enabled() {
        return AfterfallConfig.ALPHA3_WORLDGEN.get();
    }

    @SubscribeEvent
    public static void starting(ServerStartingEvent event) {
        if (enabled()) LogUtils.getLogger().info("AF_ENGINE_SAVE active engine={}", Engine.TYPE != null);
    }

    /** Chunks from disk still hold the saved value here, because their engines have not ticked yet. */
    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel && !event.isNewChunk()) remember(event.getChunk());
    }

    @SubscribeEvent
    public static void saved(ChunkDataEvent.Save event) {
        if (event.getLevel() instanceof ServerLevel) remember(event.getChunk());
    }

    @SubscribeEvent
    public static void unloading(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        var stored = STORED.remove(chunk);
        if (!enabled() || chunk.isUnsaved()) return; // The game writes it anyway.
        var live = burnTimes(chunk);
        if (live.isEmpty() || live.equals(stored)) return;
        chunk.setUnsaved(true);
        LogUtils.getLogger().info("AF_ENGINE_SAVE marked dimension={} chunk={},{} engines={}",
                level.dimension().location(), chunk.getPos().x, chunk.getPos().z, live.size());
    }

    private static void remember(ChunkAccess access) {
        var chunk = access instanceof ImposterProtoChunk imposter ? imposter.getWrapped() : access;
        if (!(chunk instanceof LevelChunk level)) return;
        var burning = burnTimes(level);
        if (burning.isEmpty()) STORED.remove(level);
        else STORED.put(level, burning);
    }

    /** Uses the same call as the game's chunk save, so it reads exactly what would be written. */
    private static Map<BlockPos, Tag> burnTimes(LevelChunk chunk) {
        if (!enabled() || Engine.TYPE == null || chunk.getBlockEntities().isEmpty()) return Map.of();
        var found = new HashMap<BlockPos, Tag>();
        for (var entity : List.copyOf(chunk.getBlockEntities().values())) {
            if (entity.getType() != Engine.TYPE) continue;
            var data = chunk.getBlockEntityNbtForSaving(entity.getBlockPos(), chunk.getLevel().registryAccess());
            if (data != null) found.put(entity.getBlockPos(), data.get("BurnTime"));
        }
        return found;
    }
}
