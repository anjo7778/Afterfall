package dev.afterfall;

import dev.afterfall.SettlementRoster.Settlement;
import dev.afterfall.SupplyWarehouse.Good;
import dev.afterfall.SupplyWarehouse.Store;
import java.util.Arrays;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/** Explicit single-player batch intake. No ticking inventory scans or access to adjacent handlers. */
final class WarehouseBarrel {
    private static final String KEY="AfterfallSupply";
    private static final Item[] ITEMS={Items.BREAD,Items.COBBLESTONE,Items.OAK_LOG,Items.OAK_PLANKS};
    final BlockPos pos;
    final UUID id;
    long serial;
    int[] pending;
    private boolean fromSave;

    // An intent and matching debit read back after restart already have durable evidence.
    // Never inspect slots, take new items or clear an unconfirmed intent from the governor tick.
    void settleSaved(ServerLevel l,SettlementData d,Settlement s,Store w) {
        if (!fromSave || pending==null || serial==Long.MAX_VALUE || w.barrel!=this || w.trip!=null
                || !d.mutable(s) || d.disputed(s) || d.assigned(s) || !GovernorCommands.founder(l,s.owner())
                || !(l.getPlayerByUUID(s.owner()) instanceof ServerPlayer p)) return;
        var office=d.governors.office(s);
        if (office==null || office.mode()!=Governor.Mode.AUTO || !GovernorCommands.available(l,d,s,office.citizen())
                || !l.hasChunkAt(pos) || !l.isPositionEntityTicking(pos) || !l.mayInteract(p,pos)
                || !l.getWorldBorder().isWithinBounds(pos) || !(l.getBlockEntity(pos) instanceof BarrelBlockEntity b)
                || b.getClass()!=BarrelBlockEntity.class || !l.getBlockState(pos).is(Blocks.BARREL)
                || !stamp(serial+1,pending).equals(b.getPersistentData().getCompound(KEY))) return;
        credit(w,d);
    }

    private void credit(Store w,SettlementData d) {
        for (int i=0;i<pending.length;i++) w.stock[i]+=pending[i];
        serial++;
        pending=null;
        fromSave=false;
        d.setDirty();
    }

    private WarehouseBarrel(BlockPos pos,UUID id) {
        this.pos=pos.immutable();
        this.id=id;
    }

    static boolean command(ServerPlayer p,SettlementData d,Settlement s,String action) {
        var l=p.serverLevel();
        var w=d.warehouse.get(s);
        if (w==null || !l.hasChunkAt(w.pickup) || !w.pickup.closerToCenterThan(p.position(),4)) return false;
        if (action.equals("unlink")) return unlink(l,p,d,s,w);
        var hit=p.pick(p.blockInteractionRange(),1,false);
        if (!(hit instanceof BlockHitResult block) || hit.getType()!=HitResult.Type.BLOCK
                || !p.canInteractWithBlock(block.getBlockPos(),0)) return false;
        if (action.equals("bind")) return bind(l,p,d,s,block.getBlockPos());
        return w.barrel!=null && w.barrel.pos.equals(block.getBlockPos()) && w.barrel.intake(l,p,d,s);
    }

    private static boolean allowed(ServerLevel l,ServerPlayer p,SettlementData d,Settlement s) {
        return l.getServer().isSameThread() && p.serverLevel()==l && l==l.getServer().overworld()
                && GovernorCommands.founder(l,p.getUUID()) && d.warehouse.editable(s,p.getUUID())
                && !d.warehouse.busy(s) && d.warehouse.get(s)!=null;
    }

    private static BarrelBlockEntity source(ServerLevel l,ServerPlayer p,BlockPos pos) {
        if (!l.hasChunkAt(pos) || !l.isPositionEntityTicking(pos) || !l.mayInteract(p,pos)
                || !l.getWorldBorder().isWithinBounds(pos)) return null;
        var state=l.getBlockState(pos);
        if (!state.is(Blocks.BARREL) || state.getValue(BarrelBlock.OPEN)
                || !(l.getBlockEntity(pos) instanceof BarrelBlockEntity b) || b.getClass()!=BarrelBlockEntity.class)
            return null;
        var tag=b.saveWithoutMetadata(l.registryAccess());
        if (tag.contains("LootTable") || tag.contains("Lock") || tag.contains("lock")) return null;
        return b;
    }

    static boolean bind(ServerLevel l,ServerPlayer p,SettlementData d,Settlement s,BlockPos pos) {
        if (!allowed(l,p,d,s)) return false;
        var w=d.warehouse.get(s);
        if (w.barrel!=null || pos.getY()!=w.pickup.getY() || pos.distManhattan(w.pickup)!=1) return false;
        var b=source(l,p,pos);
        if (b==null || b.getPersistentData().contains(KEY) || !b.isEmpty()) return false;
        var link=new WarehouseBarrel(pos,UUID.randomUUID());
        b.getPersistentData().put(KEY,link.stamp(0,new int[ITEMS.length]));
        b.setChanged();
        w.barrel=link;
        d.setDirty();
        return true;
    }

    private CompoundTag stamp(long n,int[] batch) {
        var t=new CompoundTag();
        t.putUUID("Id",id);
        t.putLong("Serial",n);
        t.putIntArray("Batch",batch.clone());
        return t;
    }

    private boolean matches(CompoundTag t) {
        return t.hasUUID("Id") && t.getUUID("Id").equals(id) && t.contains("Serial",Tag.TAG_LONG);
    }

    private static boolean unlink(ServerLevel l,ServerPlayer p,SettlementData d,Settlement s,Store w) {
        var link=w.barrel;
        if (!allowed(l,p,d,s) || link==null || link.pending!=null || !l.hasChunkAt(link.pos)
                || !l.mayInteract(p,link.pos)) return false;
        var b=source(l,p,link.pos);
        if (b!=null && link.matches(b.getPersistentData().getCompound(KEY))) {
            if (!p.canInteractWithBlock(link.pos,0)) return false;
            b.getPersistentData().remove(KEY);
            b.setChanged();
        } else if (l.getBlockState(link.pos).is(Blocks.BARREL) && b==null) return false;
        w.barrel=null;
        d.setDirty();
        return true;
    }

    // Snapshot only plain matching stacks up to the remaining reserve capacity.
    private static int[] select(BarrelBlockEntity b,Store w,boolean take) {
        int[] amounts=new int[ITEMS.length];
        for (int slot=0;slot<b.getContainerSize();slot++) {
            var stack=b.getItem(slot);
            if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty()) continue;
            for (int i=0;i<ITEMS.length;i++) if (stack.is(ITEMS[i])) {
                int count=Math.min(stack.getCount(),32-w.stock[i]-amounts[i]);
                amounts[i]+=count;
                if (take && count>0) stack.shrink(count);
                break;
            }
        }
        return amounts;
    }

    boolean intake(ServerLevel l,ServerPlayer p,SettlementData d,Settlement s) {
        if (!allowed(l,p,d,s) || d.warehouse.get(s).barrel!=this || serial==Long.MAX_VALUE) return false;
        var w=d.warehouse.get(s);
        var b=source(l,p,pos);
        if (b==null) return false;
        var t=b.getPersistentData().getCompound(KEY);
        if (!matches(t)) return false;
        if (pending!=null) {
            if (t.getLong("Serial")==serial) {
                // No debit in the reopened chunk. Clear the intent only. A new intake requires another action.
                pending=null;
                fromSave=false;
                d.setDirty();
                return false;
            }
            if (!t.equals(stamp(serial+1,pending))) return false;
            if (fromSave) {
                credit(w,d);
                return true;
            }
            if (!d.warehouse.beginSave(l)) return false;
        } else {
            if (t.getLong("Serial")!=serial) return false;
            var batch=select(b,w,false);
            if (Arrays.stream(batch).sum()==0 || !d.warehouse.beginSave(l)) return false;
            pending=batch;
            d.setDirty();
            // Checkpoint the founder's inventory, original barrel and exact intent before changing any stack.
            if (!l.getServer().saveEverything(false,true,true) || !allowed(l,p,d,s)
                    || source(l,p,pos)!=b || w.barrel!=this || !matches(b.getPersistentData().getCompound(KEY))
                    || b.getPersistentData().getCompound(KEY).getLong("Serial")!=serial
                    || !Arrays.equals(batch,select(b,w,false))) return false;
            select(b,w,true);
            b.getPersistentData().put(KEY,stamp(serial+1,pending));
            b.setChanged();
        }
        // The changed stacks and debit stamp live in one block entity. Never credit a second copy on retry.
        l.getChunkSource().save(true);
        if (source(l,p,pos)!=b || !stamp(serial+1,pending).equals(b.getPersistentData().getCompound(KEY))
                || !allowed(l,p,d,s) || w.barrel!=this) return false;
        credit(w,d);
        return true;
    }

    CompoundTag save() {
        var t=new CompoundTag();
        t.putUUID("Id",id);
        t.putLong("Pos",pos.asLong());
        t.putLong("Serial",serial);
        if (pending!=null) t.putIntArray("Pending",pending.clone());
        return t;
    }

    static WarehouseBarrel load(Store w,CompoundTag t) {
        var link=new WarehouseBarrel(BlockPos.of(t.getLong("Pos")),t.getUUID("Id"));
        link.serial=t.getLong("Serial");
        if (!t.contains("Pos",Tag.TAG_LONG) || !link.pos.closerThan(w.pickup,1.1)
                || link.pos.distManhattan(w.pickup)!=1 || link.pos.getY()!=w.pickup.getY()
                || !t.contains("Serial",Tag.TAG_LONG) || link.serial<0) throw new IllegalArgumentException("barrel link");
        if (t.contains("Pending")) {
            link.pending=t.getIntArray("Pending");
            link.fromSave=true;
            if (w.trip!=null || link.pending.length!=Good.values().length || Arrays.stream(link.pending).sum()<=0)
                throw new IllegalArgumentException("barrel intent");
            for (int i=0;i<link.pending.length;i++) if (link.pending[i]<0 || link.pending[i]>32-w.stock[i])
                throw new IllegalArgumentException("barrel capacity");
        }
        return link;
    }
}
