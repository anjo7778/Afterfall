package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Another magazine in the selected slot while the held one is refilled out of a utility slot. The same check runs with and without
 * tools/held-refill-identity.patch. It only counts how often the refill went on into the other magazine, and the script knows which number
 * belongs to which source. A magazine is a bottle and a round a piece of paper. Each case runs in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class HeldRefillCheck {
    /** Slot 9 has the same number in the inventory and in the player's own menu. */
    private static final int HAND = 1, AWAY = 9;
    private static final int STARTED = 3, DIFFERENT = 12, FULL = 30, BOXED = 40;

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

    private HeldRefillCheck() {}

    /** An equal and a different magazine, before the first round and right before the second one, by Minecraft's own swap. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void anotherMagazineInTheSameSlot(GameTestHelper helper) {
        playing(helper, player -> {
            int redirected = 0, cases = 0;
            for (boolean equal : new boolean[] {true, false})
                for (int moved = 0; moved < 2; moved++) {
                    var what = (equal ? "equal" : "different") + " after " + moved;
                    var inventory = player.getInventory();
                    start(player);
                    request(helper, player, "the first magazine, " + what);
                    run(player, moved == 0 ? 0 : 2 * PackActions.REFILL_TICKS - 1);
                    var first = inventory.getItem(HAND);
                    helper.assertTrue(inside(first) == STARTED + moved, "wrong before the swap, " + what);
                    var other = equal ? first.copy() : magazine(DIFFERENT);
                    inventory.setItem(AWAY, other);
                    int all = rounds(player), had = inside(other), boxed = ReserveBox.count(HOST.carton);

                    swap(player);
                    helper.assertTrue(inventory.getItem(HAND) == other && inventory.getItem(AWAY) == first, "not swapped, " + what);
                    run(player, 4 * PackActions.REFILL_TICKS);
                    int gained = inside(inventory.getItem(HAND)) - had;
                    // With and without the patch: no round is lost, and the first magazine stays as it was.
                    helper.assertTrue(rounds(player) == all && inside(inventory.getItem(AWAY)) == STARTED + moved
                            && ReserveBox.count(HOST.carton) == boxed - gained && HOST.syncs == moved + gained, "not conserved, " + what);
                    helper.assertTrue(PackActions.active(player) == gained > 0, "neither stopped nor redirected, " + what);
                    cases++;
                    if (gained > 0) redirected++;

                    // Whoever wants the other one filled presses the key again.
                    PackActions.stop(player, "stopped");
                    request(helper, player, "the other magazine, " + what);
                    run(player, PackActions.REFILL_TICKS);
                    helper.assertTrue(inside(inventory.getItem(HAND)) == had + gained + 1 && rounds(player) == all, "no new refill, " + what);
                }
            LogUtils.getLogger().info("AF5 held refill: redirected={} of {}", redirected, cases);
        });
    }

    /** The same magazine all the way to full, although every round makes a new stack of it. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void theSameMagazineIsFilledUp(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            inventory.setItem(AWAY, magazine(DIFFERENT));
            int all = rounds(player), needed = FULL - STARTED;
            request(helper, player, "the refill");
            for (int age = 1; age <= needed * PackActions.REFILL_TICKS; age++) {
                PackActions.tick(player);
                int moved = age / PackActions.REFILL_TICKS;
                helper.assertTrue(PackActions.active(player) && inside(inventory.getItem(HAND)) == STARTED + moved
                        && ReserveBox.count(HOST.carton) == BOXED - moved && HOST.syncs == moved && rounds(player) == all
                        && inside(inventory.getItem(AWAY)) == DIFFERENT, "wrong at tick " + age);
                if (age == PackActions.REFILL_TICKS) {
                    // Away and back between two ticks.
                    swap(player);
                    swap(player);
                } else if (age == 2 * PackActions.REFILL_TICKS) {
                    // As after loading the inventory, which PM1 expects to go on.
                    inventory.setItem(HAND, inventory.getItem(HAND).copy());
                }
            }
            run(player, PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && HOST.syncs == needed, "goes on with a full magazine");
            LogUtils.getLogger().info("AF5 held refill: rounds={} syncs={}", needed, HOST.syncs);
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
            start(player);
            what.accept(player);
        } finally {
            flag.set(previous);
            PackActions.stop(player, "stopped");
            player.discard();
        }
        helper.succeed();
    }

    private static void start(ServerPlayer player) {
        PackActions.stop(player, "stopped");
        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.selected = HAND;
        inventory.setItem(HAND, magazine(STARTED));
        HOST.carton = ReserveBox.empty(0);
        if (ReserveBox.put(HOST.carton, new ItemStack(Items.PAPER, BOXED)) != BOXED) throw new IllegalStateException("AF5 held refill fixture");
        HOST.syncs = 0;
    }

    /** What the server does when the number key of the selected slot is pressed over the other one in the inventory screen. */
    private static void swap(ServerPlayer player) {
        player.inventoryMenu.clicked(AWAY, HAND, ClickType.SWAP, player);
    }

    private static void request(GameTestHelper helper, ServerPlayer player, String what) {
        PackActions.request(player, PackActions.Action.REFILL_HELD, 0);
        helper.assertTrue(PackActions.active(player), what + " refused");
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    private static ItemStack magazine(int count) {
        var magazine = new ItemStack(Items.GLASS_BOTTLE);
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.PAPER, count))));
        return magazine;
    }

    private static int inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    private static int rounds(ServerPlayer player) {
        int sum = ReserveBox.count(HOST.carton);
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) sum += inside(player.getInventory().getItem(slot));
        return sum;
    }
}
