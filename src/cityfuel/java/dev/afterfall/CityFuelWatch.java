package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NumericTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Compiled only by tools/alpha3-state-fuel.init.gradle, next to CityStateCheck and EngineFuelSave, which stay unchanged.
 * Logs the fuel of the portable engines in the same form as ReopenCheck, so that the same strict rules can judge it.
 * It only reads. CityStateCheck makes the visits, and each visit starts one integrated server.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class CityFuelWatch {
    private static final String ENGINE = "simulated:portable_engine";
    /** The same 81 chunks as CityStateCheck. */
    private static final ChunkPos CENTER = new ChunkPos(114, 432);
    private static final int RADIUS = 4;
    // Server thread only. One server has stopped before the next one starts.
    private static volatile int pass;
    private static volatile boolean ready;

    private CityFuelWatch() {}

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        pass++;
        ready = false;
    }

    /** The game posts this after it restored the block entities of a chunk and before they tick again. */
    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && event.getChunk() instanceof LevelChunk chunk) {
            for (var engine : engines(level, chunk)) fuel("loaded", level, engine);
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (ready || event.getServer().getPlayerList().getPlayers().isEmpty()) return;
        var level = event.getServer().overworld();
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                if (level.getChunkSource().getChunkNow(CENTER.x + dx, CENTER.z + dz) == null) return;
            }
        }
        ready = true;
        site("ready", level, false);
    }

    /** The world no longer ticks here, and nothing has been saved for the exit yet. */
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        site("held", event.getServer().overworld(), false);
        site("stopping", event.getServer().overworld(), true);
    }

    /** The last look at a chunk that unloads before or while the server stops. The game saves it right after this. */
    @SubscribeEvent
    public static void unloading(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level && level.dimension() == Level.OVERWORLD
                && event.getChunk() instanceof LevelChunk chunk) {
            for (var engine : engines(level, chunk)) state("unloading", level.getGameTime(), engine, chunk.isUnsaved());
        }
    }

    /** Logs what the game itself writes for a chunk, taken from the data it is about to store. */
    @SubscribeEvent
    public static void written(ChunkDataEvent.Save event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        for (var tag : event.getData().getList("block_entities", Tag.TAG_COMPOUND)) {
            if (tag instanceof CompoundTag engine && engine.getString("id").equals(ENGINE)) {
                state("written", event.getData().getLong("LastUpdate"), engine, event.getChunk().isUnsaved());
            }
        }
    }

    private static void site(String when, ServerLevel level, boolean withMark) {
        for (int dx = -RADIUS; dx <= RADIUS; dx++) {
            for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                var chunk = level.getChunkSource().getChunkNow(CENTER.x + dx, CENTER.z + dz);
                if (chunk == null) continue;
                for (var engine : engines(level, chunk)) {
                    if (withMark) state(when, level.getGameTime(), engine, chunk.isUnsaved());
                    else fuel(when, level, engine);
                }
            }
        }
    }

    private static void fuel(String when, ServerLevel level, CompoundTag engine) {
        LogUtils.getLogger().info("AF_ZCT_SAVE fuel pass={} when={} time={} pos={},{},{} burn={}",
                pass, when, level.getGameTime(), engine.getInt("x"), engine.getInt("y"), engine.getInt("z"), burn(engine));
    }

    /** "unsaved" is Minecraft's own mark that a chunk has changed. */
    private static void state(String when, long time, CompoundTag engine, boolean unsaved) {
        LogUtils.getLogger().info("AF_ZCT_SAVE state pass={} when={} time={} pos={},{},{} burn={} unsaved={}",
                pass, when, time, engine.getInt("x"), engine.getInt("y"), engine.getInt("z"), burn(engine), unsaved);
    }

    /** The data that each portable engine in a chunk would save now, with its position. */
    private static List<CompoundTag> engines(ServerLevel level, LevelChunk chunk) {
        return List.copyOf(chunk.getBlockEntities().values()).stream()
                .filter(entity -> ENGINE.equals(String.valueOf(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(entity.getType()))))
                .map(entity -> entity.saveWithFullMetadata(level.registryAccess())).toList();
    }

    private static String burn(CompoundTag engine) {
        return engine.get("BurnTime") instanceof NumericTag number ? Double.toString(number.getAsDouble()) : "absent";
    }
}
