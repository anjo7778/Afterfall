package dev.afterfall;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.afterfall.Construction.Plan;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;

/** Paid materials awaiting a loaded plot. Remote production is derived from finished work, never added to the physical census. */
final class CampWorkshop {
    private static final Codec<UUID> ID = Codec.STRING.xmap(UUID::fromString, UUID::toString);
    record Kit(UUID id, Plan plan, int prepared) {
        static final Codec<Kit> CODEC = RecordCodecBuilder.create(b -> b.group(
                ID.fieldOf("Id").forGetter(Kit::id),
                Codec.STRING.xmap(Plan::valueOf, Plan::name).fieldOf("Plan").forGetter(Kit::plan),
                Codec.INT.fieldOf("Prepared").forGetter(Kit::prepared)
        ).apply(b, Kit::new));

        Kit {
            if (prepared < 1 || prepared > plan.cells.size()) throw new IllegalArgumentException("Invalid camp kit");
        }

        boolean complete() {
            return prepared == plan.cells.size();
        }
    }

    private static final Codec<Map<UUID, List<Kit>>> CODEC = Codec.unboundedMap(ID, Kit.CODEC.listOf());
    private final Map<UUID, List<Kit>> pending = new LinkedHashMap<>();

    List<Kit> kits(Settlement site) {
        return pending.getOrDefault(site.id(), List.of());
    }

    Kit first(Settlement site) {
        var queue = kits(site);
        return queue.isEmpty() ? null : queue.getFirst();
    }

    // A completed kit can operate off-screen. Transfer moves it from kits to the depot, then
    // the final placement moves it into growth. These three sources are mutually exclusive.
    CampGrowth services(Settlement site, CampStock stock, Depot depot) {
        var physical = stock.growth();
        var result = new CampGrowth(physical.counts(), physical.population(), physical.alert(), java.util.Optional.empty());
        if (stock.building() && depot != null && !site.queue().isEmpty() && depot.prepared() > 0
                && depot.prepared() == stock.plan().cells.size() - Construction.completed(site)) {
            result = physical.finish();
        }
        for (var kit : kits(site)) {
            if (kit.complete()) result = result.start(kit.plan()).finish();
        }
        return result;
    }

    // Project demand only. The saved growth record still reflects real buildings.
    Plan nextNeed(Settlement site, CampStock stock) {
        var demand = stock.building() ? stock.growth().finish() : stock.growth();
        for (var kit : kits(site)) demand = demand.start(kit.plan()).finish();
        return demand.choose(stock);
    }

    // Called once per known-away founder interval, after any active delivery has been fully staged.
    CampStock prepare(Settlement site, CampStock stock, long now) {
        if (!stock.safe(now)) return stock;
        var queue = kits(site);
        if (!queue.isEmpty() && !queue.getLast().complete()) {
            var last = queue.getLast();
            var next = new ArrayList<>(queue);
            next.set(next.size() - 1, new Kit(last.id(), last.plan(), last.prepared() + 1));
            pending.put(site.id(), List.copyOf(next));
            return stock;
        }
        var plan = nextNeed(site, stock);
        if (!stock.funded(plan)) return stock;
        var paid = stock.pay(plan);
        var next = new ArrayList<>(queue);
        next.add(new Kit(UUID.randomUUID(), plan, 1));
        pending.put(site.id(), List.copyOf(next));
        return paid;
    }

    void transfer(Settlement site, Kit kit) {
        if (kit != first(site)) throw new IllegalStateException("Stale camp kit");
        var queue = kits(site);
        if (queue.size() == 1) pending.remove(site.id());
        else pending.put(site.id(), List.copyOf(queue.subList(1, queue.size())));
    }

    void save(CompoundTag tag) {
        if (pending.isEmpty()) tag.remove("CampKits");
        else tag.put("CampKits", CODEC.encodeStart(NbtOps.INSTANCE, pending).getOrThrow());
    }

    void load(CompoundTag tag, SettlementData data) {
        if (!tag.contains("CampKits")) return;
        var used = new HashSet<UUID>();
        for (var site : data.settlements()) for (var order : site.queue()) used.add(order.id());
        CODEC.parse(NbtOps.INSTANCE, tag.get("CampKits")).getOrThrow().forEach((id, queue) -> {
            var site = data.settlement(id);
            if (site == null || !data.camps.contains(site) || queue.isEmpty()) {
                throw new IllegalArgumentException("Orphan camp kit");
            }
            for (int i = 0; i < queue.size(); i++) {
                var kit = queue.get(i);
                if (!used.add(kit.id()) || (i + 1 < queue.size() && !kit.complete())) {
                    throw new IllegalArgumentException("Repeated or out-of-order camp kit");
                }
            }
            pending.put(id, List.copyOf(queue));
        });
    }
}
