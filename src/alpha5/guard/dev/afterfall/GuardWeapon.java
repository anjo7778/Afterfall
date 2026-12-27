package dev.afterfall;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.world.item.ItemStack;

/** The connection to one weapon mod. Without any entry in KNOWN a guard has no usable gun and only patrols. */
interface GuardWeapon {
    List<GuardWeapon> KNOWN = new CopyOnWriteArrayList<>();

    record Gun(String ammo, int loaded, int capacity) {}

    /** The gun in the main hand, or empty if its rounds cannot be counted reliably. */
    Optional<Gun> gun(Responder guard);

    /** The caliber of loose rounds, or an empty text for anything else. */
    String ammo(ItemStack stack);

    /** Called every tick until the gun is loaded. The weapon mod takes the rounds from the offhand itself. */
    void reload(Responder guard);

    static Optional<GuardWeapon> of(Responder guard) {
        return KNOWN.stream().filter(weapon -> weapon.gun(guard).isPresent()).findFirst();
    }
}
