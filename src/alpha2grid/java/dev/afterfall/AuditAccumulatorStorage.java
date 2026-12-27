package dev.afterfall;

import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import com.mrh0.createaddition.energy.InternalEnergyStorage;
import net.minecraft.server.level.ServerLevel;

/** Disposable grid audit only. Keep the provider's storage format and transfer limits. */
public final class AuditAccumulatorStorage extends InternalEnergyStorage {
    private final ModularAccumulatorBlockEntity owner;
    int notifiedFe;
    int creditedFe;
    int creditNotifications;

    public AuditAccumulatorStorage(ModularAccumulatorBlockEntity owner, int capacity, int input, int output) {
        super(capacity, input, output);
        this.owner = owner;
    }

    @Override
    public int extractEnergy(int requested, boolean simulate) {
        int moved = super.extractEnergy(requested, simulate);
        if (!simulate && moved > 0 && markOwner()) notifiedFe += moved;
        return moved;
    }

    @Override
    public int receiveEnergy(int requested, boolean simulate) {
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
