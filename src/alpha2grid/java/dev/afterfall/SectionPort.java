package dev.afterfall;

import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.energy.IEnergyStorage;

/** Opt-in bank trial only. Capture the queried section, never just its shared controller. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
public final class SectionPort implements IEnergyStorage {
    private static final ThreadLocal<Boolean> LOOKUP = new ThreadLocal<>();
    private final ServerLevel level;
    private final ModularAccumulatorBlockEntity section;
    private final AuditAccumulatorStorage shared;

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void register(RegisterCapabilitiesEvent event) {
        if (!"true".equals(System.getenv("AF_BOUND_SECTIONS"))) return;
        event.registerBlock(Capabilities.EnergyStorage.BLOCK, (world, pos, state, entity, side) -> {
            if (LOOKUP.get() != null || !(world instanceof ServerLevel server)
                    || !(entity instanceof ModularAccumulatorBlockEntity bank)) return null;
            // Consult the original provider for this exact side. Never invent an unsupported port.
            LOOKUP.set(Boolean.TRUE);
            IEnergyStorage raw;
            try {
                raw = server.getCapability(Capabilities.EnergyStorage.BLOCK, pos, side);
            } finally {
                LOOKUP.remove();
            }
            if (raw == null) return null;
            if (!(raw instanceof AuditAccumulatorStorage storage) || storage != bank.getEnergy())
                throw new IllegalStateException("Unrecognized accumulator capability");
            return new SectionPort(server, bank, storage);
        }, WaterRig.state("createaddition:modular_accumulator").getBlock());
    }

    private SectionPort(ServerLevel world, ModularAccumulatorBlockEntity bank, AuditAccumulatorStorage storage) {
        level = world;
        section = bank;
        shared = storage;
        if (present()) shared.observe(section);
    }

    private boolean present() {
        if (section.isRemoved() || section.getLevel() != level) return false;
        var pos = section.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) == section && section.getEnergy() == shared;
    }

    @Override public int getEnergyStored() { return present() ? shared.getEnergyStored() : 0; }
    @Override public int getMaxEnergyStored() { return present() ? shared.getMaxEnergyStored() : 0; }
    @Override public boolean canReceive() { return present() && shared.canReceive(); }
    @Override public boolean canExtract() { return present() && shared.canExtract(); }

    @Override
    public int receiveEnergy(int amount, boolean simulate) {
        return present() ? shared.receiveEnergy(amount, simulate) : 0;
    }

    @Override
    public int extractEnergy(int amount, boolean simulate) {
        return present() ? shared.extractEnergy(amount, simulate) : 0;
    }
}
