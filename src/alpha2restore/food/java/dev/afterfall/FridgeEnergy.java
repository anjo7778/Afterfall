package dev.afterfall;

import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;

/** Hosted trial only. Adjacent finite source and receive-only compressor, each with its own saved FE. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class FridgeEnergy implements IEnergyStorage {
    static final int COST = 10;
    static final boolean HYDRO = "true".equals(System.getenv("AF_HYDRO_FOOD"));
    static final boolean LIVE = HYDRO && "github-hosted".equals(System.getenv("AF_LIVE_RUNNER"));
    private static final int BUFFER = LIVE ? 16384 : HYDRO ? 2048 : COST;
    static final int INITIAL = 1600;
    private static final String KEY = "afterfall:fridge_fe_v1";
    private final BarrelBlockEntity owner;
    private final boolean source;

    private FridgeEnergy(BarrelBlockEntity owner, boolean source) {
        this.owner = owner;
        this.source = source;
    }

    @SubscribeEvent
    public static void register(RegisterCapabilitiesEvent event) {
        if (!"true".equals(System.getenv("AF_FOOD_FRIDGE"))) return;
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, BlockEntityType.BARREL, (barrel, side) -> {
            if (!(barrel.getLevel() instanceof ServerLevel) || !barrel.getPersistentData().contains(KEY)) return null;
            var state = read(barrel);
            boolean direct = LIVE && !state.source && side == Direction.EAST
                    && barrel.getPersistentData().getBoolean("afterfall:direct_reference");
            return direct || side == (state.source ? Direction.SOUTH : Direction.NORTH)
                    ? new FridgeEnergy(barrel, state.source) : null;
        });
    }

    record State(boolean source, int charge, int spent) {
        State {
            if (charge < 0 || charge > (source ? INITIAL : BUFFER) || spent < 0 || (source && spent != 0))
                throw new IllegalArgumentException("Invalid FE counters");
        }
        void save(BarrelBlockEntity owner) {
            owner.getPersistentData().putIntArray(KEY, new int[]{source ? 1 : 0, charge, spent});
            owner.setChanged();
        }
    }

    static State read(BarrelBlockEntity owner) {
        int[] v = owner.getPersistentData().getIntArray(KEY);
        if (v.length != 3 || (v[0] != 0 && v[0] != 1)) throw new IllegalStateException("Invalid FE port");
        return new State(v[0] == 1, v[1], v[2]);
    }

    static void install(BarrelBlockEntity owner, boolean source) {
        if (owner.getPersistentData().contains(KEY)) throw new IllegalStateException("Already installed");
        new State(source, source ? INITIAL : 0, 0).save(owner);
        owner.getLevel().invalidateCapabilities(owner.getBlockPos());
    }

    private boolean present() {
        if (owner.isRemoved() || !(owner.getLevel() instanceof ServerLevel level)) return false;
        var pos = owner.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) == owner && read(owner).source == source;
    }

    @Override public boolean canExtract() { return source && present(); }
    @Override public boolean canReceive() { return !source && present(); }
    @Override public int getMaxEnergyStored() { return source ? INITIAL : BUFFER; }
    @Override public int getEnergyStored() { return present() ? read(owner).charge : 0; }

    @Override public int extractEnergy(int amount, boolean simulate) {
        if (amount <= 0 || !canExtract()) return 0;
        int charge = read(owner).charge;
        int sent = Math.min(amount, charge);
        if (!simulate && sent > 0) new State(true, charge - sent, 0).save(owner);
        return sent;
    }

    // Hosted load control. Cap net receipt across all offers, including capability re-queries.
    private static final java.util.Map<BarrelBlockEntity, Integer> ceilings = new java.util.IdentityHashMap<>();

    static void limitNextReceipt(BarrelBlockEntity sink, int amount) {
        if (!LIVE || !"true".equals(System.getenv("AF_ROOM_GUARD")) || amount <= 0 || amount >= 11)
            throw new IllegalStateException("Expected hosted receiver load");
        var state = read(sink);
        ceilings.put(sink, state.charge + state.spent + amount);
    }

    @Override public int receiveEnergy(int amount, boolean simulate) {
        if (amount <= 0 || !canReceive()) return 0;
        var state = read(owner);
        int accepted = Math.min(amount, BUFFER - state.charge);
        Integer ceiling = ceilings.get(owner);
        if (ceiling != null) accepted = Math.min(accepted, Math.max(0, ceiling - state.charge - state.spent));
        if (!simulate && accepted > 0) new State(false, state.charge + accepted, state.spent).save(owner);
        return accepted;
    }

    // Only the compressor may debit its buffer. Partial charge survives an outage.
    static boolean cool(BarrelBlockEntity cabinet) {
        return spendCycle(cabinet);
    }

    // The opt-in heater and compressor use the same receive-only trial port and cycle cost.
    static boolean spendCycle(BarrelBlockEntity cabinet) {
        return spendCycles(cabinet, 1);
    }

    static boolean spendCycles(BarrelBlockEntity cabinet, int cycles) {
        if (cycles < 1) throw new IllegalArgumentException("Invalid cycle count");
        int cost = Math.multiplyExact(COST, cycles);
        var state = read(cabinet);
        if (state.source) throw new IllegalStateException("Expected a receive-only unit");
        if (state.charge < cost) return false;
        new State(false, state.charge - cost, Math.addExact(state.spent, cost)).save(cabinet);
        return true;
    }
}
