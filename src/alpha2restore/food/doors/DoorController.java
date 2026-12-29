package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.BlockEntityTypeAddBlocksEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Explicit trial block IDs select door-aware sampling. Existing barrels never acquire a ticker. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class DoorController extends BarrelBlock {
    static DoorController heater;
    static DoorController cooler;
    final RoomClimate mode;

    // One unit per mode in this disposable profile. Diagnostic counters never control sampling.
    private int entries;
    private int due;
    private int requests;
    private int supplied;

    void trace(String stage, ServerLevel level, BarrelBlockEntity unit) {
        var pos = unit.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        boolean current = chunk != null && chunk.getBlockEntity(pos) == unit;
        LogUtils.getLogger().info("AF_CONTROLLER {} mode={} time={} entries={} due={} current={} state={} removed={} border={} ticking={}",
                stage, mode, level.getGameTime(), entries, due, current, unit.getBlockState().is(this), unit.isRemoved(),
                level.getWorldBorder().isWithinBounds(pos), level.shouldTickBlocksAt(new ChunkPos(pos).toLong()));
        LogUtils.getLogger().info("AF_DISPATCH {} mode={} requests={} supplied={} barrel={} valid={} status={} entities={}",
                stage, mode, requests, supplied, unit.getType() == BlockEntityType.BARREL,
                unit.getType().isValid(unit.getBlockState()), chunk == null ? "absent" : chunk.getFullStatus(),
                level.areEntitiesLoaded(new ChunkPos(pos).toLong()));
        try {
            var reading = mode.read(unit);
            var power = FridgeEnergy.read(unit);
            LogUtils.getLogger().info("AF_METER {} mode={} elapsed={} volume={} through={} temp={} demand={} active={} source={} held={} spent={}",
                    stage, mode, level.getGameTime() - reading.through(), RoomClimate.volume(unit, true),
                    reading.through(), reading.temperature(), reading.demand(), reading.active(),
                    power.source(), power.charge(), power.spent());
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException invalid) {
            LogUtils.getLogger().info("AF_METER {} mode={} invalid=true", stage, mode);
        }
    }

    private DoorController(RoomClimate mode) {
        super(Properties.ofFullCopy(Blocks.BARREL));
        this.mode = mode;
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "door_heater"),
                () -> heater = new DoorController(RoomClimate.HEATING));
        event.register(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "door_cooler"),
                () -> cooler = new DoorController(RoomClimate.COOLING));
    }

    @SubscribeEvent
    public static void cabinets(BlockEntityTypeAddBlocksEvent event) {
        event.modify(BlockEntityType.BARREL, heater);
        event.modify(BlockEntityType.BARREL, cooler);
    }

    // Only a new server block transition may commission a controller. Never repair or
    // replace a partial record on load, a repeated notification or a barrel state change.
    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moving) {
        super.onPlace(state, level, pos, previous, moving);
        if (!(level instanceof ServerLevel) || moving || previous.is(this) || !state.is(this)
                || !(level.getBlockEntity(pos) instanceof BarrelBlockEntity unit)
                || unit.isRemoved() || !unit.getBlockState().is(this)) return;
        var tags = unit.getPersistentData();
        if (tags.contains("afterfall:fridge_fe_v1") || tags.contains("afterfall:room_heat_trial_v1")
                || tags.contains("afterfall:room_cool_trial_v1")) return;
        // Existing RoomClimate ambient endpoints in tenths C. No conditioning credit.
        mode.start(unit, mode == RoomClimate.HEATING ? 100 : 320);
        FridgeEnergy.install(unit, false);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide) return null;
        BlockEntityTicker<T> result = createTickerHelper(type, BlockEntityType.BARREL, this::tickRoom);
        requests++;
        if (result != null) supplied++;
        LogUtils.getLogger().info("AF_FACTORY mode={} typeMatch={} returned={} time={}",
                mode, type == BlockEntityType.BARREL, result != null, level.getGameTime());
        return result;
    }

    private void tickRoom(Level level, BlockPos pos, BlockState state, BarrelBlockEntity unit) {
        if (!(level instanceof ServerLevel server)) return;
        if (++entries == 1) trace("first-entry", server, unit);
        if (!state.is(this) || unit.isRemoved()) return;
        // Initialization belongs to commissioning, never to loading a chunk or retrying a tick.
        try {
            if (level.getGameTime() - mode.read(unit).through() < RoomClimate.PERIOD) return;
            if (++due == 1) trace("first-due", server, unit);
            var power = FridgeEnergy.read(unit);
            if (power.source() || power.spent() > Integer.MAX_VALUE - power.charge()) return;
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException invalid) {
            return;
        }
        mode.sample(unit, true);
        if (due == 1) trace("after-due", server, unit);
    }
}
