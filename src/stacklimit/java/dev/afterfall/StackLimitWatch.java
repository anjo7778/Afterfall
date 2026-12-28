package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;

/**
 * Compiled only by tools/alpha3-stack-limit.init.gradle, next to GunCityCheck, which stays unchanged and makes the visits.
 * Logs the stack limit that the game really uses for each LesRaisins item in an opened container, next to the stored
 * max_stack_size component. The first opening shows freshly rolled loot, the later ones show it read from disk.
 *
 * <p>It only reads. The copy and the reload are made in memory and dropped. No stack, slot or container is changed.
 */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.CLIENT)
public final class StackLimitWatch {
    // One server has stopped before the next one starts.
    private static volatile int pass;

    private StackLimitWatch() {}

    @SubscribeEvent
    public static void starting(ServerAboutToStartEvent event) {
        pass++;
    }

    /** The game posts this after it rolled the loot and before the player can move anything. */
    @SubscribeEvent
    public static void opened(PlayerContainerEvent.Open event) {
        record("opened", event);
    }

    @SubscribeEvent
    public static void closed(PlayerContainerEvent.Close event) {
        record("closed", event);
    }

    private static void record(String when, PlayerContainerEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        for (var slot : event.getContainer().slots) {
            var stack = slot.getItem();
            if (slot.container == player.getInventory() || stack.isEmpty()
                    || !BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace().equals("lrtactical")) continue;
            log(when, player, slot, stack);
        }
    }

    private static void log(String when, ServerPlayer player, Slot slot, ItemStack stack) {
        // The original is read first, before anything is derived from it.
        int effective = stack.getMaxStackSize();
        var component = stack.get(DataComponents.MAX_STACK_SIZE);
        var own = stack.getComponentsPatch().get(DataComponents.MAX_STACK_SIZE);
        var saved = stack.save(player.registryAccess());
        var reloaded = ItemStack.parse(player.registryAccess(), saved).orElse(ItemStack.EMPTY);
        var place = slot.container instanceof BlockEntity block ? block.getBlockPos().toShortString().replace(" ", "") : "unknown";
        LogUtils.getLogger().info("AF_STACK_LIMIT pass={} when={} pos={} slot={} item={} count={} effective={} component={} "
                        + "own={} default={} copy={} reloaded={} same={} data={}",
                pass, when, place, slot.getContainerSlot(), BuiltInRegistries.ITEM.getKey(stack.getItem()), stack.getCount(),
                effective, component == null ? "absent" : component,
                own == null ? "absent" : own.isPresent() ? own.get() : "removed",
                stack.getItem().getDefaultMaxStackSize(), stack.copy().getMaxStackSize(), reloaded.getMaxStackSize(),
                ItemStack.isSameItemSameComponents(stack, reloaded), saved);
    }
}
