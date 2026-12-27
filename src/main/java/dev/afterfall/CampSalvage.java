package dev.afterfall;

import dev.afterfall.Construction.Order;
import dev.afterfall.Construction.Plan;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Retired lots are not operating buildings. Their unused materials enter camp stock once. */
final class CampSalvage {
    private record Lot(UUID site, Order order, int completed, int uncertainThrough, boolean sponsored) {}
    private record Spare(int stone, int boards) {
        Spare {
            if (stone < 0 || boards < 0) throw new IllegalArgumentException("Negative salvage");
        }
    }
    private final Map<UUID,Lot> lots = new LinkedHashMap<>();
    private final Map<UUID,Spare> bank = new LinkedHashMap<>();

    // Released player collateral stays at its original depot. Never enter the camp economy.
    record SponsorReturn(UUID order, UUID donor, int x, int y, int z, int stone) {
        SponsorReturn {
            if (order==null || donor==null || stone<1 || stone>2)
                throw new IllegalArgumentException("Invalid sponsor return");
        }
    }
    private final Map<UUID,SponsorReturn> returns = new LinkedHashMap<>();

    SponsorReturn byOrder(UUID order) { return returns.get(order); }

    boolean consumeRecorded(RefundJournal.Credit c) {
        var expected = new SponsorReturn(c.order(), c.donor(), c.x(), c.y(), c.z(), c.stone());
        return lots.get(c.order()).site().equals(c.site()) && returns.remove(c.order(), expected);
    }

    SponsorReturn available(Settlement site, UUID donor) {
        for (var entry : returns.entrySet()) {
            if (lots.get(entry.getKey()).site().equals(site.id()) && entry.getValue().donor().equals(donor))
                return entry.getValue();
        }
        return null;
    }

    boolean collectReturn(Settlement site, UUID donor, SponsorReturn expected) {
        if (expected==null || available(site,donor)!=expected) return false;
        return returns.remove(expected.order(),expected);
    }

    boolean blocked(Order proposed) {
        return lots.values().stream().anyMatch(lot -> lot.order().conflicts(proposed));
    }

    CampStock retire(Settlement site, CampStock stock, int through, Depot original) {
        var order = site.queue().getFirst();
        var plan = order.plan();
        var old = bank.getOrDefault(site.id(), new Spare(0,0));
        int stone = plan.remaining(Construction.Material.COBBLESTONE, through);
        int boards = 4 * plan.remaining(Construction.Material.OAK_LOG, through)
                + plan.remaining(Construction.Material.OAK_PLANKS, through);
        if (original.sponsor().isPresent()) {
            if (stone>0) returns.put(order.id(),new SponsorReturn(order.id(),original.sponsor().orElseThrow(),
                    original.x(),original.y(),original.z(),stone));
            lots.put(order.id(),new Lot(site.id(),order,Construction.completed(site),through,true));
            return stock;
        }
        var spare = new Spare(Math.addExact(old.stone(),stone),Math.addExact(old.boards(),boards));
        var growth = stock.growth();
        var idle = new CampGrowth(growth.counts(),growth.population(),growth.alert(),Optional.empty());
        var freed = new CampStock(stock.food(),stock.stone(),stock.timber(),stock.built(),false,
                stock.sources(),stock.surveyUntil(),stock.trades(),stock.salvage(),stock.shelterFirst(),Optional.of(idle));
        lots.put(order.id(),new Lot(site.id(),order,Construction.completed(site),through,false));
        bank.put(site.id(),spare);
        return collect(site,freed);
    }

    CampStock collect(Settlement site, CampStock stock) {
        var spare = bank.get(site.id());
        if (spare == null) return stock;
        int stone = Math.min(spare.stone(),CampStock.Good.STONE.cap-stock.stone());
        int timber = Math.min(spare.boards()/4,CampStock.Good.TIMBER.cap-stock.timber());
        int left = spare.stone()-stone, boards = spare.boards()-4*timber;
        if (left==0 && boards==0) bank.remove(site.id());
        else bank.put(site.id(),new Spare(left,boards));
        if (stone==0 && timber==0) return stock;
        return new CampStock(stock.food(),stock.stone()+stone,stock.timber()+timber,stock.built(),
                stock.building(),stock.sources(),stock.surveyUntil(),stock.trades(),stock.salvage(),
                stock.shelterFirst(),stock.history());
    }

    void save(CompoundTag tag) {
        if (lots.isEmpty()) return;
        var rows = new ListTag();
        for (var lot : lots.values()) {
            var order = lot.order();
            var row = new CompoundTag();
            row.putUUID("Site",lot.site());
            row.putUUID("Order",order.id());
            row.putString("Plan",order.plan().name());
            row.putIntArray("Plot",new int[]{order.x(),order.y(),order.z()});
            row.putInt("Completed",lot.completed());
            row.putInt("Through",lot.uncertainThrough());
            if (lot.sponsored()) row.putBoolean("Sponsored", true);
            var refund = returns.get(order.id());
            if (refund!=null) {
                row.putUUID("Donor",refund.donor());
                row.putIntArray("Depot",new int[]{refund.x(),refund.y(),refund.z()});
            }
            rows.add(row);
        }
        tag.put("RetiredCampLots",rows);
        var balances = new ListTag();
        bank.forEach((id,spare)->{
            var row = new CompoundTag();
            row.putUUID("Site",id);
            row.putInt("Stone",spare.stone());
            row.putInt("Boards",spare.boards());
            balances.add(row);
        });
        tag.put("CampSpare",balances);
    }

    void load(CompoundTag tag, SettlementData data) {
        if (!tag.contains("RetiredCampLots") && !tag.contains("CampSpare")) return;
        if (!(tag.get("RetiredCampLots") instanceof ListTag rows) || !(tag.get("CampSpare") instanceof ListTag balances))
            throw new IllegalArgumentException("Missing salvage records");
        var capacity = new LinkedHashMap<UUID, Spare>();
        for (Tag raw : rows) {
            var row = (CompoundTag)raw;
            var site = data.settlement(row.getUUID("Site"));
            int[] p = row.getIntArray("Plot");
            var order = new Order(row.getUUID("Order"),Plan.valueOf(row.getString("Plan")),p[0],p[1],p[2]);
            if (!row.contains("Completed", Tag.TAG_INT) || !row.contains("Through", Tag.TAG_INT))
                throw new IllegalArgumentException("Incomplete lot progress");
            int done = row.getInt("Completed"), through = row.getInt("Through");
            if (p.length!=3 || site==null || !data.camps.contains(site) || done<0 || done>=through
                    || through>order.plan().cells.size() || lots.containsKey(order.id())
                    || data.settlements().stream().flatMap(s->s.queue().stream()).anyMatch(o->o.id().equals(order.id())))
                throw new IllegalArgumentException("Invalid retired lot");
            if (row.contains("Donor") || row.contains("Depot")) {
                int[] pos=row.getIntArray("Depot");
                if (pos.length!=3 || order.plan()!=Plan.BARRICADE_V1 || through>=3
                        || Math.hypot((double)pos[0]-site.x(),(double)pos[2]-site.z())>32)
                    throw new IllegalArgumentException("Invalid return");
                returns.put(order.id(),new SponsorReturn(order.id(),row.getUUID("Donor"),pos[0],pos[1],pos[2],3-through));
            }
            boolean sponsored = returns.containsKey(order.id()) || row.getBoolean("Sponsored");
            lots.put(order.id(),new Lot(site.id(),order,done,through,sponsored));
            if (!sponsored) {
                var old = capacity.getOrDefault(site.id(), new Spare(0,0));
                var plan = order.plan();
                capacity.put(site.id(), new Spare(
                        Math.addExact(old.stone(), plan.remaining(Construction.Material.COBBLESTONE, through)),
                        Math.addExact(old.boards(), 4 * plan.remaining(Construction.Material.OAK_LOG, through)
                                + plan.remaining(Construction.Material.OAK_PLANKS, through))));
            }
        }
        for (Tag raw : balances) {
            var row = (CompoundTag)raw;
            UUID id = row.getUUID("Site");
            var spare = new Spare(row.getInt("Stone"),row.getInt("Boards"));
            var limit = capacity.get(id);
            if (!row.contains("Stone", Tag.TAG_INT) || !row.contains("Boards", Tag.TAG_INT)
                    || limit == null || spare.stone() > limit.stone() || spare.boards() > limit.boards()
                    || bank.putIfAbsent(id,spare)!=null)
                throw new IllegalArgumentException("Invalid spare balance");
        }
    }
}
