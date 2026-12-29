package dev.afterfall;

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

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : createTickerHelper(type, BlockEntityType.BARREL, this::tickRoom);
    }

    private void tickRoom(Level level, BlockPos pos, BlockState state, BarrelBlockEntity unit) {
        if (!(level instanceof ServerLevel) || !state.is(this) || unit.isRemoved()) return;
        // Initialization belongs to commissioning, never to loading a chunk or retrying a tick.
        try {
            if (level.getGameTime() - mode.read(unit).through() < RoomClimate.PERIOD) return;
            var power = FridgeEnergy.read(unit);
            if (power.source() || power.spent() > Integer.MAX_VALUE - power.charge()) return;
        } catch (IllegalArgumentException | IllegalStateException | ArithmeticException invalid) {
            return;
        }
        mode.sample(unit, true);
    }
}
