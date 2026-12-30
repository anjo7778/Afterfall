package dev.afterfall;

import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

/** Read-only comparison for one independently scoped physical slot. No transfer authority. */
final class SettlementLotEvidence {
    private SettlementLotEvidence() {}

    // Supply the complete raw list for this slot, before filtering or deduplication.
    // If scope or completeness cannot be established, withhold the observation.
    // Keep the original evidence even on disagreement. False never means an empty slot.
    static boolean uniqueSnapshotAgreement(Tag rawRows, UUID site, UUID store, int slot,
                                           ItemStack observed, HolderLookup.Provider registries) {
        if (!(rawRows instanceof ListTag rows) || rows.size() != 1) return false;
        return SettlementLotStore.load(rows.get(0))
                .filter(row -> row.matchesSnapshot(site, store, slot, observed, registries))
                .isPresent();
    }
}
