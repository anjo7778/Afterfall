package dev.afterfall;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.afterfall.CampHistory.Condition;
import dev.afterfall.CampHistory.Past;
import dev.afterfall.CampHistory.Site;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;

/** First contact is permanent, including an empty ruin. Subsequent loads use live state. */
final class CampOrigins {
    record Encounter(int x, int z, long day, long lost, int people, int buildings, int trades, Condition condition) {
        static final Codec<Encounter> CODEC = RecordCodecBuilder.create(b -> b.group(
                Codec.INT.fieldOf("X").forGetter(Encounter::x),
                Codec.INT.fieldOf("Z").forGetter(Encounter::z),
                Codec.LONG.fieldOf("Day").forGetter(Encounter::day),
                Codec.LONG.fieldOf("Lost").forGetter(Encounter::lost),
                Codec.INT.fieldOf("People").forGetter(Encounter::people),
                Codec.INT.fieldOf("Buildings").forGetter(Encounter::buildings),
                Codec.INT.fieldOf("Trades").forGetter(Encounter::trades),
                Codec.STRING.xmap(Condition::valueOf, Condition::name).fieldOf("Condition").forGetter(Encounter::condition)
        ).apply(b, Encounter::new));

        Encounter {
            if (day < 1 || lost < 0 || lost > day || people < 0 || buildings < 0 || trades < 0
                    || (people == 0) != (lost > 0) || (people == 0) != (condition == Condition.ABANDONED)) {
                throw new IllegalArgumentException("Invalid camp history");
            }
        }

        double distance(double px, double pz) {
            return Math.hypot(px - x, pz - z);
        }
    }

    private static final Codec<Map<UUID, Encounter>> CODEC = Codec.unboundedMap(
            Codec.STRING.xmap(UUID::fromString, UUID::toString), Encounter.CODEC);
    private final Map<UUID, Encounter> seen = new LinkedHashMap<>();

    // Transient retry budget only. An encounter becomes permanent exclusively through record().
    private final Map<Site, Long> attempts = new LinkedHashMap<>();

    boolean mayAttempt(Site location, long now) {
        var retry = attempts.get(location);
        if (retry != null && now < retry) return false;
        if (attempts.size() >= 64) attempts.remove(attempts.keySet().iterator().next());
        attempts.put(location, now + 200);
        return true;
    }

    boolean compatible(CampJournal receipt) {
        var record = seen.get(receipt.id());
        if (record == null) return true;
        var center = receipt.streets().getFirst();
        var past = receipt.past();
        return record.equals(new Encounter(center.getX(), center.getZ(), past.day(), past.abandoned(),
                past.residents(), past.buildings().size(), past.stock().trades(), past.condition()));
    }

    long firstDay(long seed, Site site) {
        var record = seen.get(site.identity(seed, 0));
        return record == null ? 0 : record.day();
    }

    Encounter nearby(double x, double z, double radius) {
        return seen.values().stream().filter(e -> e.distance(x, z) <= radius)
                .min(Comparator.comparingDouble(e -> e.distance(x, z))).orElse(null);
    }

    boolean record(UUID id, int x, int z, Past past) {
        return seen.putIfAbsent(id, new Encounter(x, z, past.day(), past.abandoned(), past.residents(),
                past.buildings().size(), past.stock().trades(), past.condition())) == null;
    }

    void save(CompoundTag tag) {
        if (!seen.isEmpty()) tag.put("CampOrigins", CODEC.encodeStart(NbtOps.INSTANCE, seen).getOrThrow());
    }

    void load(CompoundTag tag, SettlementData data) {
        if (!tag.contains("CampOrigins")) return;
        CODEC.parse(NbtOps.INSTANCE, tag.get("CampOrigins")).getOrThrow().forEach((id, record) -> {
            var site = data.settlement(id);
            if (record.people() == 0 ? site != null : site == null || site.kind() != SettlementRoster.Owner.FACTION
                    || site.x() != record.x() || site.z() != record.z() || !data.camps.contains(site)) {
                throw new IllegalArgumentException("Mismatched camp history");
            }
            seen.put(id, record);
        });
    }
}
