package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The real UtilityHost with made-up answers, on the very source set a build adopts. DirectSlotCheck had a host of its own. A magazine is a
 * bottle and a round a piece of paper, so nothing is registered. Weapon and manual loading are stand-ins. Each case runs in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class UtilityHostCheck {
    /** Where the positions lie in the made-up equipment. In no order, and one number is also a hotbar slot, which must not matter. */
    private static final int[] PLACES = {64, 152, 5, 153};
    private static final int OTHER = 0, HAND = 1, SAME_NUMBER = 5, LOOSE = 9, SPARE = 10, OFFHAND = 40;
    private static final int STARTED = 3, FULL = 30, BOXED = 40, SPARES = 20;

    private enum Fault { NONE, REFUSES, THROWS, SWALLOWS }

    private static final class Host extends UtilityHost {
        final Map<Integer, ItemStack> places = new HashMap<>();
        int slots, syncs;
        boolean weapon, manual;
        Fault fault;
        long noted;

        @Override int utilitySlots(ServerPlayer player) { return slots; }

        /** The stack itself, which the contract allows. DirectSlotCheck handed out copies. */
        @Override
        ItemStack utility(ServerPlayer player, int index) {
            return at(usable(index));
        }

        @Override
        void utility(ServerPlayer player, int index, ItemStack stack) {
            int place = PLACES[usable(index)];
            switch (fault) {
                case NONE -> places.put(place, stack);
                case REFUSES -> { }
                case SWALLOWS -> {
                    fault = Fault.NONE;
                    places.remove(place);
                }
                case THROWS -> {
                    fault = Fault.NONE;
                    throw new IllegalStateException("AF5 utility host: intended failure");
                }
            }
        }

        private int usable(int index) {
            if (index < 0 || index >= slots) throw new IllegalStateException("AF5 utility host: asked for " + index + " of " + slots);
            return index;
        }

        ItemStack at(int index) {
            return places.getOrDefault(PLACES[index], ItemStack.EMPTY);
        }

        @Override boolean weaponBusy(ServerPlayer player) { return weapon; }

        @Override boolean manualLoading(ServerPlayer player) { return manual; }

        @Override
        public void sync(ServerPlayer player) {
            syncs++;
            noted = weight(player);
        }

        @Override public boolean round(ItemStack stack) { return stack.is(Items.PAPER); }

        @Override public boolean magazine(ItemStack stack) { return stack.is(Items.GLASS_BOTTLE); }

        @Override
        public void load(ItemStack magazine, ItemStack loose) {
            int inside = inside(magazine);
            if (inside >= FULL || loose.isEmpty()) return;
            fill(magazine, inside + 1);
            loose.shrink(1);
        }

        /** The rounds in a magazine belong to its own weight. */
        @Override
        public long grams(ItemStack stack) {
            return round(stack) ? 12L * stack.getCount() : 500 + 12L * inside(stack);
        }
    }

    /**
     * The worst kind of manual loading: it looks at the magazine once, works on its copy for several ticks, and writes it back at the end.
     * Only a stand-in. Whether a private build does it like this is not known here.
     */
    private static final class Loader {
        private final ItemStack noted;
        private int taken;

        /** @param reports whether it says so from its first look on, as UtilityHost demands */
        Loader(ServerPlayer player, boolean reports) {
            HOST.manual = reports;
            noted = player.getInventory().getItem(HAND).copy();
        }

        void tick() {
            HOST.load(noted, new ItemStack(Items.PAPER));
            taken++;
        }

        void end(ServerPlayer player) {
            player.getInventory().setItem(HAND, noted);
            player.getInventory().getItem(SPARE).shrink(taken);
            HOST.manual = false;
        }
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

    private UtilityHostCheck() {}

    /** The installed host, its positions, and nothing else as a source, even where the build's own number is also a hotbar slot. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void theInstalledHostServesOnlyUsableSmallCartons(GameTestHelper helper) {
        playing(helper, player -> {
            boolean second = true;
            try {
                PackHost.install(new Host());
            } catch (IllegalStateException refused) {
                second = false;
            }
            helper.assertTrue(!second && PackHost.current() == HOST, "a second host was installed");

            var inventory = player.getInventory();
            HOST.slots = 3;
            put(0, box(0, 2));
            put(1, box(1, BOXED));
            put(2, box(0, BOXED));
            put(3, box(0, BOXED));
            inventory.setItem(OTHER, fill(new ItemStack(Items.GLASS_BOTTLE), STARTED));
            for (int slot : new int[] {SAME_NUMBER, LOOSE, OFFHAND}) inventory.setItem(slot, box(0, BOXED));
            var sources = HOST.storage(player).mapToObj(slot -> HOST.read(player, slot)).toList();
            helper.assertTrue(sources.size() == 2 && sources.get(0) == HOST.at(0) && sources.get(1) == HOST.at(2), "sources " + sources);
            // Without gun mounts nothing is stowed or drawn.
            var before = state(player);
            request(helper, player, PackActions.Action.STOW, false, "stowing");
            inventory.selected = 2;
            request(helper, player, PackActions.Action.DRAW, false, "drawing");
            inventory.selected = HAND;
            same(helper, before, state(player), List.of(), "a key for gun mounts");

            int all = rounds(player), needed = FULL - STARTED;
            long weight = weight(player);
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the refill");
            for (int age = 1; age <= needed * PackActions.REFILL_TICKS; age++) {
                PackActions.tick(player);
                int moved = age / PackActions.REFILL_TICKS;
                helper.assertTrue(inside(inventory.getItem(HAND)) == STARTED + moved && boxed(0) == Math.max(0, 2 - moved)
                        && boxed(2) == BOXED - Math.max(0, moved - 2) && rounds(player) == all && weight(player) == weight
                        && HOST.syncs == moved && (moved == 0 || HOST.noted == weight), "wrong at tick " + age);
            }
            run(player, PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && HOST.syncs == needed, "goes on with a full magazine");
            // Inventory first, then the positions.
            same(helper, before, state(player), List.of(HAND, 41, 43), "refilling");
            LogUtils.getLogger().info("AF5 utility host: rounds={} syncs={} cartons={}+{}", needed, HOST.syncs, boxed(0), boxed(2));

            // One position less during a refill. The host throws if it is asked for that one again.
            start(player);
            HOST.slots = 3;
            put(0, ItemStack.EMPTY);
            put(2, box(0, BOXED));
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the third position");
            run(player, PackActions.REFILL_TICKS);
            HOST.slots = 2;
            run(player, 2 * PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && boxed(2) == BOXED - 1, "went on beyond the usable positions");
            request(helper, player, PackActions.Action.REFILL_HELD, false, "a position that cannot be used");
        });
    }

    /** Either answer alone is enough, before the refill and right before its next round. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void eachLockCountsByItself(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean weapon : new boolean[] {true, false}) {
                start(player);
                var what = weapon ? "the weapon" : "manual loading";
                lock(weapon, true);
                request(helper, player, PackActions.Action.REFILL_HELD, false, "a refill during " + what);
                run(player, PackActions.REFILL_TICKS);
                helper.assertTrue(boxed(0) == BOXED && HOST.syncs == 0, "moved during " + what);
                lock(weapon, false);
                request(helper, player, PackActions.Action.REFILL_HELD, true, "a refill after " + what);
                run(player, 2 * PackActions.REFILL_TICKS - 1);
                lock(weapon, true);
                run(player, 1);
                helper.assertTrue(!PackActions.active(player) && boxed(0) == BOXED - 1, "another round during " + what);
                lock(weapon, false);
                run(player, 4 * PackActions.REFILL_TICKS);
                helper.assertTrue(boxed(0) == BOXED - 1 && inside(player.getInventory().getItem(HAND)) == STARTED + 1 && HOST.syncs == 1,
                        "went on after " + what);
            }
        });
    }

    /** Loading that writes back a noted magazine is safe if it reports itself from its first look on. The control does not, and loses rounds. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aNotedMagazineIsSafeOnlyWhenReported(GameTestHelper helper) {
        playing(helper, player -> {
            int ticks = 2 * PackActions.REFILL_TICKS;
            for (boolean early : new boolean[] {true, false}) {
                var loader = loadingDuringRefill(helper, player, true);
                int all = rounds(player);
                for (int tick = 0; tick < ticks; tick++) {
                    if (early) loader.tick();
                    PackActions.tick(player);
                    if (!early) loader.tick();
                    request(helper, player, PackActions.Action.REFILL_HELD, false, "a refill during loading");
                    helper.assertTrue(boxed(0) == BOXED - 1 && rounds(player) == all, "another round at tick " + tick);
                }
                loader.end(player);
                helper.assertTrue(rounds(player) == all && inside(player.getInventory().getItem(HAND)) == STARTED + 1 + ticks
                        && player.getInventory().getItem(SPARE).getCount() == SPARES - ticks, "rounds lost or doubled, " + rounds(player) + " of " + all);
                request(helper, player, PackActions.Action.REFILL_HELD, true, "a refill after loading");
                run(player, PackActions.REFILL_TICKS);
                helper.assertTrue(boxed(0) == BOXED - 2 && rounds(player) == all
                        && inside(player.getInventory().getItem(HAND)) == STARTED + 2 + ticks, "the refill after loading");
            }

            // The control. Without the report the refill goes on, and its rounds are overwritten by the noted magazine.
            var loader = loadingDuringRefill(helper, player, false);
            int all = rounds(player);
            for (int tick = 0; tick < ticks; tick++) {
                loader.tick();
                PackActions.tick(player);
            }
            int moved = BOXED - 1 - boxed(0);
            loader.end(player);
            helper.assertTrue(moved == 2 && rounds(player) == all - moved, "the control proves nothing, moved " + moved + ", " + rounds(player)
                    + " of " + all);
            LogUtils.getLogger().info("AF5 utility host: noted magazine kept when reported, control lost {}", moved);
        });
    }

    /** A place that keeps its old stack, fails, or drops the stack once. Both slots are as before, and told once. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aFailedPlaceIsPutBack(GameTestHelper helper) {
        playing(helper, player -> {
            for (var fault : List.of(Fault.REFUSES, Fault.THROWS, Fault.SWALLOWS)) {
                start(player);
                var before = state(player);
                long weight = weight(player);
                HOST.fault = fault;
                request(helper, player, PackActions.Action.REFILL_HELD, true, "a refill, " + fault);
                run(player, 4 * PackActions.REFILL_TICKS);
                helper.assertTrue(!PackActions.active(player) && HOST.syncs == 1 && HOST.noted == weight, fault + " syncs=" + HOST.syncs
                        + " noted=" + HOST.noted + " of " + weight);
                same(helper, before, state(player), List.of(), "a failed step, " + fault);
            }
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
            reset();
            player.discard();
        }
        helper.succeed();
    }

    /** One usable position with a carton, a started magazine in the hand and loose rounds. */
    private static void start(ServerPlayer player) {
        PackActions.stop(player, "stopped");
        reset();
        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.selected = HAND;
        inventory.setItem(HAND, fill(new ItemStack(Items.GLASS_BOTTLE), STARTED));
        inventory.setItem(SPARE, new ItemStack(Items.PAPER, SPARES));
        HOST.slots = 1;
        put(0, box(0, BOXED));
    }

    private static void reset() {
        HOST.places.clear();
        HOST.slots = HOST.syncs = 0;
        HOST.weapon = HOST.manual = false;
        HOST.fault = Fault.NONE;
        HOST.noted = 0;
    }

    /** One round is refilled, and the loading begins in the last moment before the second one. */
    private static Loader loadingDuringRefill(GameTestHelper helper, ServerPlayer player, boolean reports) {
        start(player);
        request(helper, player, PackActions.Action.REFILL_HELD, true, "the refill before loading");
        run(player, 2 * PackActions.REFILL_TICKS - 1);
        helper.assertTrue(boxed(0) == BOXED - 1, "not one round before loading");
        return new Loader(player, reports);
    }

    private static void lock(boolean weapon, boolean on) {
        if (weapon) HOST.weapon = on;
        else HOST.manual = on;
    }

    private static void request(GameTestHelper helper, ServerPlayer player, PackActions.Action action, boolean expected, String what) {
        PackActions.request(player, action, 0);
        helper.assertTrue(PackActions.active(player) == expected, what + (expected ? " refused" : " started"));
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    private static void put(int index, ItemStack stack) {
        HOST.places.put(PLACES[index], stack);
    }

    /** @param size 0 for the small carton */
    private static ItemStack box(int size, int count) {
        var box = ReserveBox.empty(size);
        if (ReserveBox.put(box, new ItemStack(Items.PAPER, count)) != count) throw new IllegalStateException("AF5 utility host fixture");
        return box;
    }

    private static int boxed(int index) {
        return ReserveBox.count(HOST.at(index));
    }

    private static ItemStack fill(ItemStack magazine, int count) {
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.PAPER, count))));
        return magazine;
    }

    private static int inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    /** Everything carried, each once, from the real places. The 41 slots of the inventory, then every position, usable or not. */
    private static List<ItemStack> carried(ServerPlayer player) {
        var all = new ArrayList<ItemStack>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) all.add(player.getInventory().getItem(slot));
        for (int index = 0; index < PLACES.length; index++) all.add(HOST.at(index));
        return all;
    }

    private static List<ItemStack> state(ServerPlayer player) {
        return carried(player).stream().map(ItemStack::copy).toList();
    }

    private static void same(GameTestHelper helper, List<ItemStack> before, List<ItemStack> now, List<Integer> except, String what) {
        for (int i = 0; i < before.size(); i++)
            if (!except.contains(i)) helper.assertTrue(ItemStack.matches(before.get(i), now.get(i)), what + " changed place " + i);
    }

    private static int rounds(ServerPlayer player) {
        return carried(player).stream().mapToInt(stack -> (HOST.round(stack) ? stack.getCount() : 0) + inside(stack)
                + ReserveBox.count(stack)).sum();
    }

    /** As the existing rule for a pack: every stack once, and {@link PackWeight#hidden} once for each. */
    private static long weight(ServerPlayer player) {
        long sum = 0;
        for (var stack : carried(player)) if (!stack.isEmpty()) sum += HOST.grams(stack) + PackWeight.hidden(stack, HOST::grams);
        return sum;
    }
}
