package dev.afterfall;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;

/** Read the final contents once, when the player can see the action bar again. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class FridgeReadout {
    private static final String KEY = "message.afterfall.fridge.";

    @SubscribeEvent
    public static void closed(PlayerContainerEvent.Close event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || !(event.getContainer() instanceof ChestMenu menu)
                || !(menu.getContainer() instanceof BarrelBlockEntity cabinet)
                || cabinet.isRemoved() || cabinet.getLevel() != player.level()) return;
        var message = summary(cabinet);
        if (message != null) player.displayClientMessage(message, true);
    }

    static Component summary(BarrelBlockEntity cabinet) {
        if (!cabinet.getPersistentData().contains("afterfall:trial_fridge_v1")) return null;
        FridgeAging.Sensor sensor;
        try {
            sensor = FridgeAging.sensor(cabinet);
        } catch (IllegalStateException invalid) {
            return Component.translatableWithFallback(KEY + "missing", "Fridge reading unavailable")
                    .withStyle(ChatFormatting.GRAY);
        }
        int t = sensor.temperature();
        boolean current = cabinet.getLevel() != null && cabinet.getLevel().getGameTime() == sensor.tick();
        var result = Component.translatableWithFallback(KEY + (current ? "now" : "last"),
                current ? "Fridge %s \u00b0C" : "Last reading %s \u00b0C", (t / 10) + "." + (t % 10));
        result.append(" \u00b7 ").append(t <= 40
                ? Component.translatableWithFallback(KEY + "cold", "Cold").withStyle(ChatFormatting.AQUA)
                : Component.translatableWithFallback(KEY + "warm", "Warm").withStyle(ChatFormatting.GOLD));

        int expired = 0, uncertain = 0, within = 0, untracked = 0;
        for (int slot = 0; slot < cabinet.getContainerSize(); slot++) {
            var stack = cabinet.getItem(slot);
            if (stack.isEmpty()) continue;
            int count = stack.getCount();
            if (!stack.is(Items.BEEF)
                    || !stack.getOrDefault(DataComponents.CUSTOM_DATA,
                            CustomData.EMPTY).copyTag().contains("afterfall:trial_food_v1")) {
                untracked += count;
                continue;
            }
            try {
                var lot = FridgeAging.read(stack);
                if (lot.history().throughTick() != sensor.tick()) {
                    uncertain += count;
                    continue;
                }
                switch (lot.age().status()) {
                    case EXPIRED -> expired += count;
                    case UNCERTAIN -> uncertain += count;
                    case BELOW_LIMIT -> within += count;
                }
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                uncertain += count;
            }
        }
        if (expired + uncertain + within + untracked == 0)
            result.append(" | ").append(Component.translatableWithFallback(KEY + "empty", "Empty"));
        if (expired > 0) result.append(" | ").append(Component.translatableWithFallback(
                KEY + "expired", "%s expired", expired).withStyle(ChatFormatting.RED));
        if (uncertain > 0) result.append(" | ").append(Component.translatableWithFallback(
                KEY + "uncertain", "%s uncertain", uncertain).withStyle(ChatFormatting.YELLOW));
        if (within > 0) result.append(" | ").append(Component.translatableWithFallback(
                KEY + "within", "%s within limit", within));
        if (untracked > 0) result.append(" | ").append(Component.translatableWithFallback(
                KEY + "untracked", "%s untracked", untracked).withStyle(ChatFormatting.GRAY));
        return result;
    }
}
