package dev.afterfall;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Draft rules for supply requests, for example from a governor. Compiled for its tests only, nothing in the game uses it.
 *
 * <p>Remembers who was promised what, never how much there is. Callers pass the stock they counted just now, because
 * players and hoppers can change a barrel at any time. A kind has to include the item's data, since a weapon mod can use
 * one item for every caliber.
 */
final class SupplyRequests<K> {
    enum Stage { RESERVED, MOVING, RETURNING, DELIVERED, CANCELED }
    /** Where the world shows the goods of one request after a restart. STOCK means that they never left or came back. */
    enum Where { STOCK, CARGO, TARGET, UNKNOWN }
    enum Answer { RESERVED, KNOWN, SHORT, CONFLICT, INVALID, WAIT }

    record Claim<K>(UUID id, K kind, int count, Stage stage) {
        Claim<K> at(Stage next) { return new Claim<>(id, kind, count, next); }
        boolean canceled() { return stage == Stage.RETURNING || stage == Stage.CANCELED; }
    }

    // In order of arrival. Older requests come first when stock disappears.
    private final Map<UUID, Claim<K>> claims = new LinkedHashMap<>();
    // Loaded, but not yet matched with the world. These keep their reservation and do not move.
    private final Set<UUID> unsettled = new HashSet<>();
    private final Set<UUID> seen = new HashSet<>();
    private boolean open;

    SupplyRequests() {
        open = true;
    }

    /** After a restart. Everything waits until {@link #settle} has been called for each request and then {@link #resume}. */
    SupplyRequests(Collection<Claim<K>> saved) {
        for (var claim : saved) {
            claims.put(claim.id(), claim);
            unsettled.add(claim.id());
        }
    }

    List<Claim<K>> save() {
        return List.copyOf(claims.values());
    }

    Stage stage(UUID id) {
        var claim = claims.get(id);
        return claim == null ? null : claim.stage();
    }

    boolean held(UUID id) {
        return unsettled.contains(id);
    }

    /** What can still be promised. */
    long free(K kind, int stock) {
        return Math.max(0, stock - reserved(kind, null));
    }

    private long reserved(K kind, UUID before) {
        long sum = 0;
        for (var claim : claims.values()) {
            if (claim.id().equals(before)) break;
            if (claim.kind().equals(kind) && (claim.stage() == Stage.RESERVED || held(claim.id()))) sum += claim.count();
        }
        return sum;
    }

    /** All or nothing. Asking again with the same number never reserves a second time, even after the delivery. */
    Answer request(UUID id, K kind, int count, int stock) {
        if (count <= 0) return Answer.INVALID;
        if (!open) return Answer.WAIT;
        var known = claims.get(id);
        if (known != null) return known.kind().equals(kind) && known.count() == count ? Answer.KNOWN : Answer.CONFLICT;
        if (free(kind, stock) < count) return Answer.SHORT;
        claims.put(id, new Claim<>(id, kind, count, Stage.RESERVED));
        return Answer.RESERVED;
    }

    /** True once per request. The caller takes the goods out in the same step. */
    boolean pickup(UUID id, int stock) {
        var claim = claims.get(id);
        return claim != null && stock - reserved(claim.kind(), id) >= claim.count() && move(id, Stage.RESERVED, Stage.MOVING);
    }

    boolean delivered(UUID id) {
        return move(id, Stage.MOVING, Stage.DELIVERED);
    }

    /** False if it is too late or unclear. Goods already on their way stay out of stock until {@link #returned}. */
    boolean cancel(UUID id) {
        if (!open || held(id) || !claims.containsKey(id)) return false;
        return claims.get(id).canceled() || move(id, Stage.RESERVED, Stage.CANCELED) || move(id, Stage.MOVING, Stage.RETURNING);
    }

    /** True once per canceled delivery. The caller puts the goods back in the same step. */
    boolean returned(UUID id) {
        return move(id, Stage.RETURNING, Stage.CANCELED);
    }

    /** Only after the requester has saved the outcome and will not ask again. */
    boolean forget(UUID id) {
        var stage = stage(id);
        if (!open || held(id) || stage != Stage.DELIVERED && stage != Stage.CANCELED) return false;
        claims.remove(id);
        return true;
    }

    private boolean move(UUID id, Stage from, Stage to) {
        if (!open || held(id) || stage(id) != from) return false;
        claims.put(id, claims.get(id).at(to));
        return true;
    }

    /**
     * What the world shows after a restart wins over the saved stage, because both can be saved at different times. Call
     * once for every saved request and for every request found in the world. A second call for one request means that its
     * goods exist twice, so it is held.
     */
    void settle(UUID id, K kind, int count, Where where) {
        if (open) throw new IllegalStateException("Only after loading");
        var claim = claims.get(id);
        if (!seen.add(id) || where == Where.UNKNOWN || claim != null && (!claim.kind().equals(kind) || claim.count() != count)) {
            if (claim == null) claims.put(id, new Claim<>(id, kind, count, Stage.MOVING));
            unsettled.add(id);
            return;
        }
        if (claim == null) {
            // The request itself was lost. Without a trace in the world the requester simply asks again.
            if (where == Where.STOCK) return;
            claim = new Claim<>(id, kind, count, Stage.MOVING);
        }
        claims.put(id, claim.at(switch (where) {
            case STOCK -> claim.canceled() ? Stage.CANCELED : Stage.RESERVED;
            case CARGO -> claim.canceled() ? Stage.RETURNING : Stage.MOVING;
            case TARGET -> Stage.DELIVERED;
            case UNKNOWN -> throw new IllegalStateException();
        }));
        unsettled.remove(id);
    }

    /** Requests that were not settled stay held. */
    void resume() {
        open = true;
    }
}
