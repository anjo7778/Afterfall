package dev.afterfall;

import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Detached record of one occupied slot. Preserve even unreadable evidence.
 * Never materialize an item from the record or treat agreement as intake proof.
 */
final class SettlementLotStore {
    private final Tag original;

    private SettlementLotStore(Tag saved) {
        original = saved.copy();
    }

    // Missing evidence stays absent. It does not identify an empty destination.
    static Optional<SettlementLotStore> load(Tag saved) {
        return Optional.ofNullable(saved).map(SettlementLotStore::new);
    }

    // Copy only to the original record's location. No repair or normalization.
    Tag savedCopy() {
        return original.copy();
    }

    // Compare against an independently identified slot, never against a handoff preview.
    // Store identifies a custody instance, not coordinates or a food batch.
    boolean matchesSnapshot(UUID site, UUID store, int slot, ItemStack observed,
                            HolderLookup.Provider registries) {
        if (!(original instanceof CompoundTag) || site == null || store == null || slot < 0
                || registries == null || observed == null || observed.isEmpty()
                || !observed.is(Items.BEEF) || observed.getCount() > observed.getMaxStackSize())
            return false;
        try {
            FridgeAging.read(observed);
            var expected = new CompoundTag();
            expected.putInt("Version", 1);
            expected.putUUID("Site", site);
            expected.putUUID("Store", store);
            expected.putInt("Slot", slot);
            expected.put("Stack", observed.save(registries));
            return expected.equals(original);
        } catch (RuntimeException invalidHistoryOrEncoding) {
            return false;
        }
    }
}
