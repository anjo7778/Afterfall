package dev.afterfall;

import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import com.mrh0.createaddition.energy.InternalEnergyStorage;
import net.minecraft.server.level.ServerLevel;

/** Disposable grid audit only. Keep the provider's storage format and transfer limits. */
public final class AuditAccumulatorStorage extends InternalEnergyStorage {
    private ModularAccumulatorBlockEntity owner;
    private ModularAccumulatorBlockEntity member;

    private ModularAccumulatorBlockEntity pending;
    private int reserved;

    boolean prepareSplit(ModularAccumulatorBlockEntity survivor) {
        if (!"true".equals(System.getenv("AF_CHARGED")) || locked() || !attached()
                || member == null || member.isRemoved() || member.getEnergy() != this
                || (survivor != owner && survivor != member) || getMaxEnergyStored() != 4_000_000
                || getEnergyStored() <= 0 || getEnergyStored() > 2_000_000) return false;
        pending = survivor;
        reserved = getEnergyStored();
        return true;
    }

    // Only the retiring controller resets the store. Move its FE before the provider clears it.
    boolean quarantine(net.neoforged.neoforge.energy.IEnergyStorage empty) {
        if (pending == null || pending != member || !attached() || reserved <= 0
                || getEnergyStored() != reserved || empty == null || empty.getEnergyStored() != 0
                || empty.getMaxEnergyStored() < reserved) return false;
        while (reserved > 0) {
            int n = Math.min(5000, reserved);
            if (super.extractEnergy(n, true) != n || empty.receiveEnergy(n, true) != n) return false;
            if (super.extractEnergy(n, false) != n || empty.receiveEnergy(n, false) != n)
                throw new IllegalStateException("Unexpected transfer under exclusive custody");
            reserved -= n;
        }
        owner.setChanged();
        return true;
    }

    boolean finishSplit(ModularAccumulatorBlockEntity survivor) {
        if (pending != survivor || survivor.isRemoved() || !survivor.isController()
                || !(survivor.getLevel() instanceof ServerLevel level) || survivor.getEnergy() != this
                || getMaxEnergyStored() != 2_000_000 || getEnergyStored() != reserved) return false;
        var removed = survivor == owner ? member : owner;
        if (!removed.isRemoved() || !level.hasChunkAt(removed.getBlockPos())
                || !level.isEmptyBlock(removed.getBlockPos()) || !level.hasChunkAt(survivor.getBlockPos())
                || level.getBlockEntity(survivor.getBlockPos()) != survivor) return false;
        owner = survivor;
        member = null;
        pending = null;
        reserved = 0;
        owner.setChanged();
        return true;
    }

    // Only a previously observed member of the emptied vertical pair may inherit the store.
    void observe(ModularAccumulatorBlockEntity section) {
        if (pending != null || section == owner || !(owner.getLevel() instanceof ServerLevel level)
                || section.getLevel() != level || section.getEnergy() != this
                || !section.getBlockPos().equals(owner.getBlockPos().above())) return;
        if (attached() && !section.isController() && getMaxEnergyStored() == 4_000_000) {
            member = section;
            return;
        }
        if (section != member || !owner.isRemoved() || !section.isController()
                || getEnergyStored() != 0 || getMaxEnergyStored() != 2_000_000
                || !level.hasChunkAt(owner.getBlockPos()) || !level.isEmptyBlock(owner.getBlockPos())) return;
        owner = section;
        member = null;
    }
    private static final boolean FENCE = "true".equals(System.getenv("AF_BANK_FENCE"));

    // Trial only. Cached references can survive destruction, detachment and reuse of the position.
    private boolean attached() {
        if (!(owner.getLevel() instanceof ServerLevel level) || owner.isRemoved()
                || !owner.isController() || owner.getEnergy() != this) return false;
        var pos = owner.getBlockPos();
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(pos) == owner;
    }
    private boolean locked() {
        return pending != null
                || "true".equals(System.getenv("AF_CHARGED")) && owner.getPersistentData().contains("HeldSplit")
                || "true".equals(System.getenv("AF_BANK_CRASH")) && owner.getPersistentData().contains("Locked");
    }

    boolean retireHeld(java.util.UUID token, int amount) {
        if (!"true".equals(System.getenv("AF_VAULT_CUT")) || !locked() || !attached()
                || amount <= 0 || amount != getEnergyStored() || getMaxEnergyStored() != 4_000_000) return false;
        var proof = owner.getPersistentData();
        if (!proof.hasUUID("Installed") || !token.equals(proof.getUUID("Installed"))
                || super.extractEnergy(amount, true) != amount) return false;
        return super.extractEnergy(amount, false) == amount;
    }

    boolean recover(java.util.UUID token, int amount) {
        if (!"true".equals(System.getenv("AF_BANK_CRASH")) || !locked() || !attached() || getEnergyStored() != 0 || amount <= 0 || amount > 5000) return false;
        var proof = owner.getPersistentData();
        if (proof.contains("Applied") || !proof.hasUUID("Installed") || !token.equals(proof.getUUID("Installed"))
                || super.receiveEnergy(amount, true) != amount) return false;
        if (super.receiveEnergy(amount, false) != amount) throw new IllegalStateException("Short credit");
        proof.putInt("Applied", amount);
        owner.setChanged();
        return true;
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
        if (FENCE && (!attached() || locked())) return 0;
        int moved = super.extractEnergy(requested, simulate);
        if (!simulate && moved > 0 && markOwner()) notifiedFe += moved;
        return moved;
    }

    @Override
    public int receiveEnergy(int requested, boolean simulate) {
        if (FENCE && (!attached() || locked())) return 0;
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
