package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

/**
 * Trial only, compiled only by tools/alpha3-blood-pack.init.gradle. A freshly rolled LesRaisins blood pack does not stack
 * with one from an earlier save, because reading it from disk adds max_stack_size, the limit it already has. When a
 * container is opened, this writes and reads such a stack once with Minecraft's own item format and puts the result back.
 *
 * <p>The stack is replaced only if that one component is the whole difference. Otherwise it stays as it is and the log
 * says why. Loot tables, other items, blocks and mod files are not touched.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class BloodPackReload {
    private static final String ITEM = "lrtactical:consumable";
    private static final String KIND = "lrtactical:blood_pack";
    private static volatile int pass;

    private BloodPackReload() {}

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        pass++;
    }

    /** Posted after the loot was rolled and before the player can move anything. StackLimitWatch reads the result later. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void opened(PlayerContainerEvent.Open event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var menu = event.getContainer();
        for (int i = 0; i < menu.slots.size(); i++) {
            var slot = menu.slots.get(i);
            // Containers of blocks only. Results, trades and the player's own items are left alone.
            if (!(slot.container instanceof BlockEntity) && !(slot.container instanceof CompoundContainer)) continue;
            var stack = slot.getItem();
            if (stack.isEmpty() || !BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(ITEM)
                    || stack.getComponentsPatch().get(DataComponents.MAX_STACK_SIZE) != null) continue;
            var saved = stack.save(player.registryAccess());
            if (names(saved)) reload(player.registryAccess(), menu, i, slot, stack, saved);
        }
    }

    private static void reload(HolderLookup.Provider registries, AbstractContainerMenu menu, int index, Slot slot,
            ItemStack stack, Tag saved) {
        var reloaded = ItemStack.parse(registries, saved).orElse(ItemStack.EMPTY);
        var problem = problem(registries, slot, stack, reloaded);
        boolean before = ItemStack.isSameItemSameComponents(stack, reloaded);
        boolean others = true;
        if (problem == null) {
            var old = others(registries, menu, index);
            slot.set(reloaded);
            others = old.equals(others(registries, menu, index));
        }
        var now = slot.getItem();
        var place = slot.container instanceof BlockEntity block ? block.getBlockPos().toShortString().replace(" ", "") : "unknown";
        LogUtils.getLogger().info("AF_BLOOD_PACK pass={} pos={} slot={} count={} now={} limit={} before={} after={} others={} result={}",
                pass, place, slot.getContainerSlot(), stack.getCount(), now.getCount(), now.getMaxStackSize(), before,
                ItemStack.isSameItemSameComponents(now, reloaded), others, problem == null ? "converted" : problem);
    }

    /** Why the reloaded stack must not replace the original, or null. */
    private static String problem(HolderLookup.Provider registries, Slot slot, ItemStack stack, ItemStack reloaded) {
        if (!stack.is(reloaded.getItem()) || stack.getCount() != reloaded.getCount()) return "refused_item";
        // Also finds data that is not saved at all and would be lost.
        if (!reloaded.getComponentsPatch().forget(type -> type == DataComponents.MAX_STACK_SIZE)
                .equals(stack.getComponentsPatch())) return "refused_data";
        var stored = reloaded.getComponentsPatch().get(DataComponents.MAX_STACK_SIZE);
        int limit = stack.getMaxStackSize();
        if (stored == null || stored.isEmpty() || !Integer.valueOf(limit).equals(stored.get())
                || reloaded.getMaxStackSize() != limit) return "refused_limit";
        // The container would cut off a larger stack.
        if (stack.getCount() > Math.min(limit, slot.getMaxStackSize(reloaded))) return "refused_count";
        var again = ItemStack.parse(registries, reloaded.save(registries)).orElse(ItemStack.EMPTY);
        return ItemStack.matches(reloaded, again) ? null : "refused_unstable";
    }

    /** Everything else in the open menu, in the format of a save. */
    private static List<Tag> others(HolderLookup.Provider registries, AbstractContainerMenu menu, int index) {
        return menu.slots.stream().filter(slot -> slot != menu.slots.get(index))
                .map(slot -> slot.getItem().saveOptional(registries)).toList();
    }

    /** LesRaisins keeps the kind in the item's data. Its field name was not verified, so any field may hold it. */
    private static boolean names(Tag tag) {
        if (tag instanceof CompoundTag data) return data.getAllKeys().stream().anyMatch(key -> names(data.get(key)));
        if (tag instanceof ListTag list) return list.stream().anyMatch(BloodPackReload::names);
        return tag instanceof StringTag && tag.getAsString().equals(KIND);
    }
}
