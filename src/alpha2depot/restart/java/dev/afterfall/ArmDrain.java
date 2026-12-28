package dev.afterfall;

import net.minecraft.world.item.ItemStack;

/** Only the isolated delayed-release scenario opts in. No timeout can authorize a pickup. */
final class ArmDrain {
    static final boolean ENABLED = "true".equals(System.getenv("AF_ARM_DRAIN"));

    static boolean ready(ItemStack expected, ItemStack delivered, ItemStack held, boolean locked) {
        return locked && held.isEmpty() && ItemStack.matches(delivered, expected);
    }
}