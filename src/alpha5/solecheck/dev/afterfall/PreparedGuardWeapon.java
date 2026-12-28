package dev.afterfall;

import com.tacz.guns.api.entity.IGunOperator;
import java.util.Optional;
import net.minecraft.world.item.ItemStack;

/**
 * Test adapter, only compiled with its own check. Does the same as {@link TaczGuardWeapon}, but leaves every preparation of a
 * gun to {@link PreparedGuns}, so that nobody else has to call initialData or draw. TaCZ still reloads the gun itself.
 *
 * <p>Prepares a gun only when the guard wants to reload it. When a guard with a full gun is prepared is not decided here.
 */
final class PreparedGuardWeapon implements GuardWeapon {
    /** Only reads guns and rounds. Its reload is never called, because that one draws by itself. */
    final TaczGuardWeapon reader = new TaczGuardWeapon();
    final PreparedGuns guns;

    PreparedGuardWeapon(PreparedGuns guns) {
        this.guns = guns;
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
        // Not prepared means that something changed meanwhile. The guard asks again in its next tick.
        if (!guns.prepare(guard, guard.getMainHandItem())) return;
        var operator = IGunOperator.fromLivingEntity(guard);
        // TaCZ refuses while drawing or cooling down, so this simply asks again, as often as TaczGuardWeapon.
        if (guard.tickCount % 5 == 0 && !operator.getSynReloadState().getStateType().isReloading()) operator.reload();
    }
}
