package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/**
 * Proposal, only compiled with its own check. Says whether a resident may use the gun in its hand and one physical barrel right now.
 * Three separate approvals are needed: the grant, one for this very gun and one for this very barrel. The settlement code has to supply
 * them as the {@link Authority}. Whatever is missing, old or unclear means no.
 *
 * <p>A place, a distance, an item, a receipt or an assignment never counts as an approval. They can only lead to a no. Loads no chunk,
 * reads no file, and changes and saves nothing. A yes gives, moves and reserves nothing, and is no permission to shoot. Server thread only.
 */
final class SupplyPermit {
    /** The saved identity that TransferJournal gives a barrel. Only read here: a barrel without one is refused, not marked. */
    static final String STORE_ID = "AfterfallStoreIdV1";
    /** Where GuardGoal keeps the ledger of a barrel. */
    static final String LEDGER = "AfterfallGuardLedgerV1";
    /** The owner of GuardHold's blocks. */
    static final UUID NOBODY = new UUID(0, 0);
    /** As in GuardHold: the only count it writes, and the area it wants loaded. */
    private static final int HOLD = 1 << 30, REACH = 32;

    /** Everything except ALLOWED means no. The rest only helps to find out why. */
    enum Answer {
        ALLOWED, SWITCHED_OFF, NOT_HERE, NOT_CONNECTED, UNREADABLE, NOT_GRANTED,
        NO_GUN_APPROVAL, STALE_GUN_APPROVAL, OTHER_GUN,
        NO_DEPOT_APPROVAL, STALE_DEPOT_APPROVAL, DEPOT_NOT_LOADED, OTHER_BARREL,
        /** GuardGoal has no assignment for this resident. One alone is no approval either. */
        NOT_ASSIGNED,
        /** A transfer of the gun, the barrel or this resident's rounds is open, or nobody can say that it is not. */
        UNSETTLED,
        /** All approved, but not by the same approvals as at the beginning. */
        CHANGED
    }

    /** @param id new for every grant and never used again */
    record Grant(UUID id, UUID home, UUID founder, UUID resident, UUID bell) {
        Grant {
            Objects.requireNonNull(id);
            Objects.requireNonNull(home);
            Objects.requireNonNull(founder);
            Objects.requireNonNull(resident);
            Objects.requireNonNull(bell);
        }
    }

    /**
     * The founder has approved one gun under one grant.
     *
     * @param id new for every approval and never used again
     * @param gun the ID on the gun itself, see {@link GunId}
     */
    record GunApproval(UUID id, Grant grant, UUID gun) {
        GunApproval {
            Objects.requireNonNull(id);
            Objects.requireNonNull(grant);
            Objects.requireNonNull(gun);
        }
    }

    /**
     * The founder has approved one barrel under one grant.
     *
     * @param id new for every approval and never used again
     * @param barrel the barrel's own saved identity
     * @param pos only where to look for it
     */
    record DepotApproval(UUID id, Grant grant, UUID barrel, ResourceKey<Level> dimension, BlockPos pos) {
        DepotApproval {
            Objects.requireNonNull(id);
            Objects.requireNonNull(grant);
            Objects.requireNonNull(barrel);
            Objects.requireNonNull(dimension);
            // A mutable position could change behind the comparison.
            pos = pos.immutable();
        }
    }

    /**
     * Every answer has to be the state of now, from memory. It may not load a chunk, read or write a file, or change anything. Records have
     * to be read before residents tick, and have to be right after a crash or an older save too. Empty or false if in doubt.
     */
    interface Authority {
        Optional<Grant> grant(ServerLevel level, Responder resident);

        /** Not derived from the gun being in the hand. */
        Optional<GunApproval> gun(ServerLevel level, Grant grant);

        /** Not derived from an assignment, a receipt or the way to the barrel. */
        Optional<DepotApproval> depot(ServerLevel level, Grant grant);

        /** True only if it is known that no transfer of this gun or barrel is open, disputed or saved on one side only. */
        boolean settled(ServerLevel level, UUID gunOrBarrel);
    }

    /** For this very resident object. After an unload it has to begin again. Never save it. */
    record Permit(Responder resident, GunApproval gun, DepotApproval depot) {}

    record Look(Answer answer, Permit permit) {}

    private static Authority authority;
    private static boolean told;

    private SupplyPermit() {}

    /** Once in the life of the game. A second one would leave open whose word counts. */
    static void connect(Authority source) {
        if (source == null || authority != null) throw new IllegalStateException("AF5 supply permit: one authority, not " + authority + " and " + source);
        authority = source;
    }

    static Optional<Permit> begin(Responder resident) {
        return Optional.ofNullable(look(resident).permit);
    }

    /** Ask right before every step, and keep no answer for later. */
    static Answer check(Permit permit) {
        var now = look(permit.resident);
        return now.answer != Answer.ALLOWED || now.permit.equals(permit) ? now.answer : Answer.CHANGED;
    }

    static Look look(Responder resident) {
        if (!AfterfallConfig.ALPHA5_LOGISTICS.get() || !(resident.level() instanceof ServerLevel level) || !level.getServer().isSameThread())
            return no(Answer.SWITCHED_OFF);
        // Compared by object. The one from before an unload still has its old place and data.
        if (!resident.isAlive() || level.getEntity(resident.getUUID()) != resident) return no(Answer.NOT_HERE);
        if (authority == null) return no(Answer.NOT_CONNECTED);
        try {
            return judge(level, resident);
        } catch (RuntimeException unclear) {
            // A failing authority, an incomplete approval or damaged saved data. Asked often, so only the first one is reported.
            if (!told) LogUtils.getLogger().error("AF5 supply permit: unreadable evidence, nothing is allowed", unclear);
            told = true;
            return no(Answer.UNREADABLE);
        }
    }

    private static Look judge(ServerLevel level, Responder resident) {
        var grant = authority.grant(level, resident).orElse(null);
        if (grant == null) return no(Answer.NOT_GRANTED);
        if (!grant.resident.equals(resident.getUUID())) return no(Answer.UNREADABLE);

        var gun = authority.gun(level, grant).orElse(null);
        if (gun == null) return no(Answer.NO_GUN_APPROVAL);
        if (!gun.grant.equals(grant)) return no(Answer.STALE_GUN_APPROVAL);
        var approved = Optional.of(gun.gun);
        if (resident.getMainHandItem().getCount() != 1 || !GunId.of(resident.getMainHandItem()).equals(approved)) return no(Answer.OTHER_GUN);

        var depot = authority.depot(level, grant).orElse(null);
        if (depot == null) return no(Answer.NO_DEPOT_APPROVAL);
        if (!depot.grant.equals(grant)) return no(Answer.STALE_DEPOT_APPROVAL);
        // One ID for two things: settled() could not tell which of them it answers for.
        if (depot.barrel.equals(gun.gun)) return no(Answer.UNREADABLE);
        // Unlike getChunk, this never loads one.
        var chunk = level.dimension() != depot.dimension ? null : level.getChunkSource().getChunkNow(depot.pos.getX() >> 4, depot.pos.getZ() >> 4);
        if (chunk == null) return no(Answer.DEPOT_NOT_LOADED);
        if (!(chunk.getBlockEntity(depot.pos) instanceof BarrelBlockEntity barrel) || barrel.getLevel() != level
                || !barrel.getPersistentData().hasUUID(STORE_ID)
                || !barrel.getPersistentData().getUUID(STORE_ID).equals(depot.barrel)) return no(Answer.OTHER_BARREL);

        var story = agree(level, resident, barrel);
        if (story != Answer.ALLOWED) return no(story);
        // The same gun in both hands is a copy, and nobody knows which one was approved.
        if (GunId.of(resident.getOffhandItem()).equals(approved) || !authority.settled(level, gun.gun)
                || !authority.settled(level, depot.barrel)) return no(Answer.UNSETTLED);
        return new Look(Answer.ALLOWED, new Permit(resident, gun, depot));
    }

    /**
     * Whether resident and barrel tell the same story about the last rounds and the open request. Reads what GuardGoal has saved as it is,
     * because GuardGoal takes a missing value for a default, and GuardDepot keeps only one of two entries with the same request.
     */
    private static Answer agree(ServerLevel level, Responder resident, BarrelBlockEntity barrel) {
        var data = resident.getPersistentData();
        if (!data.contains(GuardGoal.GUARD)) return Answer.NOT_ASSIGNED;
        var saved = data.getCompound(GuardGoal.GUARD);
        if (!saved.contains("depot", Tag.TAG_LONG) || !flag(saved, "held") || !idOrNone(saved, "request") || !idOrNone(saved, "last"))
            return Answer.UNREADABLE;
        var request = saved.hasUUID("request") ? saved.getUUID("request") : null;
        var last = saved.hasUUID("last") ? saved.getUUID("last") : null;
        boolean clear = !saved.getBoolean("held") && saved.getLong("depot") == barrel.getBlockPos().asLong()
                && (request == null || !request.equals(last));

        // A barrel that never served a guard has no ledger.
        var raw = barrel.getPersistentData().get(LEDGER);
        if (raw == null) raw = new ListTag();
        if (!(raw instanceof ListTag ledger) || !ledger.isEmpty() && ledger.getElementType() != Tag.TAG_COMPOUND) return Answer.UNREADABLE;
        var requests = new HashSet<UUID>();
        var receipts = new HashSet<UUID>();
        var reservations = new HashSet<UUID>();
        UUID receipt = null;
        long now = level.getGameTime();
        // To the end even after a no, so that damage anywhere in the ledger is reported as such.
        for (var each : ledger) {
            var entry = (CompoundTag) each;
            if (!wellFormed(entry)) return Answer.UNREADABLE;
            var id = entry.getUUID("request");
            var owner = entry.getUUID("guard");
            boolean collected = entry.getBoolean("collected"), nobody = owner.equals(NOBODY), own = owner.equals(resident.getUUID());
            // Each guard has at most one receipt and one reservation. GuardHold may block several calibers.
            if (!requests.add(id) || !nobody && !(collected ? receipts : reservations).add(owner)) return Answer.UNREADABLE;

            if (own && collected) receipt = id;
            // The resident's open request is taken by somebody else, or its rounds have been handed out already.
            if (id.equals(request) && (collected || !own)) clear = false;
            if (collected) continue;
            long until = entry.getLong("until");
            if (until == Long.MAX_VALUE) clear = false;
            // GuardHold renews its wait until everything around is loaded. Time that passed without that proves nothing.
            else if (nobody) clear &= until <= now && surroundingsLoaded(level, barrel.getBlockPos());
            // Nothing has moved for a reservation that ran out, and GuardDepot drops it at the next request.
            else if (own && !id.equals(request)) clear &= until <= now;
        }
        return clear && Objects.equals(last, receipt) ? Answer.ALLOWED : Answer.UNSETTLED;
    }

    /** An entry as GuardGoal writes it. */
    private static boolean wellFormed(CompoundTag entry) {
        if (!entry.hasUUID("request") || !entry.hasUUID("guard") || !entry.contains("ammo", Tag.TAG_STRING)
                || !entry.contains("count", Tag.TAG_INT) || !flag(entry, "collected") || !entry.contains("until", Tag.TAG_LONG)) return false;
        boolean nobody = entry.getUUID("guard").equals(NOBODY);
        int count = entry.getInt("count");
        // A guard gets one stack into one hand, and Minecraft saves none above this size. How many fit depends on gun and rounds.
        if (nobody ? count != HOLD : count < 1 || count > Item.ABSOLUTE_MAX_STACK_SIZE) return false;
        // GuardHold names no caliber for a guard without a gun.
        if (entry.getString("ammo").isBlank() && !nobody) return false;
        return entry.getBoolean("collected") ? !nobody && entry.getLong("until") == 0 : entry.getLong("until") > 0;
    }

    private static boolean flag(CompoundTag tag, String key) {
        return tag.contains(key, Tag.TAG_BYTE) && (tag.getByte(key) == 0 || tag.getByte(key) == 1);
    }

    private static boolean idOrNone(CompoundTag tag, String key) {
        return !tag.contains(key) || tag.hasUUID(key);
    }

    /** The same area as in GuardHold. Only asks what is loaded. */
    static boolean surroundingsLoaded(ServerLevel level, BlockPos pos) {
        for (int x = pos.getX() - REACH >> 4; x <= pos.getX() + REACH >> 4; x++)
            for (int z = pos.getZ() - REACH >> 4; z <= pos.getZ() + REACH >> 4; z++)
                if (!level.areEntitiesLoaded(ChunkPos.asLong(x, z))) return false;
        return true;
    }

    private static Look no(Answer answer) {
        return new Look(answer, null);
    }
}
