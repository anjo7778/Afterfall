package dev.afterfall;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.registries.DeferredRegister;

/** A one-bucket pressure buffer. The upstream pump and downstream bulk tank own their own stock. */
final class ShelterInlet extends BlockEntity implements IEnergyStorage {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(Afterfall.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> TYPES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, Afterfall.MOD_ID);
    static final Supplier<Block> BLOCK = BLOCKS.register("shelter_inlet", InletBlock::new);
    private static final Supplier<BlockEntityType<ShelterInlet>> TYPE = TYPES.register("shelter_inlet",
            () -> BlockEntityType.Builder.of(ShelterInlet::new, BLOCK.get()).build(null));

    static void register(IEventBus bus, DeferredRegister.Items items) {
        BLOCKS.register(bus);
        TYPES.register(bus);
        items.registerSimpleBlockItem("shelter_inlet", BLOCK);
        bus.addListener(ShelterInlet::ports);
    }

    private static void ports(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, TYPE.get(),
                (inlet, side) -> side != null && side.getAxis().isHorizontal() ? inlet : null);
        event.registerBlockEntity(Capabilities.FluidHandler.BLOCK, TYPE.get(),
                (inlet, side) -> side == Direction.UP ? inlet.input : side == Direction.DOWN ? inlet.output : null);
    }

    private static final class InletBlock extends Block implements EntityBlock {
        InletBlock() {
            super(Properties.ofFullCopy(Blocks.IRON_BLOCK));
        }

        @Override
        protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                Player player, InteractionHand hand, BlockHitResult hit) {
            if (!stack.is(Items.GLASS_BOTTLE) || !AfterfallConfig.ALPHA2_UTILITIES.get()
                    || player.isSpectator() || !player.mayBuild()) {
                return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
            }
            if (!level.isClientSide && level.getBlockEntity(pos) instanceof ShelterInlet inlet) {
                inlet.bottle(player, hand);
            }
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                Player player, BlockHitResult hit) {
            if (!AfterfallConfig.ALPHA2_UTILITIES.get() || player.isSpectator() || !player.mayBuild()
                    || !player.getMainHandItem().isEmpty()) return InteractionResult.PASS;
            if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof ShelterInlet inlet) {
                player.displayClientMessage(MunicipalWater.request(server, inlet), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new ShelterInlet(pos, state);
        }
    }

    private static final int CAPACITY = 1000;
    private static final int BOTTLE_MB = 250;
    private final Port input = new Port(true);
    private final Port output = new Port(false);
    private int charge;
    private int pureMb;

    private ShelterInlet(BlockPos pos, BlockState state) {
        super(TYPE.get(), pos, state);
    }

    private void bottle(Player player, InteractionHand hand) {
        if (!active()) return;
        ItemStack glass = player.getItemInHand(hand);
        if (!glass.is(Items.GLASS_BOTTLE)) return;
        if (pureMb < BOTTLE_MB) {
            player.displayClientMessage(Component.translatable("message.afterfall.water.low", pureMb), true);
            return;
        }
        int slot = player.getInventory().getFreeSlot();
        if (glass.getCount() > 1 && slot < 0) {
            player.displayClientMessage(Component.translatable("message.afterfall.water.full_inventory"), true);
            return;
        }
        var filled = ThirstWasTaken2.pureBottle();
        if (filled.isEmpty()) {
            player.displayClientMessage(Component.translatable("message.afterfall.water.no_bottle"), true);
            return;
        }
        // No callbacks between checking space and committing a single, exact-volume draw.
        pureMb -= BOTTLE_MB;
        setChanged();
        if (glass.getCount() == 1) {
            player.setItemInHand(hand, filled);
        } else {
            glass.shrink(1);
            player.getInventory().setItem(slot, filled);
        }
        player.displayClientMessage(Component.translatable("message.afterfall.water.bottled", pureMb), true);
    }

    int importPure(int limit) {
        return input.fill(pure(Math.min(limit, CAPACITY)), IFluidHandler.FluidAction.EXECUTE);
    }

    private boolean active() {
        // A neighbor ticket can keep this entity in memory after its chunk becomes inaccessible.
        return !isRemoved() && level != null && !level.isClientSide && AfterfallConfig.ALPHA2_UTILITIES.get()
                && level.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4) != null;
    }

    // Only the exact canonical freshwater stack is accepted. Never infer purity from unmarked water.
    // Store a scalar so a temporary provider removal cannot strip the component or erase the reserve.
    static FluidStack pure(int amount) {
        if (amount <= 0) return FluidStack.EMPTY;
        var grade = BuiltInRegistries.DATA_COMPONENT_TYPE.get(
                ResourceLocation.fromNamespaceAndPath("thirstwastaken2", "water_purity"));
        if (grade == null) return FluidStack.EMPTY;
        var water = new FluidStack(Fluids.WATER, amount);
        @SuppressWarnings("unchecked")
        var integerGrade = (net.minecraft.core.component.DataComponentType<Integer>) grade;
        water.set(integerGrade, 3);
        return water;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt("Charge", charge);
        tag.putInt("PureMb", pureMb);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        charge = Math.clamp(tag.getInt("Charge"), 0, CAPACITY);
        pureMb = Math.clamp(tag.getInt("PureMb"), 0, CAPACITY);
    }

    @Override public int getEnergyStored() { return charge; }
    @Override public int getMaxEnergyStored() { return CAPACITY; }
    @Override public boolean canExtract() { return false; }
    @Override public int extractEnergy(int amount, boolean simulate) { return 0; }
    @Override public boolean canReceive() { return active(); }

    @Override
    public int receiveEnergy(int amount, boolean simulate) {
        if (!active() || amount <= 0) return 0;
        int accepted = Math.min(amount, CAPACITY - charge);
        if (!simulate && accepted > 0) {
            charge += accepted;
            setChanged();
        }
        return accepted;
    }

    private final class Port implements IFluidHandler {
        private final boolean intake;

        Port(boolean intake) {
            this.intake = intake;
        }

        @Override public int getTanks() { return 1; }
        @Override public int getTankCapacity(int tank) { return CAPACITY; }
        @Override public FluidStack getFluidInTank(int tank) { return pure(pureMb); }

        @Override
        public boolean isFluidValid(int tank, FluidStack stack) {
            return !stack.isEmpty() && FluidStack.isSameFluidSameComponents(stack, pure(1));
        }

        @Override
        public int fill(FluidStack stack, FluidAction action) {
            if (!intake || !active() || charge == 0 || pureMb == CAPACITY || !isFluidValid(0, stack)
                    || level.hasNeighborSignal(worldPosition)) return 0;
            int accepted = Math.min(stack.getAmount(), Math.min(charge, CAPACITY - pureMb));
            if (action.execute()) {
                pureMb += accepted;
                charge -= accepted;
                setChanged();
            }
            return accepted;
        }

        @Override
        public FluidStack drain(FluidStack stack, FluidAction action) {
            return isFluidValid(0, stack) ? drain(stack.getAmount(), action) : FluidStack.EMPTY;
        }

        @Override
        public FluidStack drain(int amount, FluidAction action) {
            if (intake || !active()) return FluidStack.EMPTY;
            var drawn = pure(Math.min(amount, pureMb));
            if (action.execute() && !drawn.isEmpty()) {
                pureMb -= drawn.getAmount();
                setChanged();
            }
            return drawn;
        }
    }
}
