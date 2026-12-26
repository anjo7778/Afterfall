package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;

/** Sparse Overworld ledger. Time changes are O(1) even after a large time skip. */
final class RegionalOutbreak extends SavedData {
    static final String FILE_NAME = "afterfall_outbreak";
    private static final Factory<RegionalOutbreak> FACTORY =
            new Factory<>(RegionalOutbreak::new, RegionalOutbreak::load);
    private static final class History {
        boolean posted;
        int losses;
        int used;
        final EnumMap<DistrictService, Integer> spent = new EnumMap<>(DistrictService.class);

        History(int losses, int used) {
            this.losses = losses;
            this.used = used;
        }
    }

    private static final History NONE = new History(0, 0);
    private boolean dispatching;
    private boolean posting;

    private final Map<District, History> history = new HashMap<>();
    private long day = 1;
    private boolean readable = true;

    static RegionalOutbreak get(ServerLevel overworld) {
        return fromStorage(overworld.getDataStorage(), OutbreakCalendar.day(overworld.getDayTime()));
    }

    static RegionalOutbreak fromStorage(DimensionDataStorage storage, long calendarDay) {
        RegionalOutbreak data = storage.computeIfAbsent(FACTORY, FILE_NAME);
        data.advance(calendarDay);
        return data;
    }

    boolean readable() {
        return readable;
    }

    long day() {
        return day;
    }

    void advance(long calendarDay) {
        if (readable && calendarDay > day) {
            day = calendarDay;
            setDirty();
        }
    }

    District.Report report(long seed, District district) {
        if (!readable) throw new IllegalStateException("Unsupported outbreak data");
        History h = history.getOrDefault(district, NONE);
        return district.report(seed, day, h.losses, h.used);
    }

    boolean posted(District district) {
        return history.getOrDefault(district, NONE).posted;
    }

    boolean postTeam(District district, BooleanSupplier deploy) {
        if (!readable || posting || posted(district)) return false;
        posting = true;
        try {
            if (!deploy.getAsBoolean()) return false;
            history.computeIfAbsent(district, key -> new History(0, 0)).posted = true;
            setDirty();
            return true;
        } finally {
            posting = false;
        }
    }

    void recordLoss(District district) {
        if (!readable) return;
        History h = history.computeIfAbsent(district, key -> new History(0, 0));
        if (h.losses == District.MAX_LOSSES) return;
        h.losses++;
        setDirty();
    }

    boolean useAid(long seed, District district) {
        if (!readable || report(seed, district).aid() == 0) return false;
        history.computeIfAbsent(district, key -> new History(0, 0)).used++;
        setDirty();
        return true;
    }

    int remaining(long seed, District district, DistrictService service) {
        if (!readable) return 0;
        History h = history.getOrDefault(district, NONE);
        return service.remaining(report(seed, district).stage(), h.spent.getOrDefault(service, 0));
    }

    // Server thread only. Inventory and targeting hooks may re-enter dispatch.
    boolean dispatch(long seed, District district, DistrictService service, BooleanSupplier action) {
        if (dispatching || remaining(seed, district, service) == 0) return false;
        dispatching = true;
        try {
            if (!action.getAsBoolean()) return false;
            history.computeIfAbsent(district, key -> new History(0, 0)).spent.merge(service, 1, Integer::sum);
            setDirty();
            return true;
        } finally {
            dispatching = false;
        }
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (!readable) throw new IllegalStateException("Refusing to overwrite unsupported outbreak data");
        tag.putInt("Version", SaveVersion.CURRENT);
        tag.putLong("Day", day);
        ListTag districts = new ListTag();
        history.forEach((district, h) -> {
            CompoundTag entry = new CompoundTag();
            entry.putInt("X", district.x());
            entry.putInt("Z", district.z());
            entry.putInt("Losses", h.losses);
            entry.putInt("Used", h.used);
            if (h.posted) entry.putBoolean("TeamPostedV1", true);
            if (!h.spent.isEmpty()) {
                CompoundTag calls = new CompoundTag();
                for (DistrictService service : DistrictService.values()) {
                    calls.putInt(service.id, h.spent.getOrDefault(service, 0));
                }
                entry.put("DispatchV1", calls);
            }
            districts.add(entry);
        });
        tag.put("Districts", districts);
        return tag;
    }

    static RegionalOutbreak load(CompoundTag tag, HolderLookup.Provider registries) {
        RegionalOutbreak data = new RegionalOutbreak();
        if (tag.getInt("Version") != SaveVersion.CURRENT || tag.getLong("Day") < 1
                || !(tag.get("Districts") instanceof ListTag entries)
                || (!entries.isEmpty() && entries.getElementType() != Tag.TAG_COMPOUND)) {
            return unsupported();
        }
        data.day = tag.getLong("Day");
        for (int i = 0; i < entries.size(); i++) {
            CompoundTag entry = entries.getCompound(i);
            District district = new District(entry.getInt("X"), entry.getInt("Z"));
            int losses = entry.getInt("Losses");
            int used = entry.getInt("Used");
            History h = new History(losses, used);
            if (entry.contains("TeamPostedV1")) {
                if (!entry.contains("TeamPostedV1", Tag.TAG_BYTE) || entry.getByte("TeamPostedV1") != 1) return unsupported();
                h.posted = true;
            }
            // Legacy v1 entries predate dispatch. A present record must be complete.
            if (entry.contains("DispatchV1")) {
                if (!(entry.get("DispatchV1") instanceof CompoundTag calls)
                        || calls.size() != DistrictService.values().length) return unsupported();
                for (DistrictService service : DistrictService.values()) {
                    int spent = calls.getInt(service.id);
                    if (!calls.contains(service.id, Tag.TAG_INT) || spent < 0
                            || spent > service.remaining(District.Stage.OPEN, 0)) return unsupported();
                    if (spent > 0) h.spent.put(service, spent);
                }
            }
            if (!entry.contains("X", Tag.TAG_INT) || !entry.contains("Z", Tag.TAG_INT)
                    || !entry.contains("Losses", Tag.TAG_INT) || !entry.contains("Used", Tag.TAG_INT)
                    || losses < 0 || losses > District.MAX_LOSSES || used < 0 || used > District.MAX_AID
                    || data.history.putIfAbsent(district, h) != null) {
                return unsupported();
            }
        }
        return data;
    }

    // Throwing from a SavedData loader can cause a fresh record to be created instead.
    private static RegionalOutbreak unsupported() {
        LogUtils.getLogger().error("Unsupported or invalid afterfall_outbreak.dat. Regional gameplay disabled. Check your save and mod version.");
        RegionalOutbreak data = new RegionalOutbreak();
        data.readable = false;
        return data;
    }
}
