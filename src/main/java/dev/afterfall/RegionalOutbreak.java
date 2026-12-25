package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashMap;
import java.util.Map;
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
    private record History(int losses, int used) {}
    private static final History NONE = new History(0, 0);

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
        return district.report(seed, day, h.losses(), h.used());
    }

    void recordLoss(District district) {
        if (!readable) return;
        History h = history.getOrDefault(district, NONE);
        if (h.losses() == District.MAX_LOSSES) return;
        history.put(district, new History(h.losses() + 1, h.used()));
        setDirty();
    }

    boolean useAid(long seed, District district) {
        if (!readable || report(seed, district).aid() == 0) return false;
        History h = history.getOrDefault(district, NONE);
        history.put(district, new History(h.losses(), h.used() + 1));
        setDirty();
        return true;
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
            entry.putInt("Losses", h.losses());
            entry.putInt("Used", h.used());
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
            if (!entry.contains("X", Tag.TAG_INT) || !entry.contains("Z", Tag.TAG_INT)
                    || !entry.contains("Losses", Tag.TAG_INT) || !entry.contains("Used", Tag.TAG_INT)
                    || losses < 0 || losses > District.MAX_LOSSES || used < 0 || used > District.MAX_AID
                    || data.history.putIfAbsent(district, new History(losses, used)) != null) {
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
