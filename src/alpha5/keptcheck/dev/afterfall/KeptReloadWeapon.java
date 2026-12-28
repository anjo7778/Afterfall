package dev.afterfall;

import com.tacz.guns.api.entity.IGunOperator;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.VanillaGameEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/**
 * Test adapter, only compiled with its own check. Like PreparedGuardWeapon, but a preparation that ends does not end a reload.
 * If a chunk is hidden and returns at once, TaCZ goes on loading the same gun of the same guard. Drawing it then would start the
 * reload over, so nothing is drawn until TaCZ has finished.
 *
 * <p>Only a reload that this adapter asked for is kept, and only while that very gun stays in the hand. Otherwise the next gun
 * would be filled by the reload of the last one. Never fires, cancels a reload or moves a round. Server thread only.
 */
final class KeptReloadWeapon implements GuardWeapon {
    /** Only reads guns and rounds. Its reload is never called, because that one draws by itself. */
    private final TaczGuardWeapon reader = new TaczGuardWeapon();
    private final PreparedGuns guns;
    /** The gun of the last requested reload. Removed as soon as it leaves the hand. */
    private final Map<Responder, ItemStack> loading = new WeakHashMap<>();
    /** The guard's age at the last draw or requested reload. */
    private final Map<Responder, Integer> asked = new WeakHashMap<>();
    // Kept, so that exactly these are removed again.
    private final Consumer<VanillaGameEvent> equipped = event -> check(event.getCause());
    private final Consumer<EntityTickEvent.Pre> before = event -> check(event.getEntity());

    KeptReloadWeapon(PreparedGuns guns) {
        this.guns = guns;
    }

    void listen() {
        guns.listen();
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, true, VanillaGameEvent.class, equipped);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, false, EntityTickEvent.Pre.class, before);
    }

    void close() {
        NeoForge.EVENT_BUS.unregister(equipped);
        NeoForge.EVENT_BUS.unregister(before);
        guns.close();
        loading.clear();
        asked.clear();
    }

    @Override
    public Optional<Gun> gun(Responder guard) {
        return reader.gun(guard);
    }

    @Override
    public String ammo(ItemStack stack) {
        return reader.ammo(stack);
    }

    @Override
    public void reload(Responder guard) {
        // Not prepared during a kept reload, which needs no help. The guard asks again in its next tick.
        if (!prepare(guard) || guard.tickCount % 5 != 0 || busy(guard)) return;
        // TaCZ refuses while drawing or cooling down, so this simply asks again, as often as TaczGuardWeapon.
        loading.put(guard, guard.getMainHandItem());
        asked.put(guard, guard.tickCount);
        IGunOperator.fromLivingEntity(guard).reload();
    }

    /** For the owner only. False, and no call to TaCZ, while a reload of the gun in the hand still runs without a preparation. */
    boolean prepare(Responder guard) {
        var gun = guard.getMainHandItem();
        if (guns.preparedFor(guard, gun)) return true;
        if (busy(guard) && loading.get(guard) == gun) return false;
        asked.put(guard, guard.tickCount);
        return guns.prepare(guard, gun);
    }

    /**
     * Whether the gun in the hand is prepared, and neither being drawn nor reloaded. Changes nothing. Yes is only a condition for
     * a shot and never a reason for one. TaCZ still decides whether the gun fires.
     */
    boolean ready(Responder guard) {
        var last = asked.get(guard);
        // TaCZ publishes both states only when the guard ticks. Until then they still describe the time before the request.
        return last != null && guard.tickCount > last + 1 && guns.preparedFor(guard, guard.getMainHandItem())
                && !busy(guard) && IGunOperator.fromLivingEntity(guard).getSynDrawCoolDown() == 0;
    }

    private static boolean busy(Responder guard) {
        return IGunOperator.fromLivingEntity(guard).getSynReloadState().getStateType().isReloading();
    }

    private void check(Entity entity) {
        if (entity instanceof Responder guard && loading.get(guard) != guard.getMainHandItem()) loading.remove(guard);
    }
}
