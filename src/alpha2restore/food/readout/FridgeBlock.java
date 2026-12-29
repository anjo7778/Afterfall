package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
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
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.event.BlockEntityTypeAddBlocksEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Opt in by including this source. Only this registered block ticks or exposes a receiver. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class FridgeBlock extends BarrelBlock {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "fridge");
    static FridgeBlock INSTANCE; // Assigned only during block registration.

    private FridgeBlock() {
        super(Properties.ofFullCopy(Blocks.BARREL));
    }

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(Registries.BLOCK, ID, () -> INSTANCE = new FridgeBlock());
        event.register(Registries.ITEM, ID, () -> new BlockItem(INSTANCE, new Item.Properties()));
    }

    @SubscribeEvent
    public static void cabinet(BlockEntityTypeAddBlocksEvent event) {
        event.modify(BlockEntityType.BARREL, INSTANCE);
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!(level instanceof ServerLevel) || !(level.getBlockEntity(pos) instanceof BarrelBlockEntity store)
                || !store.getBlockState().is(this)) return;
        var tags = store.getPersistentData();
        if (tags.contains("afterfall:trial_fridge_v1") || tags.contains("afterfall:fridge_fe_v1")) return;
        // New, empty compressor. Use the simulation's warm ambient ceiling, never a cold start.
        new FridgeAging.Sensor(level.getGameTime(), 80).save(store);
        FridgeEnergy.install(store, false);
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null : createTickerHelper(type, BlockEntityType.BARREL, FridgeBlock::tickCabinet);
    }

    private static void tickCabinet(Level level, BlockPos pos, BlockState state, BarrelBlockEntity store) {
        if (!state.is(INSTANCE) || !present(store)) return;
        long now = level.getGameTime();
        // Validate first so malformed histories cannot cause a partial debit or a freshness reset.
        try {
            if (FridgeAging.sensor(store).tick() >= now || FridgeEnergy.read(store).source()) return;
            for (int i = 0; i < store.getContainerSize(); i++) {
                var food = store.getItem(i);
                if (food.is(Items.BEEF) && food.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                        .copyTag().contains("afterfall:trial_food_v1")) FridgeAging.read(food);
            }
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            return;
        }
        // Only existing known lots are eligible. Insertion is not evidence of a fresh item.
        FridgeAging.sample(store);
    }

    private static boolean present(BarrelBlockEntity store) {
        if (store.isRemoved() || !(store.getLevel() instanceof ServerLevel level)
                || !store.getBlockState().is(INSTANCE)) return false;
        var pos = store.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) == store;
    }

    @SubscribeEvent
    public static void port(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.EnergyStorage.BLOCK, (level, pos, state, entity, side) ->
                side == Direction.NORTH && entity instanceof BarrelBlockEntity store && present(store)
                        ? new Input(store) : null, INSTANCE);
    }

    private record Input(BarrelBlockEntity store) implements IEnergyStorage {
        private FridgeEnergy.State meter() {
            if (!present(store)) return null;
            try {
                var value = FridgeEnergy.read(store);
                return value.source() ? null : value;
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                return null;
            }
        }

        public boolean canReceive() { return meter() != null; }
        public boolean canExtract() { return false; }
        public int extractEnergy(int amount, boolean simulate) { return 0; }
        public int getMaxEnergyStored() { return FridgeEnergy.COST; }
        public int getEnergyStored() {
            var value = meter();
            return value == null ? 0 : value.charge();
        }
        public int receiveEnergy(int amount, boolean simulate) {
            var value = meter();
            if (amount <= 0 || value == null) return 0;
            int accepted = Math.min(amount, Math.max(0, FridgeEnergy.COST - value.charge()));
            if (!simulate && accepted > 0)
                new FridgeEnergy.State(false, value.charge() + accepted, value.spent()).save(store);
            return accepted;
        }
    }
}
