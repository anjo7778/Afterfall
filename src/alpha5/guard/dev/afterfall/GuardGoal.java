package dev.afterfall;

import com.mojang.logging.LogUtils;
import dev.afterfall.GuardDuty.Answer;
import dev.afterfall.GuardDuty.Place;
import dev.afterfall.GuardDuty.Saved;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Lets one soldier follow {@link GuardDuty}. The soldier saves its request with its hands, the barrel its ledger with its
 * stock. Uses no transfer log, whose recovery is still unverified.
 */
final class GuardGoal extends Goal implements GuardDuty.Body {
    static final String GUARD = "AfterfallGuardV1";
    private static final String LEDGER = "AfterfallGuardLedgerV1";
    private static final int COVER_RANGE = 6, SEARCH = 40, ROUTES = 4;
    /** Test hook after every single write of a collection. */
    static Runnable afterWrite = () -> {};

    private final Responder guard;
    private final BlockPos depot;
    private final GuardDuty duty;
    private BlockPos cover, walking;
    private boolean routed;
    private int searchAt, routeAt, patrolAt, corner;

    private GuardGoal(Responder guard, BlockPos depot, Saved saved) {
        this.guard = guard;
        this.depot = depot;
        duty = new GuardDuty(saved, UUID::randomUUID);
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    /** A new assignment accepts what the depot has on record and lifts a hold. */
    static GuardGoal assign(Responder guard, BarrelBlockEntity barrel) {
        write(guard, barrel.getBlockPos(), new Saved(null, ledger(barrel).receipt(guard.getUUID()), false));
        return attach(guard);
    }

    /** Null for a soldier without an assignment. */
    static GuardGoal attach(Responder guard) {
        var data = guard.getPersistentData();
        if (!data.contains(GUARD, Tag.TAG_COMPOUND)) return null;
        var tag = data.getCompound(GUARD);
        // Stopped first. Minecraft removes a running goal without stopping it, and that goal then keeps movement and looking
        // to itself, so neither its successor nor any later goal could ever start.
        for (var old : guard.goalSelector.getAvailableGoals()) if (old.getGoal() instanceof GuardGoal) old.stop();
        guard.goalSelector.removeAllGoals(goal -> goal instanceof GuardGoal);
        var goal = new GuardGoal(guard, BlockPos.of(tag.getLong("depot")), new Saved(
                tag.hasUUID("request") ? tag.getUUID("request") : null,
                tag.hasUUID("last") ? tag.getUUID("last") : null, tag.getBoolean("held")));
        guard.goalSelector.addGoal(0, goal);
        return goal;
    }

    GuardDuty duty() {
        return duty;
    }

    void died() {
        var barrel = barrel();
        if (barrel == null) return;
        var ledger = ledger(barrel);
        ledger.forget(guard.getUUID());
        write(barrel, ledger);
    }

    // Goal

    @Override public boolean canUse() {
        return AfterfallConfig.ALPHA5_LOGISTICS.get() && guard.onDuty() && duty.wants(this, now());
    }

    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override public void tick() { duty.tick(this, now()); }

    @Override public void stop() { stay(); }

    private long now() { return guard.level().getGameTime(); }

    // Gun and hands

    private GuardWeapon.Gun gun() {
        return GuardWeapon.of(guard).flatMap(weapon -> weapon.gun(guard)).orElse(null);
    }

    @Override public boolean armed() { return gun() != null; }

    @Override public int loaded() { return gun().loaded(); }

    @Override public int capacity() { return gun().capacity(); }

    @Override public int spare() {
        var hand = guard.getOffhandItem();
        return fits(hand) ? hand.getCount() : 0;
    }

    private boolean fits(ItemStack stack) {
        var gun = gun();
        return gun != null && !stack.isEmpty()
                && GuardWeapon.of(guard).filter(weapon -> weapon.ammo(stack).equals(gun.ammo())).isPresent();
    }

    @Override public void reload() {
        stay();
        GuardWeapon.of(guard).ifPresent(weapon -> weapon.reload(guard));
    }

    // Threat and ways

    @Override public boolean threatened() {
        return guard.getTarget() != null && guard.getTarget().isAlive();
    }

    @Override public boolean cover() {
        if (cover != null && hidden(cover)) return true;
        // Minecraft finds no routes in mid-air. Searching then would find no cover and still use up the pause.
        if (!guard.onGround() && !guard.isInWater()) return false;
        if (guard.tickCount < searchAt) return false;
        searchAt = guard.tickCount + SEARCH;
        cover = null;
        var here = guard.blockPosition();
        var spots = new ArrayList<BlockPos>();
        for (var pos : BlockPos.betweenClosed(here.offset(-COVER_RANGE, -1, -COVER_RANGE), here.offset(COVER_RANGE, 1, COVER_RANGE)))
            if (guard.isWithinRestriction(pos) && stands(pos) && hidden(pos)) spots.add(pos.immutable());
        spots.sort(Comparator.comparingDouble(pos -> pos.distSqr(here)));
        for (var spot : spots.subList(0, Math.min(ROUTES, spots.size()))) {
            var path = guard.getNavigation().createPath(spot, 0);
            if (path == null || !path.canReach()) continue;
            cover = spot;
            return true;
        }
        return false;
    }

    private boolean stands(BlockPos pos) {
        var level = guard.level();
        return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty()
                && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty()
                && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }

    private boolean hidden(BlockPos pos) {
        var target = guard.getTarget();
        return target == null || clip(target.getEyePosition(), Vec3.atBottomCenterOf(pos).add(0, guard.getEyeHeight(), 0))
                .getType() != HitResult.Type.MISS;
    }

    private BlockHitResult clip(Vec3 from, Vec3 to) {
        return guard.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, guard));
    }

    private BlockPos position(Place place) {
        return switch (place) {
            case COVER -> cover;
            case DEPOT -> depot;
            case POST -> guard.getRestrictCenter();
        };
    }

    @Override public boolean at(Place place) {
        var pos = position(place);
        return switch (place) {
            case COVER -> pos.equals(guard.blockPosition());
            // Never through a wall.
            case DEPOT -> pos.closerToCenterThan(guard.position(), 2.2)
                    && clip(guard.getEyePosition(), pos.getCenter()).getBlockPos().equals(pos);
            case POST -> pos.closerToCenterThan(guard.position(), 3);
        };
    }

    @Override public boolean walk(Place place) {
        var pos = position(place);
        var navigation = guard.getNavigation();
        boolean same = pos.equals(walking);
        if (same && routed && !navigation.isDone()) return true;
        if (same && guard.tickCount < routeAt) return routed;
        walking = pos;
        routeAt = guard.tickCount + 10;
        // Minecraft finds no routes in mid-air. That is not a blocked way.
        if (!guard.onGround() && !guard.isInWater()) return routed = true;
        var path = navigation.createPath(pos, place == Place.COVER ? 0 : place == Place.DEPOT ? 1 : 2);
        routed = path != null && path.canReach();
        if (routed) navigation.moveTo(path, 1.0);
        else navigation.stop();
        return routed;
    }

    /** Walks between four corners around the bell. */
    @Override public void patrol() {
        walking = null;
        if (guard.tickCount < patrolAt || !guard.getNavigation().isDone()) return;
        patrolAt = guard.tickCount + 100;
        corner = (corner + 1) % 4;
        var pos = position(Place.POST).offset(corner < 2 ? 3 : -3, 0, corner % 3 == 0 ? 3 : -3);
        guard.getNavigation().moveTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, .8);
    }

    @Override public void stay() {
        walking = null;
        guard.getNavigation().stop();
    }

    // Depot

    private BarrelBlockEntity barrel() {
        return guard.level().hasChunkAt(depot) && guard.level().getBlockEntity(depot) instanceof BarrelBlockEntity barrel
                ? barrel : null;
    }

    /** The first stack that fits. Only equal stacks can share one hand, so only those count as stock. */
    private ItemStack sample(BarrelBlockEntity barrel) {
        for (int slot = 0; slot < barrel.getContainerSize(); slot++)
            if (fits(barrel.getItem(slot))) return barrel.getItem(slot).copy();
        return ItemStack.EMPTY;
    }

    private static int stock(BarrelBlockEntity barrel, ItemStack sample) {
        int count = 0;
        for (int slot = 0; slot < barrel.getContainerSize(); slot++)
            if (ItemStack.isSameItemSameComponents(barrel.getItem(slot), sample)) count += barrel.getItem(slot).getCount();
        return count;
    }

    @Override public Answer reserve(UUID request, UUID last) {
        var barrel = barrel();
        var gun = gun();
        if (barrel == null || gun == null) return Answer.GONE;
        if (!guard.getOffhandItem().isEmpty()) return Answer.HANDS_FULL;
        var sample = sample(barrel);
        var ledger = ledger(barrel);
        var answer = ledger.reserve(request, guard.getUUID(), last, gun.ammo(),
                Math.min(gun.capacity() - gun.loaded(), sample.getMaxStackSize()),
                sample.isEmpty() ? 0 : stock(barrel, sample), now());
        write(barrel, ledger);
        return answer;
    }

    @Override public Answer collect(UUID request, UUID last) {
        var barrel = barrel();
        var gun = gun();
        if (barrel == null || gun == null) return Answer.GONE;
        if (!guard.getOffhandItem().isEmpty()) return Answer.HANDS_FULL;
        var sample = sample(barrel);
        if (sample.isEmpty()) return Answer.NO_STOCK;
        var before = ledger(barrel);
        var ledger = ledger(barrel);
        int count = ledger.collect(request, guard.getUUID(), gun.ammo(), stock(barrel, sample));
        if (count == 0) return Answer.NO_STOCK;

        var slots = new ArrayList<ItemStack>();
        for (int slot = 0; slot < barrel.getContainerSize(); slot++) slots.add(barrel.getItem(slot).copy());
        try {
            int left = count;
            for (int slot = 0; slot < slots.size() && left > 0; slot++) {
                if (!ItemStack.isSameItemSameComponents(barrel.getItem(slot), sample)) continue;
                left -= barrel.removeItem(slot, left).getCount();
                afterWrite.run();
            }
            write(barrel, ledger);
            afterWrite.run();
            guard.setItemSlot(EquipmentSlot.OFFHAND, sample.copyWithCount(count));
            // Rounds taken from a depot are dropped on death, never destroyed.
            guard.setDropChance(EquipmentSlot.OFFHAND, 2);
            afterWrite.run();
        } catch (RuntimeException failure) {
            for (int slot = 0; slot < slots.size(); slot++) barrel.setItem(slot, slots.get(slot));
            write(barrel, before);
            guard.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            throw failure;
        }
        return Answer.READY;
    }

    @Override public void release(UUID request) {
        var barrel = barrel();
        if (barrel == null) return;
        var ledger = ledger(barrel);
        ledger.release(request);
        write(barrel, ledger);
    }

    // Saved data

    @Override public void save(Saved saved) {
        if (saved.held()) LogUtils.getLogger().warn("Guard {} and depot {} do not match. No more rounds until it is assigned again",
                guard.getUUID(), depot.toShortString());
        write(guard, depot, saved);
    }

    private static void write(Responder guard, BlockPos depot, Saved saved) {
        var tag = new CompoundTag();
        tag.putLong("depot", depot.asLong());
        if (saved.request() != null) tag.putUUID("request", saved.request());
        if (saved.last() != null) tag.putUUID("last", saved.last());
        tag.putBoolean("held", saved.held());
        guard.getPersistentData().put(GUARD, tag);
    }

    static GuardDepot ledger(BarrelBlockEntity barrel) {
        var entries = new ArrayList<GuardDepot.Entry>();
        for (var saved : barrel.getPersistentData().getList(LEDGER, Tag.TAG_COMPOUND)) {
            var tag = (CompoundTag) saved;
            entries.add(new GuardDepot.Entry(tag.getUUID("request"), tag.getUUID("guard"), tag.getString("ammo"),
                    tag.getInt("count"), tag.getBoolean("collected"), tag.getLong("until")));
        }
        return new GuardDepot(barrel.getBlockPos().toShortString(), entries);
    }

    static void write(BarrelBlockEntity barrel, GuardDepot ledger) {
        var list = new ListTag();
        for (var entry : ledger.save()) {
            var tag = new CompoundTag();
            tag.putUUID("request", entry.request());
            tag.putUUID("guard", entry.guard());
            tag.putString("ammo", entry.ammo());
            tag.putInt("count", entry.count());
            tag.putBoolean("collected", entry.collected());
            tag.putLong("until", entry.until());
            list.add(tag);
        }
        barrel.getPersistentData().put(LEDGER, list);
        barrel.setChanged();
    }
}
