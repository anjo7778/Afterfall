package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.neoforged.neoforge.common.loot.IGlobalLootModifier;
import net.neoforged.neoforge.common.loot.LootModifier;

/**
 * Part of alpha3Worldgen, off by default. LesRaisins adds max_stack_size to its items when they are read from a save, so
 * fresh loot does not stack with older loot. This lets the mod's own reading code add it when the loot is rolled.
 * A stack changes only if that one component, equal to the limit already in effect, is the whole difference.
 *
 * <p>It must see the loot that other mods' modifiers add. NeoForge 21.1 collects modifiers in a HashMap, so they run in the
 * order of their hashes and not as listed. The odd ending of {@link #ID} puts it in the last bucket of any such map up to
 * 65,536 buckets. Loading after the loot mods, see neoforge.mods.toml, covers that bucket and any later NeoForge that keeps the order.
 */
final class StoredStackLimits extends LootModifier {
    static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "last_stored_stack_limits_iaha");
    static final MapCodec<StoredStackLimits> CODEC =
            RecordCodecBuilder.mapCodec(instance -> codecStart(instance).apply(instance, StoredStackLimits::new));

    private StoredStackLimits(LootItemCondition[] conditions) {
        super(conditions);
    }

    @Override
    protected ObjectArrayList<ItemStack> doApply(ObjectArrayList<ItemStack> loot, LootContext context) {
        if (AfterfallConfig.ALPHA3_WORLDGEN.get()) {
            loot.replaceAll(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("lrtactical")
                    ? asStored(stack, context.getLevel().registryAccess()) : stack);
        }
        return loot;
    }

    static ItemStack asStored(ItemStack stack, HolderLookup.Provider registries) {
        // A stack above its limit cannot be saved, so it stays as it is.
        if (!stack.isEmpty() && stack.getCount() > stack.getMaxStackSize()) {
            LogUtils.getLogger().debug("AF_STACK_LIMIT over item={} count={} limit={}", stack.getItem(), stack.getCount(), stack.getMaxStackSize());
            return stack;
        }
        if (stack.isEmpty() || stack.getComponentsPatch().get(DataComponents.MAX_STACK_SIZE) != null) return stack;
        var stored = ItemStack.parse(registries, stack.save(registries)).orElse(ItemStack.EMPTY);
        var limit = stored.getComponentsPatch().get(DataComponents.MAX_STACK_SIZE);
        if (limit == null) return stack; // The mod adds no limit to this item.
        boolean same = stored.is(stack.getItem()) && stored.getCount() == stack.getCount()
                && limit.isPresent() && limit.get() == stack.getMaxStackSize()
                && stored.getComponentsPatch().forget(type -> type == DataComponents.MAX_STACK_SIZE).equals(stack.getComponentsPatch());
        if (!same) {
            LogUtils.getLogger().debug("AF_STACK_LIMIT refused item={} count={} limit={} fresh={} stored={}", stack.getItem(),
                    stack.getCount(), stack.getMaxStackSize(), stack.getComponentsPatch(), stored.getComponentsPatch());
            return stack;
        }
        LogUtils.getLogger().debug("AF_STACK_LIMIT stored item={} count={} limit={}", stack.getItem(), stack.getCount(), limit.get());
        return stored;
    }

    @Override
    public MapCodec<? extends IGlobalLootModifier> codec() {
        return CODEC;
    }
}
