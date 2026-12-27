package dev.afterfall;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.afterfall.Construction.Plan;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;

/** Uncommitted camp supplies. Paid construction cargo lives exclusively in Depot. */
record CampStock(int food, int stone, int timber, int built, boolean building, int sources, long surveyUntil,
                 int trades, Map<Good, Integer> salvage, boolean shelterFirst, Optional<CampGrowth> history) {
    CampStock(int food, int stone, int timber, int built, boolean building, int sources, long surveyUntil, int trades) {
        this(food, stone, timber, built, building, sources, surveyUntil, trades, Map.of(), false, Optional.empty());
    }

    static final int DANGER = -2;
    static final int UNSAFE = -1;
    static final CampStock EMPTY = new CampStock(0, 0, 0, 0, false, UNSAFE, 0, 0);
    static final Codec<CampStock> CODEC = RecordCodecBuilder.create(b -> b.group(
            Codec.INT.fieldOf("Food").forGetter(CampStock::food),
            Codec.INT.fieldOf("Stone").forGetter(CampStock::stone),
            Codec.INT.fieldOf("Timber").forGetter(CampStock::timber),
            Codec.INT.fieldOf("Built").forGetter(CampStock::built),
            Codec.BOOL.fieldOf("Building").forGetter(CampStock::building),
            Codec.INT.fieldOf("Sources").forGetter(CampStock::sources),
            Codec.LONG.fieldOf("SurveyUntil").forGetter(CampStock::surveyUntil),
            Codec.INT.fieldOf("Trades").forGetter(CampStock::trades),
            Codec.unboundedMap(Codec.STRING.xmap(Good::valueOf, Good::name), Codec.INT)
                    .optionalFieldOf("Salvage", Map.of()).forGetter(CampStock::salvage),
            Codec.BOOL.optionalFieldOf("ShelterFirst", false).forGetter(CampStock::shelterFirst),
            CampGrowth.CODEC.optionalFieldOf("Growth").forGetter(CampStock::history)
    ).apply(b, CampStock::new));

    enum Good {
        FOOD(1, 8), STONE(2, 32), TIMBER(4, 32),
        WATER(8, 8), FIBER(16, 6), HERBS(32, 4), CLAY(64, 6), SAND(128, 6),
        SEEDS(256, 4), FUEL(512, 6), METAL(1024, 6);
        final int bit;
        final int cap;
        Good(int bit, int cap) {
            this.bit = bit;
            this.cap = cap;
        }
    }

    record Exchange(CampStock buyer, CampStock seller) {}

    CampStock {
        if (history.isEmpty()) history = Optional.of(CampGrowth.legacy(built, building, shelterFirst));
        salvage = Map.copyOf(salvage);
        salvage.forEach((good, units) -> {
            if (good.bit <= Good.TIMBER.bit || units <= 0 || units > good.cap) {
                throw new IllegalArgumentException("Invalid salvage");
            }
        });
        if (food < 0 || food > 8 || stone < 0 || stone > Good.STONE.cap || timber < 0 || timber > Good.TIMBER.cap
                || built < 0 || history.orElseThrow().total() != built
                || history.orElseThrow().active().isPresent() != building
                || sources < UNSAFE || sources >= (Good.METAL.bit << 1) || surveyUntil < 0 || trades < 0) {
            throw new IllegalArgumentException("Invalid camp stock");
        }
    }

    CampGrowth growth() {
        return history.orElseThrow();
    }

    CampStock observe(int residents, Integer available, long now) {
        var next = growth().observe(residents, available);
        return new CampStock(food, stone, timber, built, building, available == null ? sources : Math.max(UNSAFE, available),
                available == null ? surveyUntil : Long.MAX_VALUE, trades, salvage, shelterFirst, Optional.of(next));
    }

    CampStock survey(int available, long now) {
        return observe(growth().population(), available, now);
    }

    boolean safe(long now) {
        // SurveyUntil remains in older saves. Only a new observation changes whether the routes are safe.
        return now >= 0 && sources != UNSAFE;
    }

    int count(Good good) {
        return switch (good) {
            case FOOD -> food;
            case STONE -> stone;
            case TIMBER -> timber;
            default -> salvage.getOrDefault(good, 0);
        };
    }

    private CampStock change(Good good, int delta) {
        var items = salvage;
        if (good.bit > Good.TIMBER.bit) {
            var copy = new EnumMap<Good, Integer>(Good.class);
            copy.putAll(salvage);
            int next = count(good) + delta;
            if (next == 0) copy.remove(good);
            else copy.put(good, next);
            items = copy;
        }
        return new CampStock(food + (good == Good.FOOD ? delta : 0), stone + (good == Good.STONE ? delta : 0),
                timber + (good == Good.TIMBER ? delta : 0), built, building, sources, surveyUntil, trades, items, shelterFirst, history);
    }

    CampStock feed() {
        return change(Good.FOOD, -1);
    }

    Plan plan() {
        return growth().choose(this);
    }

    static int cost(Plan plan, Good good) {
        if (good == Good.STONE) return plan.stoneCost;
        if (good == Good.TIMBER) return plan.timberCost;
        return switch (plan) {
            case HOUSE_V1 -> good == Good.SAND ? 2 : 0;
            case FARM_V1 -> good == Good.SEEDS ? 2 : 0;
            case WELL_V1 -> good == Good.WATER || good == Good.CLAY ? 1 : 0;
            case PURIFIER_V1 -> good == Good.FUEL || good == Good.METAL || good == Good.WATER ? 2 : 0;
            case WORKSHOP_V1, GUARD_STATION_V1 -> good == Good.METAL ? 3 : 0;
            case CLINIC_V1 -> good == Good.HERBS || good == Good.FIBER || good == Good.SAND ? 2 : 0;
            case KITCHEN_V1 -> good == Good.FUEL ? 2 : 0;
            case TRADING_POST_V1, WATCHTOWER_V1 -> good == Good.FIBER ? 2 : 0;
            default -> 0;
        };
    }

    boolean affords(Plan plan) {
        for (var good : Good.values()) if (count(good) < cost(plan, good)) return false;
        return true;
    }

    private int reserve(Good good, Plan target) {
        if (good == Good.FOOD) return Math.min(Good.FOOD.cap, Math.max(2, growth().population()));
        return target == null ? 0 : cost(target, good);
    }

    Good shortage() {
        return shortage(building ? null : plan());
    }

    Good shortage(Plan target) {
        for (var good : Good.values()) if (count(good) < reserve(good, target)) return good;
        return null;
    }

    CampStock produce(long now) {
        return produce(now, growth());
    }

    CampStock produce(long now, CampGrowth services) {
        if (!safe(now)) return this;
        int farms = services.count(Plan.FARM_V1);
        int kitchens = services.count(Plan.KITCHEN_V1);
        int meals = Math.min(Good.FOOD.cap - food, farms + Math.min(farms, kitchens));
        return meals == 0 ? this : change(Good.FOOD, meals);
    }

    // Only one unit per work interval. Secure necessities first, then diversify trade stock.
    CampStock forage(long now) {
        return forage(now, building ? null : plan(), growth());
    }

    CampStock forage(long now, Plan target, CampGrowth services) {
        if (!safe(now)) return this;
        int available = sources;
        // Farm output was already credited by produce(). Gather food only from surveyed terrain.
        if (services.count(Plan.WELL_V1) > 0) available |= Good.WATER.bit;
        Good best = null;
        for (var good : Good.values()) {
            if ((available & good.bit) == 0 || count(good) == good.cap) continue;
            if (count(good) < reserve(good, target)) return change(good, 1);
            if (best == null || count(good) * best.cap < count(best) * good.cap) best = good;
        }
        return best == null ? this : change(best, 1);
    }

    private CampStock swap(Good receive, Good give) {
        var result = change(receive, 1).change(give, -1);
        return new CampStock(result.food, result.stone, result.timber, built, building, sources, surveyUntil, trades + 1,
                result.salvage, shelterFirst, history);
    }

    Exchange barter(CampStock other, long now) {
        return barter(other, now, building ? null : plan(), other.building ? null : other.plan());
    }

    Exchange barter(CampStock other, long now, Plan target, Plan theirs) {
        var want = shortage(target);
        if (want == null || !other.safe(now) || other.count(want) <= other.reserve(want, theirs)) return null;
        Good offer = null;
        var preferred = other.shortage(theirs);
        for (var give : Good.values()) {
            if (give == want || count(give) == 0 || other.count(give) == give.cap) continue;
            if (want != Good.FOOD && count(give) <= reserve(give, target)) continue;
            if (give == preferred) {
                offer = give;
                break;
            }
            if (offer == null || (offer.bit <= Good.TIMBER.bit && give.bit > Good.TIMBER.bit)) offer = give;
        }
        return offer == null ? null : new Exchange(swap(want, offer), other.swap(offer, want));
    }

    boolean ready() {
        return !building && funded(plan());
    }

    boolean funded(Plan target) {
        return target != null && food >= reserve(Good.FOOD, target) && affords(target);
    }

    CampStock commit() {
        if (!ready()) throw new IllegalStateException("Unfunded camp order");
        var target = plan();
        return pay(target).activate(target);
    }

    CampStock pay(Plan target) {
        if (!funded(target)) throw new IllegalStateException("Unfunded camp kit");
        var paid = this;
        for (var good : Good.values()) {
            int amount = cost(target, good);
            if (amount > 0) paid = paid.change(good, -amount);
        }
        return paid;
    }

    CampStock activate(Plan target) {
        return new CampStock(food, stone, timber, built, true, sources, surveyUntil,
                trades, salvage, false, Optional.of(growth().start(target)));
    }

    CampStock finish() {
        if (!building) throw new IllegalStateException("No camp order");
        return new CampStock(food, stone, timber, built + 1, false, sources, surveyUntil, trades, salvage,
                false, Optional.of(growth().finish()));
    }
}
