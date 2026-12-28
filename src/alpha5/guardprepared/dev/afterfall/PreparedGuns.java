package dev.afterfall;

import com.tacz.guns.api.entity.IGunOperator;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * Proposal, only compiled with its own check. The one place that prepares a guard's gun for TaCZ, so that a reload and a later
 * fire hook share the answer. The owner calls {@link #prepare}. Everybody else only asks {@link #preparedFor}.
 *
 * <p>Prepared does not mean ready. TaCZ alone decides when a drawn gun may fire or reload, with its own cooldowns. This class
 * never fires, reloads, waits or changes an item. Server thread only.
 */
final class PreparedGuns {
    /** What is needed from TaCZ. Another implementation stands in for it only in the check. */
    interface Access {
        Object operator(Responder guard);
        Object data(Responder guard);
        void initialData(Responder guard);
        void draw(Responder guard);
    }

    /** The same two calls as in TaczGuardWeapon. */
    static final Access TACZ = new Access() {
        @Override public Object operator(Responder guard) { return IGunOperator.fromLivingEntity(guard); }
        @Override public Object data(Responder guard) { return IGunOperator.fromLivingEntity(guard).getDataHolder(); }
        @Override public void initialData(Responder guard) { IGunOperator.fromLivingEntity(guard).initialData(); }
        @Override public void draw(Responder guard) { IGunOperator.fromLivingEntity(guard).draw(guard::getMainHandItem); }
    };

    private static final class Preparation {
        final Responder guard;
        final ItemStack gun;
        final ServerLevel level;
        final Object operator;
        /** Null until both calls have returned. */
        Object data;

        Preparation(Responder guard, ItemStack gun, ServerLevel level, Object operator) {
            this.guard = guard;
            this.gun = gun;
            this.level = level;
            this.operator = operator;
        }
    }

    private final Access access;
    /** By object, never by entity number or equal items. Emptied by the events below, because the operator is the guard itself. */
    private final Map<Responder, Preparation> known = new IdentityHashMap<>();
    // Kept, so that exactly these are removed again.
    private final Consumer<EntityTickEvent.Pre> before = event -> check(event.getEntity());
    private final Consumer<EntityTickEvent.Post> after = event -> check(event.getEntity());
    private final Consumer<VanillaGameEvent> equipped = event -> check(event.getCause());
    private final Consumer<EntityLeaveLevelEvent> left = event -> forget(event.getEntity());
    private final Consumer<LevelEvent.Unload> closed = event -> known.keySet().removeIf(guard -> guard.level() == event.getLevel());

    PreparedGuns(Access access) {
        this.access = access;
    }

    void listen() {
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, false, EntityTickEvent.Pre.class, before);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, EntityTickEvent.Post.class, after);
        // Minecraft reports a changed hand at once this way, so a gun that leaves and returns within one tick is noticed.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, true, VanillaGameEvent.class, equipped);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, false, EntityLeaveLevelEvent.class, left);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, false, LevelEvent.Unload.class, closed);
    }

    void close() {
        NeoForge.EVENT_BUS.unregister(before);
        NeoForge.EVENT_BUS.unregister(after);
        NeoForge.EVENT_BUS.unregister(equipped);
        NeoForge.EVENT_BUS.unregister(left);
        NeoForge.EVENT_BUS.unregister(closed);
        known.clear();
    }

    /**
     * Whether this very stack was prepared in the main hand of this very guard and has been there since. Changes nothing.
     *
     * <p>One gap: Minecraft reports nothing if the gun is exchanged for an equal copy and returned within one tick, so the
     * answer stays yes. Only the owner may use TaCZ's operator of a guard, also during such an exchange.
     */
    boolean preparedFor(Responder guard, ItemStack issued) {
        var found = known.get(guard);
        return found != null && found.data != null && found.gun == issued && valid(found);
    }

    /** For the owner only. Calls TaCZ at most once for each stay of a gun in the hand. A failure leaves the gun unprepared. */
    boolean prepare(Responder guard, ItemStack issued) {
        if (preparedFor(guard, issued)) return true;
        var old = known.get(guard);
        // Called again from inside TaCZ's own calls. The outer call decides.
        if (old != null && old.data == null) return false;
        if (!(guard.level() instanceof ServerLevel level)) return false;
        var next = new Preparation(guard, issued, level, access.operator(guard));
        if (!valid(next)) {
            // A late request for another gun says nothing about the one in the hand. Only a preparation that is over goes.
            check(guard);
            return false;
        }
        known.put(guard, next);
        try {
            access.initialData(guard);
            // Something may have changed the gun in between. Then another gun must not be drawn.
            if (known.get(guard) != next || !valid(next)) return false;
            access.draw(guard);
            // An event may have removed it in between, even if everything looks the same again.
            if (known.get(guard) == next && valid(next)) next.data = access.data(guard);
            return next.data != null;
        } finally {
            if (next.data == null && known.get(guard) == next) known.remove(guard);
        }
    }

    int size() {
        return known.size();
    }

    private void check(Entity entity) {
        if (!(entity instanceof Responder guard)) return;
        var found = known.get(guard);
        if (found != null && !valid(found)) known.remove(guard);
    }

    private void forget(Entity entity) {
        if (entity instanceof Responder guard) known.remove(guard);
    }

    private boolean valid(Preparation found) {
        var guard = found.guard;
        return guard.isAlive() && guard.level() == found.level && found.level.getEntity(guard.getId()) == guard
                && !found.gun.isEmpty() && guard.getMainHandItem() == found.gun && access.operator(guard) == found.operator
                && (found.data == null || access.data(guard) == found.data);
    }
}
