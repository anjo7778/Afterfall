package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ChunkDataEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * Tells the journal about deaths and broken barrels before their contents drop. Commands and other mods can
 * remove a barrel without these events, so recorded barrels are also checked each tick and before each chunk save.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class TransferWatch {
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void died(LivingDeathEvent event) {
        if (AfterfallConfig.ALPHA5_LOGISTICS.get() && event.getEntity() instanceof Responder member
                && member.level() instanceof ServerLevel level)
            TransferJournal.get(level).leaving(level, new TransferJournal.Hand(member));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void broken(BlockEvent.BreakEvent event) {
        barrel(event.getLevel(), event.getPos());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void exploded(ExplosionEvent.Detonate event) {
        for (var pos : event.getAffectedBlocks()) barrel(event.getLevel(), pos);
    }

    @SubscribeEvent
    public static void loaded(ChunkEvent.Load event) {
        if (AfterfallConfig.ALPHA5_LOGISTICS.get() && event.getLevel() instanceof ServerLevel level)
            TransferJournal.get(level).arrived(event.getChunk().getPos());
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (AfterfallConfig.ALPHA5_LOGISTICS.get() && event.getEntity() instanceof Responder
                && event.getLevel() instanceof ServerLevel level)
            TransferJournal.get(level).arrived();
    }

    /** Runs before hoppers and soldiers tick. */
    @SubscribeEvent
    public static void ticking(LevelTickEvent.Pre event) {
        if (AfterfallConfig.ALPHA5_LOGISTICS.get() && event.getLevel() instanceof ServerLevel level)
            TransferJournal.get(level).settle(level);
    }

    @SubscribeEvent
    public static void ticked(LevelTickEvent.Post event) {
        if (AfterfallConfig.ALPHA5_LOGISTICS.get() && event.getLevel() instanceof ServerLevel level)
            TransferJournal.get(level).watch(level, null);
    }

    /** Posted on the server thread after the chunk is serialized and before it is written. */
    @SubscribeEvent
    public static void saving(ChunkDataEvent.Save event) {
        if (!AfterfallConfig.ALPHA5_LOGISTICS.get() || !(event.getLevel() instanceof ServerLevel level)) return;
        var chunk = event.getChunk() instanceof ImposterProtoChunk proto ? proto.getWrapped() : event.getChunk();
        if (chunk instanceof LevelChunk loaded) TransferJournal.get(level).watch(level, loaded);
    }

    /** A stopping server flushes chunks and entities before this event. A crash does not count as a clean stop. */
    @SubscribeEvent
    public static void saved(LevelEvent.Save event) {
        if (AfterfallConfig.ALPHA5_LOGISTICS.get() && event.getLevel() instanceof ServerLevel level
                && !level.getServer().isRunning())
            TransferJournal.get(level).saved();
    }

    /** Runs after every level has been saved and closed. */
    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        TransferJournal.forget(event.getServer());
    }

    private static void barrel(LevelAccessor world, BlockPos pos) {
        if (AfterfallConfig.ALPHA5_LOGISTICS.get() && world instanceof ServerLevel level
                && level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel)
            TransferJournal.get(level).leaving(level, new TransferJournal.Store(barrel));
    }
}
