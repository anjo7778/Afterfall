package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The smallest reserve box lying directly in utility slots of a vest, without a pouch around it. Slot numbers, vests and their sizes are
 * examples. Rounds are paper as in the other checks, so nothing is registered. Each case runs in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class DirectSlotCheck {
    private static final String NINE = "test:9mm", RIFLE = "test:556";
    /** Example numbers. The utility slots lie outside the inventory. */
    private static final int UTILITY = 200, SLOTS = 6, VEST = 36 + EquipmentSlot.CHEST.getIndex();
    private static final int OTHER = 0, HAND = 1, LOOSE = 9, SPARE = 10;
    private static final int FULL = 30, STARTED = 3, BOXED = 40, SPARES = 20;

    /** The trial's slots, and utility slots that are only handed out as copies. */
    private static final class Rig extends TrialPacks.Host {
        final ItemStack[] utility = new ItemStack[SLOTS];
        int syncs, refused, fails;
        boolean reloading, loading;
        /** What a stamina rule would note when it is told about a change. */
        long noted;

        /** Four slots, two slots, or none. */
        static int capacity(ItemStack vest) {
            return vest.is(Items.IRON_CHESTPLATE) ? 4 : vest.is(Items.LEATHER_CHESTPLATE) ? 2 : 0;
        }

        /** Sources only. The held magazine is read by its own slot and does not have to be listed. */
        @Override
        public IntStream storage(ServerPlayer player) {
            return IntStream.range(0, capacity(worn(player))).filter(slot -> utility[slot].is(ReserveBox.empty(0).getItem()))
                    .map(slot -> UTILITY + slot);
        }

        @Override
        public ItemStack read(ServerPlayer player, int slot) {
            return slot < UTILITY ? super.read(player, slot) : utility[slot - UTILITY].copy();
        }

        @Override
        public void write(ServerPlayer player, int slot, ItemStack stack) {
            if (slot == refused) return;
            if (slot == fails) {
                // Once, so that putting back works.
                fails = -1;
                throw new IllegalStateException("AF5 direct slots: intended failure");
            }
            if (slot < UTILITY) super.write(player, slot, stack);
            else utility[slot - UTILITY] = stack.copy();
        }

        @Override
        public void sync(ServerPlayer player) {
            super.sync(player);
            syncs++;
            noted = weight(player);
        }

        @Override public boolean locked(ServerPlayer player) { return reloading || loading; }

        @Override public Optional<PackMounts.Size> size(ItemStack gun) { return Optional.empty(); }

        @Override
        public boolean round(ItemStack stack) {
            return stack.is(Items.PAPER) && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().contains("AmmoId");
        }

        void reset() {
            Arrays.fill(utility, ItemStack.EMPTY);
            syncs = 0;
            refused = fails = -1;
            reloading = loading = false;
            noted = 0;
        }
    }

    private static final Rig RIG = new Rig();

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void setup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> PackHost.install(RIG));
        }
    }

    private DirectSlotCheck() {}

    /** Two small cartons one after the other, between another caliber and a larger box of the right one. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void onlyTheSelectedMagazineIsFilledFromSmallCartons(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            RIG.utility[0] = box(0, NINE, 2);
            RIG.utility[1] = box(0, RIFLE, 30);
            RIG.utility[2] = box(1, NINE, BOXED);
            RIG.utility[3] = box(0, NINE, BOXED);
            inventory.setItem(OTHER, magazine(28));
            inventory.setItem(LOOSE, box(0, NINE, BOXED));
            var before = state(player);
            // Vest, four utility boxes, loose box, two magazines, then every round once.
            helper.assertTrue(weight(player) == 8 * 500 + 12 * (2 + 30 + BOXED + BOXED + BOXED + 28 + STARTED + SPARES), "wrong weight");
            // No magazine is listed, so there is nothing to refill but the held one.
            request(helper, player, PackActions.Action.REFILL_ALL, false, "refill all");

            int all = rounds(player), needed = FULL - STARTED;
            long weight = weight(player);
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the equipped cartons");
            for (int age = 1; age <= needed * PackActions.REFILL_TICKS; age++) {
                PackActions.tick(player);
                int moved = age / PackActions.REFILL_TICKS;
                helper.assertTrue(loaded(player, HAND) == STARTED + moved && boxed(0) == Math.max(0, 2 - moved)
                        && boxed(3) == BOXED - Math.max(0, moved - 2) && rounds(player) == all && weight(player) == weight, "wrong at tick " + age);
                // Told once for each round, and only when both slots were written.
                helper.assertTrue(RIG.syncs == moved && (moved == 0 || RIG.noted == weight), "sync " + RIG.syncs + " noted " + RIG.noted);
            }
            run(player, PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && RIG.syncs == needed, "goes on with a full magazine");
            helper.assertTrue(ItemStack.matches(RIG.utility[0], ReserveBox.empty(0)), "an emptied carton is not like new");
            same(helper, before, state(player), List.of(HAND, UTILITY, UTILITY + 3), "refilling");
            LogUtils.getLogger().info("AF5 direct slots: rounds={} syncs={} cartons={}+{}", needed, RIG.syncs, boxed(0), boxed(3));
        });
    }

    /** What lies beyond a smaller vest is no source. It keeps its rounds and its weight. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aSmallerVestCutsOffTheUpperSlots(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            RIG.utility[3] = box(0, NINE, BOXED);
            long weight = weight(player);
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the fourth slot of the large vest");
            run(player, PackActions.REFILL_TICKS);
            inventory.setItem(VEST, new ItemStack(Items.LEATHER_CHESTPLATE));
            run(player, 2 * PackActions.REFILL_TICKS);
            // Both vests weigh the same here, so the sum may not change at all.
            helper.assertTrue(!PackActions.active(player) && boxed(3) == BOXED - 1 && loaded(player, HAND) == STARTED + 1
                    && weight(player) == weight, "went on beyond the vest");
            request(helper, player, PackActions.Action.REFILL_HELD, false, "the fourth slot of the small vest");

            // A carton inside the smaller vest goes on through the change.
            inventory.setItem(VEST, new ItemStack(Items.IRON_CHESTPLATE));
            RIG.utility[1] = box(0, NINE, BOXED);
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the second slot");
            run(player, PackActions.REFILL_TICKS);
            inventory.setItem(VEST, new ItemStack(Items.LEATHER_CHESTPLATE));
            run(player, PackActions.REFILL_TICKS);
            helper.assertTrue(PackActions.active(player) && boxed(1) == BOXED - 2 && boxed(3) == BOXED - 1, "stopped inside the vest");
            inventory.setItem(VEST, ItemStack.EMPTY);
            run(player, PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && boxed(1) == BOXED - 2, "went on without a vest");
            request(helper, player, PackActions.Action.REFILL_HELD, false, "slots without a vest");
        });
    }

    /** Loose, in the hotbar or in the other hand it never serves, and a taken out carton or another selected slot ends the refill. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aLooseCartonOrAnotherSlotNeverServes(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            for (int slot : new int[] {OTHER, LOOSE, 40}) {
                inventory.setItem(slot, box(0, NINE, BOXED));
                var before = state(player);
                request(helper, player, PackActions.Action.REFILL_HELD, false, "a loose carton in slot " + slot);
                same(helper, before, state(player), List.of(), "a loose carton");
                inventory.setItem(slot, ItemStack.EMPTY);
            }

            RIG.utility[0] = box(0, NINE, BOXED);
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the equipped carton");
            run(player, PackActions.REFILL_TICKS);
            inventory.setItem(LOOSE, RIG.utility[0]);
            RIG.utility[0] = ItemStack.EMPTY;
            run(player, 2 * PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && ReserveBox.count(inventory.getItem(LOOSE)) == BOXED - 1
                    && loaded(player, HAND) == STARTED + 1, "went on after taking the carton out");

            RIG.utility[0] = inventory.removeItemNoUpdate(LOOSE);
            inventory.setItem(OTHER, magazine(STARTED));
            request(helper, player, PackActions.Action.REFILL_HELD, true, "the carton put back");
            run(player, PackActions.REFILL_TICKS);
            inventory.selected = OTHER;
            run(player, 2 * PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && boxed(0) == BOXED - 2 && loaded(player, HAND) == STARTED + 2
                    && loaded(player, OTHER) == STARTED, "went on with another slot selected");
        });
    }

    /** A weapon's reload and loading loose rounds by hand, each before the refill and during it. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aReloadOrManualLoadingAndARefillExcludeEachOther(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean manual : new boolean[] {false, true})
                for (boolean early : new boolean[] {true, false}) {
                    start(player);
                    var what = (manual ? "manual loading" : "reload") + (early ? " before" : " after") + " the refill's tick";
                    int all = rounds(player);
                    long weight = weight(player);

                    // First the other one. The refill does not start.
                    busy(manual, true);
                    request(helper, player, PackActions.Action.REFILL_HELD, false, "a refill during " + what);
                    run(player, PackActions.REFILL_TICKS);
                    helper.assertTrue(boxed(0) == BOXED && RIG.syncs == 0, "moved during " + what);
                    busy(manual, false);

                    // Then the refill. The other one begins in the last moment before the second round.
                    request(helper, player, PackActions.Action.REFILL_HELD, true, "a refill after " + what);
                    run(player, 2 * PackActions.REFILL_TICKS - 1);
                    busy(manual, true);
                    int loaded = 0;
                    for (int tick = 0; tick < 10; tick++) {
                        if (manual && early) loaded += byHand(player);
                        PackActions.tick(player);
                        if (manual && !early) loaded += byHand(player);
                        helper.assertTrue(!PackActions.active(player) && boxed(0) == BOXED - 1 && rounds(player) == all
                                && weight(player) == weight, "another round during " + what);
                    }
                    busy(manual, false);
                    run(player, 20);
                    helper.assertTrue(loaded == (manual ? 10 : 0) && loaded(player, HAND) == STARTED + 1 + loaded && boxed(0) == BOXED - 1
                            && player.getInventory().getItem(SPARE).getCount() == SPARES - loaded && RIG.syncs == 1, "went on after " + what);
                }
        });
    }

    /** Carton or magazine refuses, or the write itself fails. Everything is as before, and told once. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aFailedStepIsPutBack(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean fails : new boolean[] {false, true})
                for (int slot : new int[] {UTILITY, HAND}) {
                    start(player);
                    var before = state(player);
                    long weight = weight(player);
                    if (fails) RIG.fails = slot;
                    else RIG.refused = slot;
                    request(helper, player, PackActions.Action.REFILL_HELD, true, "slot " + slot);
                    run(player, 20);
                    RIG.refused = RIG.fails = -1;
                    helper.assertTrue(!PackActions.active(player) && RIG.syncs == 1 && RIG.noted == weight, "slot " + slot + " fails=" + fails
                            + " syncs=" + RIG.syncs + " noted=" + RIG.noted + " of " + weight);
                    same(helper, before, state(player), List.of(), "a failed step");
                }
        });
    }

    // Helpers

    /** An empty player with the setting on, and everything shared is put back. */
    @SuppressWarnings("removal")
    private static void playing(GameTestHelper helper, Consumer<ServerPlayer> what) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() == RIG, "another host");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        var player = helper.makeMockServerPlayerInLevel();
        try {
            flag.set(true);
            start(player);
            RIG.utility[0] = ItemStack.EMPTY;
            what.accept(player);
        } finally {
            flag.set(previous);
            PackActions.stop(player, "stopped");
            RIG.reset();
            player.discard();
        }
        helper.succeed();
    }

    /** Large vest, one carton in its first slot, a started magazine in the hand and loose rounds. */
    private static void start(ServerPlayer player) {
        PackActions.stop(player, "stopped");
        RIG.reset();
        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.selected = HAND;
        inventory.setItem(VEST, new ItemStack(Items.IRON_CHESTPLATE));
        inventory.setItem(HAND, magazine(STARTED));
        inventory.setItem(SPARE, paper(NINE, SPARES));
        RIG.utility[0] = box(0, NINE, BOXED);
    }

    private static void busy(boolean manual, boolean on) {
        if (manual) RIG.loading = on;
        else RIG.reloading = on;
    }

    /** One loose round into the held magazine. Reads the magazine again for each round, as a real one has to. */
    private static int byHand(ServerPlayer player) {
        var inventory = player.getInventory();
        var magazine = inventory.getItem(HAND).copy();
        var round = inventory.getItem(SPARE).copyWithCount(1);
        RIG.load(magazine, round);
        if (!round.isEmpty()) return 0;
        inventory.setItem(HAND, magazine);
        inventory.getItem(SPARE).shrink(1);
        return 1;
    }

    private static void request(GameTestHelper helper, ServerPlayer player, PackActions.Action action, boolean expected, String what) {
        PackActions.request(player, action, 0);
        helper.assertTrue(PackActions.active(player) == expected, what + (expected ? " refused" : " started"));
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    private static ItemStack paper(String caliber, int count) {
        var rounds = new ItemStack(Items.PAPER, count);
        var data = new CompoundTag();
        data.putString("AmmoId", caliber);
        CustomData.set(DataComponents.CUSTOM_DATA, rounds, data);
        return rounds;
    }

    private static ItemStack magazine(int count) {
        var magazine = new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine")));
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(paper(NINE, count))));
        return magazine;
    }

    /** @param size 0 for the small carton */
    private static ItemStack box(int size, String caliber, int count) {
        var box = ReserveBox.empty(size);
        if (ReserveBox.put(box, paper(caliber, count)) != count) throw new IllegalStateException("AF5 direct slots fixture: " + count);
        return box;
    }

    private static int boxed(int slot) {
        return ReserveBox.count(RIG.utility[slot]);
    }

    private static ItemStack inside(ItemStack magazine) {
        return magazine.getItem() instanceof FieldMagazine
                ? magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne() : ItemStack.EMPTY;
    }

    private static int loaded(ServerPlayer player, int slot) {
        return inside(player.getInventory().getItem(slot)).getCount();
    }

    /** Everything carried, each once, from the real places. Also utility slots that the vest does not reach. */
    private static List<ItemStack> carried(ServerPlayer player) {
        var all = new ArrayList<ItemStack>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) all.add(player.getInventory().getItem(slot));
        all.addAll(Arrays.asList(RIG.utility));
        return all;
    }

    /** Copies, by position in {@link #carried}. */
    private static List<ItemStack> state(ServerPlayer player) {
        return carried(player).stream().map(ItemStack::copy).toList();
    }

    private static void same(GameTestHelper helper, List<ItemStack> before, List<ItemStack> now, List<Integer> except, String what) {
        int inventory = before.size() - SLOTS;
        for (int i = 0; i < before.size(); i++) {
            int slot = i < inventory ? i : UTILITY + i - inventory;
            if (!except.contains(slot)) helper.assertTrue(ItemStack.matches(before.get(i), now.get(i)), what + " changed slot " + slot);
        }
    }

    private static int rounds(ServerPlayer player) {
        return carried(player).stream().mapToInt(stack -> (RIG.round(stack) ? stack.getCount() : 0) + inside(stack).getCount()
                + ReserveBox.count(stack)).sum();
    }

    /** As the existing rule for a pack: every stack once, and {@link PackWeight#hidden} once for each. */
    private static long weight(ServerPlayer player) {
        long sum = 0;
        for (var stack : carried(player)) if (!stack.isEmpty()) sum += grams(stack) + PackWeight.hidden(stack, DirectSlotCheck::grams);
        return sum;
    }

    /** The trial's weights do not know the rounds in a magazine. */
    private static long grams(ItemStack stack) {
        var loaded = inside(stack);
        return RIG.grams(stack) + (loaded.isEmpty() ? 0 : RIG.grams(loaded));
    }
}
