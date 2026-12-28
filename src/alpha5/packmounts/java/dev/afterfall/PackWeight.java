package dev.afterfall;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.function.ToLongFunction;
import net.minecraft.world.item.ItemStack;

/**
 * Weight that an ordinary look at the slots misses. An existing stamina rule keeps its own weights and adds {@link #hidden}
 * once for every stack it already counts. Nothing here changes stamina.
 */
final class PackWeight {
    private PackWeight() {}

    /** Guns on the pack or rounds in the box, without the pack or box itself. Zero for everything else. */
    static long hidden(ItemStack stack, ToLongFunction<ItemStack> grams) {
        long sum = 0;
        for (var gun : PackMounts.guns(stack)) if (!gun.isEmpty()) sum += grams.applyAsLong(gun);
        var round = ReserveBox.round(stack);
        return round.isEmpty() ? sum : sum + ReserveBox.count(stack) * grams.applyAsLong(round);
    }

    /** Everything carried. The same stack given twice, as worn pack and as slot, counts once. */
    static long total(Iterable<ItemStack> carried, ToLongFunction<ItemStack> grams) {
        var seen = Collections.<ItemStack>newSetFromMap(new IdentityHashMap<>());
        long sum = 0;
        for (var stack : carried)
            if (!stack.isEmpty() && seen.add(stack)) sum += grams.applyAsLong(stack) + hidden(stack, grams);
        return sum;
    }
}
