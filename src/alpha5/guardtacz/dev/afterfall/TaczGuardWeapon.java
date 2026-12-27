package dev.afterfall;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IAmmo;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import com.tacz.guns.util.AttachmentDataUtils;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;

/**
 * Lets TaCZ reload a guard's gun itself. Afterfall only starts it and never moves a round into the gun. The names come
 * from the call report of TaCZ 1.2.0 hotfix2. Whether its reload runs for an NPC is what TaczGuardGameTest has to show.
 */
final class TaczGuardWeapon implements GuardWeapon {
    // TaCZ has to draw a gun before it can be reloaded.
    private final Map<Responder, ItemStack> drawn = new WeakHashMap<>();

    @Override
    public Optional<Gun> gun(Responder guard) {
        var stack = guard.getMainHandItem();
        // TaCZ Magazines brings its own reload. Two sources on one gun could count rounds twice.
        if (!(stack.getItem() instanceof AbstractGunItem type) || ModList.get().isLoaded("taczmagazines")) return Optional.empty();
        var index = TimelessAPI.getCommonGunIndex(type.getGunId(stack));
        if (index.isEmpty()) return Optional.empty();
        var data = index.get().getGunData();
        var operator = IGunOperator.fromLivingEntity(guard);
        // Refuse every gun that would shoot or reload for free, or that has no magazine to fill.
        if (type.useInventoryAmmo(stack) || type.useDummyAmmo(stack) || data.getReloadData().isInfinite()
                || !operator.needCheckAmmo() || !operator.consumesAmmoOrNot()) return Optional.empty();
        return Optional.of(new Gun(data.getAmmoId().toString(), type.getCurrentAmmoCount(stack),
                AttachmentDataUtils.getAmmoCountWithAttachment(stack, data)));
    }

    @Override
    public String ammo(ItemStack stack) {
        return stack.getItem() instanceof IAmmo type ? String.valueOf(type.getAmmoId(stack)) : "";
    }

    @Override
    public void reload(Responder guard) {
        var operator = IGunOperator.fromLivingEntity(guard);
        var stack = guard.getMainHandItem();
        if (drawn.get(guard) != stack) {
            drawn.put(guard, stack);
            operator.initialData();
            operator.draw(guard::getMainHandItem);
        }
        // TaCZ refuses while drawing or cooling down, so this simply asks again.
        if (guard.tickCount % 5 == 0 && !operator.getSynReloadState().getStateType().isReloading()) operator.reload();
    }
}
