package dev.afterfall;

import dev.afterfall.Construction.Material;
import dev.afterfall.SettlementRoster.Settlement;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;

/** Founder reserve. In-flight units remain counted at the source until the same SavedData mutation credits the destination. */
final class SupplyWarehouse {
    enum Good {
        BREAD(null), STONE(Material.COBBLESTONE), LOG(Material.OAK_LOG), PLANK(Material.OAK_PLANKS);
        final Material material;
        Good(Material material) { this.material=material; }
    }

    record Trip(UUID carrier,Good good,UUID order,boolean carrying) {}
    static final class Store {
        final BlockPos pickup,drop;
        final int[] stock=new int[Good.values().length];
        Trip trip;

        Store(BlockPos pickup,BlockPos drop) {
            this.pickup=pickup.immutable();
            this.drop=drop.immutable();
        }

        int count(Good g) { return stock[g.ordinal()]; }
        boolean empty() { return Arrays.stream(stock).allMatch(n->n==0); }
    }

    private final SettlementData data;
    private final Map<UUID,Store> stores=new HashMap<>();
    SupplyWarehouse(SettlementData data) { this.data=data; }
    Store get(Settlement s) { return stores.get(s.id()); }
    boolean busy(Settlement s) { return get(s)!=null && get(s).trip!=null; }

    private static boolean valid(Settlement s,BlockPos pickup,BlockPos drop) {
        return s!=null && s.kind()==SettlementRoster.Owner.PLAYER && pickup.getY()==drop.getY()
                && Math.hypot(pickup.getX()-s.x(),pickup.getZ()-s.z())<=32
                && Math.hypot(drop.getX()-s.x(),drop.getZ()-s.z())<=32
                && !pickup.closerThan(drop,5) && pickup.closerThan(drop,33);
    }

    private boolean editable(Settlement s,UUID owner) {
        return editable(s,owner,false);
    }

    private boolean editable(Settlement s,UUID owner,boolean recall) {
        var office=data.governors.office(s);
        return s.kind()==SettlementRoster.Owner.PLAYER && data.mutable(s) && !data.disputed(s)
                && s.owner().equals(owner) && !data.assigned(s)
                && (office==null ? recall : office.mode()==Governor.Mode.PAUSED);
    }

    boolean mark(Settlement s,UUID owner,BlockPos pickup) {
        var depot=data.depot(s);
        if (!editable(s,owner) || depot==null || !valid(s,pickup,CivilianDelivery.position(depot))
                || (get(s)!=null && !get(s).empty())) return false;
        stores.put(s.id(),new Store(pickup,CivilianDelivery.position(depot)));
        data.setDirty();
        return true;
    }

    // Only reallocate existing stock. No access to player inventory, containers or a separate save.
    boolean reserve(Settlement s,UUID owner,Good g) {
        var w=get(s);
        if (w==null || !editable(s,owner) || busy(s) || w.count(g)>=32) return false;
        if (g==Good.BREAD) {
            if (!data.camps.takeMeal(s)) return false;
        } else {
            var d=data.depot(s);
            if (d==null || !w.drop.equals(CivilianDelivery.position(d)) || d.count(g.material)<1
                    || !data.update(s,d,d.change(g.material,-1))) return false;
        }
        w.stock[g.ordinal()]++;
        data.setDirty();
        return true;
    }

    private boolean transfer(Settlement s,Store w,Good g,long now) {
        return transfer(s,w,g,now,true);
    }

    private boolean transfer(Settlement s,Store w,Good g,long now,boolean finishTrip) {
        // One unit stays in stock until the assigned courier reaches the drop.
        int reserved=!finishTrip && w.trip!=null && w.trip.good()==g ? 1 : 0;
        if (w.count(g)<=reserved) return false;
        if (g==Good.BREAD) {
            if (!data.deposit(s,s.owner(),now)) return false;
        } else {
            var d=data.depot(s);
            if (data.assigned(s) || (d!=null && !CivilianDelivery.position(d).equals(w.drop))) return false;
            var base=d!=null?d:new Depot(w.drop.getX(),w.drop.getY(),w.drop.getZ(),0,0,0,Optional.empty(),false);
            if (base.count(g.material)>=32 || !data.update(s,d,base.change(g.material,1))) return false;
        }
        w.stock[g.ordinal()]--;
        if (finishTrip && w.trip!=null && w.trip.good()==g) w.trip=null;
        data.setDirty();
        return true;
    }

    boolean recall(Settlement s,UUID owner,long now) {
        var w=get(s);
        if (w==null || !editable(s,owner,true)) return false;
        if (busy(s)) {
            w.trip=null;
            data.setDirty();
            return true;
        }
        for (var g:Good.values()) if (transfer(s,w,g,now)) return true;
        return false;
    }

    private boolean needed(Settlement s,Store w,Good g) {
        if (w.count(g)==0) return false;
        if (g==Good.BREAD) return data.camps.bread(s)<2;
        var d=data.depot(s);
        if (data.assigned(s) || s.queue().isEmpty() || (d!=null && !CivilianDelivery.position(d).equals(w.drop))) return false;
        var head=s.queue().getFirst();
        int count=d==null?0:d.count(g.material);
        return Governor.shell(head.plan()) && count<32 && head.plan().remaining(g.material,Construction.completed(s))>count;
    }

    private static boolean point(ServerLevel l,ServerPlayer p,BlockPos pos) {
        return l.hasChunkAt(pos) && l.isPositionEntityTicking(pos) && l.getWorldBorder().isWithinBounds(pos)
                && l.mayInteract(p,pos) && l.isEmptyBlock(pos) && l.isEmptyBlock(pos.above())
                && l.getBlockState(pos.below()).isFaceSturdy(l,pos.below(),net.minecraft.core.Direction.UP);
    }

    private boolean eligible(ServerLevel l,Settlement s,UUID id,Good g) {
        var d=data.depot(s);
        return data.civilianHome(id)==s && (d==null || !d.worker().filter(id::equals).isPresent())
                && (g==Good.BREAD || data.canWorkAway(id))
                && l.getEntity(id) instanceof Villager && GovernorCommands.available(l,data,s,id);
    }

    // Called immediately before the resident's due ration step. Never take over a live haul.
    void feedAway(ServerLevel level, Settlement s, UUID id, long now) {
        var w = get(s);
        if (w == null || w.count(Good.BREAD) == 0 || !data.mutable(s)
                || data.disputed(s) || data.camps.bread(s) != 0 || data.memberHome(id) != s) return;
        var food = data.ration(id);
        if (food == null || !food.unloaded() || food.bread() != 0 || data.canWorkAway(id)
                || now - food.lastTick() < Ration.INTERVAL || level.getEntity(id) != null) return;
        var office = data.governors.office(s);
        if (office == null || office.mode() != Governor.Mode.AUTO || data.civilianHome(office.citizen()) != s
                || !GovernorCommands.founder(level, s.owner()) || level.getEntity(office.citizen()) != null
                || !GovernorCommands.available(level, data, s, office.citizen())
                || level.hasChunkAt(w.pickup) || level.hasChunkAt(w.drop)) return;
        transfer(s, w, Good.BREAD, now, false);
    }

    void tick(ServerLevel l) {
        for (var entry:stores.entrySet()) {
            var s=data.settlement(entry.getKey());
            if (s!=null && !entry.getValue().empty()) step(l,s,entry.getValue());
        }
    }

    private void step(ServerLevel l,Settlement s,Store w) {
        var office=data.governors.office(s);
        if (!data.mutable(s) || data.disputed(s) || office==null || office.mode()!=Governor.Mode.AUTO
                || !GovernorCommands.founder(l,s.owner()) || !(l.getPlayerByUUID(s.owner()) instanceof ServerPlayer p)
                || !GovernorCommands.available(l,data,s,office.citizen())
                || !point(l,p,w.pickup) || !point(l,p,w.drop)) return;
        if (w.trip!=null) {
            var t=w.trip;
            if (!needed(s,w,t.good()) || data.civilianHome(t.carrier())!=s
                    || (t.good()!=Good.BREAD && !data.canWorkAway(t.carrier()) && needed(s,w,Good.BREAD))
                    || (t.order()!=null && !t.order().equals(s.queue().getFirst().id()))
                    || (data.assigned(s) && data.depot(s).worker().filter(t.carrier()::equals).isPresent())) {
                w.trip=null;
                data.setDirty();
                return;
            }
        }
        if (w.trip==null) {
            for (var g:Good.values()) {
                if (!needed(s,w,g)) continue;
                var id=data.survivors().stream().map(SettlementRoster.Survivor::id)
                        .filter(x->eligible(l,s,x,g)).min(UUID::compareTo).orElse(null);
                if (id==null) return;
                w.trip=new Trip(id,g,g==Good.BREAD?null:s.queue().getFirst().id(),false);
                data.setDirty();
                break;
            }
        }
        var t=w.trip;
        if (t==null || !eligible(l,s,t.carrier(),t.good())) return;
        var v=(Villager)l.getEntity(t.carrier());
        var target=t.carrying()?w.drop:w.pickup;
        if (!target.closerToCenterThan(v.position(),2) || !CivilianDelivery.visible(l,v,target)) {
            CivilianDelivery.walk(v,target);
        } else if (!t.carrying()) {
            w.trip=new Trip(t.carrier(),t.good(),t.order(),true);
            data.setDirty();
        } else {
            transfer(s,w,t.good(),l.getGameTime());
        }
    }

    int command(ServerPlayer p,Settlement s,String action) {
        var l=p.serverLevel();
        var pos=p.blockPosition();
        boolean busyBefore=busy(s);
        boolean ok=switch(action) {
            case "status" -> true;
            case "mark" -> point(l,p,pos) && mark(s,p.getUUID(),pos);
            case "recall" -> recall(s,p.getUUID(),l.getGameTime());
            default -> reserve(s,p.getUUID(),Good.valueOf(action.toUpperCase(java.util.Locale.ROOT)));
        };
        if (!ok) p.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                action.equals("recall") ? "Recall needs available stock and an idle depot. Pause the governor if appointed."
                : "Pause an idle governor. Mark a clear spot 5 to 32 blocks from the depot at the same height. Reserve existing supplies only."));
        if (ok && action.equals("recall")) p.sendSystemMessage(net.minecraft.network.chat.Component.literal(
                busyBefore ? "Delivery canceled. Recall again to return one unit." : "Returned one reserved unit."));
        var w=get(s);
        String stock=w==null?"No warehouse marked.":("Warehouse at "+w.pickup.toShortString()+" to "+w.drop.toShortString()
                +" • bread "+w.count(Good.BREAD)+" stone "+w.count(Good.STONE)+" logs "+w.count(Good.LOG)
                +" planks "+w.count(Good.PLANK)+(w.trip==null?"":" • "+(w.trip.carrying()?"carrying ":"collecting ")+w.trip.good()));
        p.sendSystemMessage(net.minecraft.network.chat.Component.literal(stock));
        return ok?1:0;
    }

    void save(CompoundTag tag) {
        if (stores.isEmpty()) return;
        var rows=new ListTag();
        stores.forEach((id,w)->{
            var row=new CompoundTag();
            row.putUUID("Site",id);
            row.putLong("Pickup",w.pickup.asLong());
            row.putLong("Drop",w.drop.asLong());
            row.putIntArray("Stock",w.stock.clone());
            if (w.trip!=null) {
                row.putUUID("Carrier",w.trip.carrier());
                row.putString("Good",w.trip.good().name());
                row.putBoolean("Carrying",w.trip.carrying());
                if (w.trip.order()!=null) row.putUUID("Order",w.trip.order());
            }
            rows.add(row);
        });
        tag.put("SupplyWarehouses",rows);
    }

    void load(CompoundTag tag) {
        if (!tag.contains("SupplyWarehouses")) return;
        if (!(tag.get("SupplyWarehouses") instanceof ListTag rows)) throw new IllegalArgumentException("warehouse rows");
        for (Tag item:rows) {
            var row=(CompoundTag)item;
            var id=row.getUUID("Site");
            var w=new Store(BlockPos.of(row.getLong("Pickup")),BlockPos.of(row.getLong("Drop")));
            var values=row.getIntArray("Stock");
            if (!row.contains("Pickup",Tag.TAG_LONG) || !row.contains("Drop",Tag.TAG_LONG)
                    || !valid(data.settlement(id),w.pickup,w.drop) || stores.putIfAbsent(id,w)!=null
                    || values.length!=w.stock.length || Arrays.stream(values).anyMatch(n->n<0 || n>32))
                throw new IllegalArgumentException("warehouse stock");
            System.arraycopy(values,0,w.stock,0,values.length);
            if (row.contains("Carrier")) {
                var g=Good.valueOf(row.getString("Good"));
                var order=row.contains("Order")?row.getUUID("Order"):null;
                if (w.count(g)==0 || (g==Good.BREAD)!=(order==null) || !row.contains("Carrying",Tag.TAG_BYTE))
                    throw new IllegalArgumentException("warehouse trip");
                w.trip=new Trip(row.getUUID("Carrier"),g,order,row.getBoolean("Carrying"));
            }
        }
    }
}
