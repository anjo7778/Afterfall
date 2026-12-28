package dev.afterfall;

import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import com.mrh0.createaddition.energy.InternalEnergyStorage;
import net.minecraft.server.level.ServerLevel;

/** Disposable grid audit only. Keep the provider's storage format and transfer limits. */
public final class AuditAccumulatorStorage extends InternalEnergyStorage {
    private final ModularAccumulatorBlockEntity owner;
    private static final boolean FENCE = "true".equals(System.getenv("AF_BANK_FENCE"));

    // Trial only. Cached references can survive destruction, detachment and reuse of the position.
    private boolean attached() {
        if (!(owner.getLevel() instanceof ServerLevel level) || owner.isRemoved()
                || !owner.isController() || owner.getEnergy() != this) return false;
        var pos = owner.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) == owner;
    }
    int notifiedFe;
    int creditedFe;
    int creditNotifications;

    public AuditAccumulatorStorage(ModularAccumulatorBlockEntity owner, int capacity, int input, int output) {
        super(capacity, input, output);
        this.owner = owner;
    }

    @Override
    public int extractEnergy(int requested, boolean simulate) {
        if (FENCE && !attached()) return 0;
        int moved = super.extractEnergy(requested, simulate);
        if (!simulate && moved > 0 && markOwner()) notifiedFe += moved;
        return moved;
    }

    @Override
    public int receiveEnergy(int requested, boolean simulate) {
        if (FENCE && !attached()) return 0;
        int accepted = super.receiveEnergy(requested, simulate);
        if (!simulate && accepted > 0 && markOwner()) {
            creditedFe += accepted;
            creditNotifications++;
        }
        return accepted;
    }

    private boolean markOwner() {
        if (owner.getLevel() instanceof ServerLevel level
                && !owner.isRemoved() && owner.isController() && owner.getEnergy() == this) {
            var pos = owner.getBlockPos();
            var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk != null && chunk.getBlockEntity(pos) == owner) {
                level.blockEntityChanged(pos);
                return true;
            }
        }
        return false;
    }
}
