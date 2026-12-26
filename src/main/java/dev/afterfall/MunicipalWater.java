package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;

/** Finite Overworld reserves. Separate storage keeps outages and format failures local to utilities. */
final class MunicipalWater extends SavedData {
    static final String FILE = "afterfall_municipal_water";
    static final int RESERVE = 8000;
    private static final Factory<MunicipalWater> FACTORY = new Factory<>(MunicipalWater::new, MunicipalWater::load);
    private final Map<District, Integer> spent = new HashMap<>();
    private boolean readable = true;
    private boolean transferring;

    static MunicipalWater get(DimensionDataStorage storage) {
        return storage.computeIfAbsent(FACTORY, FILE);
    }

    static Component request(ServerLevel level, ShelterInlet inlet) {
        if (!AfterfallConfig.ALPHA1_OUTBREAK.get() || level.dimension() != ServerLevel.OVERWORLD) {
            return Component.translatable("message.afterfall.water.no_network");
        }
        var outbreak = RegionalOutbreak.get(level);
        var ledger = get(level.getDataStorage());
        if (!outbreak.readable() || !ledger.readable) {
            return Component.translatable("message.afterfall.water.unavailable");
        }
        var pos = inlet.getBlockPos();
        var district = District.at(pos.getX(), pos.getZ());
        var stage = outbreak.report(level.getSeed(), district).stage();
        int accepted = ledger.transfer(district, stage, inlet);
        String key = switch (stage) {
            case OPEN -> accepted > 0 ? "imported" : ledger.remaining(district) == 0 ? "empty" : "blocked";
            case STRAINED -> "unsafe";
            case ISOLATED, OFFLINE -> "offline";
        };
        return Component.translatable("message.afterfall.water." + key, accepted, ledger.remaining(district));
    }

    int remaining(District district) {
        return readable ? RESERVE - spent.getOrDefault(district, 0) : 0;
    }

    // Open service provides Pure water. Strained water is uncertified. Isolation cuts the main.
    // One server-thread transaction per use, sharing the same FE, capacity and shutoff checks as a pump.
    int transfer(District district, District.Stage stage, ShelterInlet inlet) {
        if (stage != District.Stage.OPEN || transferring || remaining(district) == 0) return 0;
        transferring = true;
        try {
            int accepted = inlet.importPure(remaining(district));
            if (accepted > 0) {
                spent.merge(district, accepted, Integer::sum);
                setDirty();
            }
            return accepted;
        } finally {
            transferring = false;
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (!readable) throw new IllegalStateException("Refusing to overwrite unsupported municipal reserves");
        tag.putInt("Version", 1);
        var entries = new ListTag();
        spent.forEach((district, amount) -> {
            var entry = new CompoundTag();
            entry.putInt("X", district.x());
            entry.putInt("Z", district.z());
            entry.putInt("SpentMb", amount);
            entries.add(entry);
        });
        tag.put("Districts", entries);
        return tag;
    }

    static MunicipalWater load(CompoundTag tag, HolderLookup.Provider registries) {
        if (!tag.contains("Version", Tag.TAG_INT) || tag.getInt("Version") != 1
                || !(tag.get("Districts") instanceof ListTag entries)
                || (!entries.isEmpty() && entries.getElementType() != Tag.TAG_COMPOUND)) return invalid();
        var data = new MunicipalWater();
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getCompound(i);
            int amount = entry.getInt("SpentMb");
            if (!entry.contains("X", Tag.TAG_INT) || !entry.contains("Z", Tag.TAG_INT)
                    || !entry.contains("SpentMb", Tag.TAG_INT) || amount < 1 || amount > RESERVE
                    || data.spent.putIfAbsent(new District(entry.getInt("X"), entry.getInt("Z")), amount) != null) {
                return invalid();
            }
        }
        return data;
    }

    private static MunicipalWater invalid() {
        LogUtils.getLogger().error("Invalid municipal water ledger. Imports disabled, local treatment remains available.");
        var data = new MunicipalWater();
        data.readable = false;
        return data;
    }
}
