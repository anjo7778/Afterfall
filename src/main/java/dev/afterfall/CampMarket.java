package dev.afterfall;

import com.mojang.serialization.Codec;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;

/** Barter is a ledger transfer. Never trade a delivery reservation or a player's inventory. */
final class CampMarket {
    final CampWorkshop workshop = new CampWorkshop();
    private static final Codec<Map<UUID, CampStock>> CODEC = Codec.unboundedMap(
            Codec.STRING.xmap(UUID::fromString, UUID::toString), CampStock.CODEC);
    private final Map<UUID, CampStock> stores = new LinkedHashMap<>();

    // Player stores contain actual bread deposits. They never participate in NPC barter.
    private static final Codec<Map<UUID, Integer>> PANTRIES = Codec.unboundedMap(
            Codec.STRING.xmap(UUID::fromString, UUID::toString), Codec.intRange(1, 64));
    private final Map<UUID, Integer> pantries = new LinkedHashMap<>();

    int bread(Settlement site) {
        return pantries.getOrDefault(site.id(), 0);
    }

    boolean deposit(Settlement site, UUID owner) {
        if (site.kind() != SettlementRoster.Owner.PLAYER || !site.owner().equals(owner) || bread(site) >= 64) return false;
        pantries.put(site.id(), bread(site) + 1);
        return true;
    }

    boolean takeMeal(Settlement site) {
        if (site.kind() == SettlementRoster.Owner.FACTION) {
            var stock = get(site);
            if (stock.food() == 0) return false;
            put(site, stock.feed());
        } else {
            int meals = bread(site);
            if (meals == 0) return false;
            if (meals == 1) pantries.remove(site.id());
            else pantries.put(site.id(), meals - 1);
        }
        return true;
    }

    CampStock get(Settlement site) {
        return stores.getOrDefault(site.id(), CampStock.EMPTY);
    }

    boolean contains(Settlement site) {
        return stores.containsKey(site.id());
    }

    void put(Settlement site, CampStock stock) {
        stores.put(site.id(), stock);
    }

    // A known unload retains the last observation until the camp can survey the area again.
    boolean turn(SettlementRoster roster, Settlement site, long now, Integer survey, boolean needsMeal,
                 boolean remote, Depot depot) {
        var stock = get(site).observe(roster.population(site.id()), survey, now);
        var services = remote ? workshop.services(site, stock, depot) : stock.growth();
        stock = stock.produce(now, services);
        stock = stock.forage(now, workshop.nextNeed(site, stock), services);
        var target = workshop.nextNeed(site, stock);
        if (stock.shortage(target) != null) {
            Settlement partner = null;
            CampStock.Exchange best = null;
            double distance = services.count(Construction.Plan.TRADING_POST_V1) > 0 ? 384 : 256;
            for (var entry : stores.entrySet()) {
                if (site.id().equals(entry.getKey())) continue;
                var other = roster.settlement(entry.getKey());
                double range = Math.hypot(site.x() - other.x(), site.z() - other.z());
                if (range > distance) continue;
                var swap = stock.barter(entry.getValue(), now, target, workshop.nextNeed(other, entry.getValue()));
                if (swap == null) continue;
                distance = range;
                partner = other;
                best = swap;
            }
            if (best != null) {
                stock = best.buyer();
                put(partner, best.seller());
            }
        }
        boolean feed = needsMeal && stock.food() > 0;
        put(site, feed ? stock.feed() : stock);
        return feed;
    }

    void close(Settlement site, long now) {
        if (stores.containsKey(site.id())) put(site, get(site).survey(CampStock.UNSAFE, now));
    }

    void save(CompoundTag tag) {
        workshop.save(tag);
        if (!pantries.isEmpty()) tag.put("PlayerPantries", PANTRIES.encodeStart(NbtOps.INSTANCE, pantries).getOrThrow());
        if (!stores.isEmpty()) tag.put("CampStores", CODEC.encodeStart(NbtOps.INSTANCE, stores).getOrThrow());
    }

    void load(CompoundTag tag, SettlementData data) {
        if (tag.contains("PlayerPantries")) {
            PANTRIES.parse(NbtOps.INSTANCE, tag.get("PlayerPantries")).getOrThrow().forEach((id, count) -> {
                var site = data.settlement(id);
                if (site == null || site.kind() != SettlementRoster.Owner.PLAYER) {
                    throw new IllegalArgumentException("Orphan player pantry");
                }
                pantries.put(id, count);
            });
        }
        if (!tag.contains("CampStores")) return;
        // Count membership once, including unloaded guards. Delivery assignments and patrols are not citizens.
        var census = new LinkedHashMap<UUID, Integer>();
        for (var person : data.survivors()) {
            person.settlement().ifPresent(home -> census.merge(home, 1, Integer::sum));
        }
        var saved = CODEC.parse(NbtOps.INSTANCE, tag.get("CampStores")).getOrThrow();
        saved.forEach((id, stock) -> {
            var site = data.settlement(id);
            if (site == null || site.kind() != SettlementRoster.Owner.FACTION
                    || !site.equals(data.civilianHome(site.owner())) || data.ration(site.owner()) == null
                    || (stock.building() && (site.queue().size() != 1 || site.queue().getFirst().plan() != stock.plan()))) {
                throw new IllegalArgumentException("Orphan camp stock");
            }
            int residents = census.getOrDefault(id, 0);
            // Only the cached count is derived. Do not renew the survey or simulate a work interval.
            put(site, stock.growth().population() == residents ? stock : stock.observe(residents, null, 0));
        });
    }

    void verifyOrders(SettlementData data) {
        stores.forEach((id, stock) -> {
            if (stock.building() && !data.assigned(data.settlement(id))) {
                throw new IllegalArgumentException("Missing camp delivery");
            }
        });
    }
}
