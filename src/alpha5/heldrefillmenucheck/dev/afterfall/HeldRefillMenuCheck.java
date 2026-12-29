package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * An equal magazine takes the place of the held one, and the held one leaves the inventory. Runs on top of tools/held-refill-identity.patch,
 * with and without tools/held-refill-menu.patch. The script knows which number belongs to which source. A magazine is a bottle and a round a
 * piece of paper. Each case runs in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class HeldRefillMenuCheck {
    private static final int HAND = 1, CRAFTING = InventoryMenu.CRAFT_SLOT_START, STARTED = 3, FULL = 30, BOXED = 40;

    /** One utility slot, and nobody else moves rounds. */
    private static final class Host extends UtilityHost {
        ItemStack carton = ItemStack.EMPTY;
        int syncs;

        @Override int utilitySlots(ServerPlayer player) { return 1; }

        @Override ItemStack utility(ServerPlayer player, int index) { return carton; }

        @Override void utility(ServerPlayer player, int index, ItemStack stack) { carton = stack; }

        @Override boolean weaponBusy(ServerPlayer player) { return false; }

        @Override boolean manualLoading(ServerPlayer player) { return false; }

        @Override public void sync(ServerPlayer player) { syncs++; }

        @Override public boolean round(ItemStack stack) { return stack.is(Items.PAPER); }

        @Override public boolean magazine(ItemStack stack) { return stack.is(Items.GLASS_BOTTLE); }

        @Override
        public void load(ItemStack magazine, ItemStack loose) {
            int inside = inside(magazine);
            if (inside >= FULL || loose.isEmpty()) return;
            magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.PAPER, inside + 1))));
            loose.shrink(1);
        }

        /** Not judged here. */
        @Override public long grams(ItemStack stack) { return 0; }
    }

    private static final Host HOST = new Host();

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void setup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> PackHost.install(HOST));
        }
    }

    private HeldRefillMenuCheck() {}

    /** By Minecraft's own swap with the player's crafting grid, before the first round and right before the second one. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void anEqualMagazineOutOfTheCraftingGrid(GameTestHelper helper) {
        playing(helper, player -> {
            int redirected = 0;
            for (int moved = 0; moved < 2; moved++) {
                refilling(helper, player, moved);
                var first = held(player);
                var other = first.copy();
                var grid = player.inventoryMenu.getSlot(CRAFTING);
                grid.set(other);
                int all = rounds(player);
                player.inventoryMenu.clicked(CRAFTING, HAND, ClickType.SWAP, player);
                helper.assertTrue(held(player) == other && grid.getItem() == first, "not swapped after " + moved);
                run(player, 4 * PackActions.REFILL_TICKS);
                int gained = inside(held(player)) - STARTED - moved;
                helper.assertTrue(rounds(player) == all && inside(grid.getItem()) == STARTED + moved
                        && ReserveBox.count(HOST.carton) == BOXED - moved - gained && HOST.syncs == moved + gained, "not conserved after " + moved);
                helper.assertTrue(PackActions.active(player) == gained > 0, "neither stopped nor redirected after " + moved);
                if (gained > 0) redirected++;
            }
            LogUtils.getLogger().info("AF5 held refill menu: crafting redirected={} of 2", redirected);
        });
    }

    /** As PM1 does it, here also with the magazine as the only item, so nothing else could tell a loaded inventory from a swap. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aLoadedInventoryGoesOn(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean alone : new boolean[] {true, false}) {
                refilling(helper, player, 1);
                var inventory = player.getInventory();
                if (!alone) inventory.setItem(20, held(player).copy());
                int all = rounds(player);
                var before = held(player);
                inventory.load(inventory.save(new ListTag()));
                helper.assertTrue(held(player) != before && ItemStack.matches(held(player), before), "not loaded as a new equal stack");
                // 26 more rounds, and one more step that finds the magazine full.
                run(player, (FULL - STARTED) * PackActions.REFILL_TICKS);
                helper.assertTrue(inside(held(player)) == FULL && rounds(player) == all && !PackActions.active(player)
                        && HOST.syncs == FULL - STARTED, "did not go on after loading, alone=" + alone);
            }
            LogUtils.getLogger().info("AF5 held refill menu: loaded inventory filled up 2 of 2");
        });
    }

    /**
     * The held magazine goes straight to a place outside every menu, and an equal one takes its slot. For the server this looks exactly like
     * a loaded inventory, so it has to be reported by whoever moves it. Neither patch changes that.
     */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void anExternalPlaceHasToReport(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean reported : new boolean[] {false, true}) {
                refilling(helper, player, 1);
                var outside = held(player);
                player.getInventory().setItem(HAND, outside.copy());
                if (reported) PackActions.stop(player, "interrupted");
                run(player, 4 * PackActions.REFILL_TICKS);
                int gained = inside(held(player)) - STARTED - 1;
                helper.assertTrue(gained == (reported ? 0 : 4) && PackActions.active(player) != reported && inside(outside) == STARTED + 1
                        && ReserveBox.count(HOST.carton) == BOXED - 1 - gained, "external, reported=" + reported + " gained=" + gained);
            }
            LogUtils.getLogger().info("AF5 held refill menu: external unreported goes on, reported stops");
        });
    }

    // Helpers

    /** An empty player with the setting on, and everything shared is put back. */
    @SuppressWarnings("removal")
    private static void playing(GameTestHelper helper, Consumer<ServerPlayer> what) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() == HOST, "another host");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        var player = helper.makeMockServerPlayerInLevel();
        try {
            flag.set(true);
            what.accept(player);
        } finally {
            flag.set(previous);
            PackActions.stop(player, "stopped");
            player.inventoryMenu.clearCraftingContent();
            player.discard();
        }
        helper.succeed();
    }

    /** A fresh start, and a refill that has moved no round yet, or one and is about to move the second. */
    private static void refilling(GameTestHelper helper, ServerPlayer player, int moved) {
        PackActions.stop(player, "stopped");
        var inventory = player.getInventory();
        inventory.clearContent();
        player.inventoryMenu.clearCraftingContent();
        inventory.selected = HAND;
        var magazine = new ItemStack(Items.GLASS_BOTTLE);
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.PAPER, STARTED))));
        inventory.setItem(HAND, magazine);
        HOST.carton = ReserveBox.empty(0);
        if (ReserveBox.put(HOST.carton, new ItemStack(Items.PAPER, BOXED)) != BOXED) throw new IllegalStateException("AF5 held refill fixture");
        HOST.syncs = 0;
        PackActions.request(player, PackActions.Action.REFILL_HELD, 0);
        run(player, moved == 0 ? 0 : 2 * PackActions.REFILL_TICKS - 1);
        helper.assertTrue(PackActions.active(player) && inside(held(player)) == STARTED + moved, "wrong start with " + moved);
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    private static ItemStack held(ServerPlayer player) {
        return player.getInventory().getItem(HAND);
    }

    private static int inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    /** The player's own menu holds the whole inventory and the crafting grid, each slot once. */
    private static int rounds(ServerPlayer player) {
        return ReserveBox.count(HOST.carton) + player.inventoryMenu.slots.stream().mapToInt(slot -> inside(slot.getItem())).sum();
    }
}
