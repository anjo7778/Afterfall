package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Whether PackActions.beforeExternalSwap out of tools/external-swap.patch ends the refill it is meant for and no other action. The place
 * outside the menus and its swap are made up here. A magazine is a bottle, a round a piece of paper, a gun a crossbow and a pack leather.
 * Each case runs in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class ExternalSwapCheck {
    private static final int HAND = 1, OTHER = 5, CARTON = 1_000, PACK = 1_001, STARTED = 3, FULL = 30, BOXED = 40;

    /** Its own PackHost and not a UtilityHost, because that one offers neither "refill all" nor gun mounts. */
    private static final class Host implements PackHost {
        ItemStack carton = ItemStack.EMPTY, pack = ItemStack.EMPTY, outside = ItemStack.EMPTY;
        int syncs;

        /** The order a build has to keep: judge both ends, report, write. False means refused, with nothing reported or written. */
        boolean swap(ServerPlayer player, int hotbar, boolean allowed, boolean reported) {
            var in = outside;
            var out = player.getInventory().getItem(hotbar);
            if (!allowed || !magazine(in) || !magazine(out)) return false;
            if (reported) PackActions.beforeExternalSwap(player, hotbar);
            if (outside != in || player.getInventory().getItem(hotbar) != out) throw new IllegalStateException("AF5 the report moved something");
            outside = out;
            player.getInventory().setItem(hotbar, in);
            return true;
        }

        @Override public ItemStack worn(LivingEntity wearer) { return ItemStack.EMPTY; }

        @Override public boolean drawsPack() { return true; }

        @Override public int packSlot() { return PACK; }

        @Override
        public ItemStack read(ServerPlayer player, int slot) {
            return slot == CARTON ? carton : slot == PACK ? pack : player.getInventory().getItem(slot);
        }

        @Override
        public void write(ServerPlayer player, int slot, ItemStack stack) {
            if (slot == CARTON) carton = stack;
            else if (slot == PACK) pack = stack;
            else player.getInventory().setItem(slot, stack);
        }

        @Override public void sync(ServerPlayer player) { syncs++; }

        @Override
        public Optional<PackMounts.Pack> kind(ItemStack stack) {
            return stack.is(Items.LEATHER) ? Optional.of(PackMounts.Pack.RANGER) : Optional.empty();
        }

        @Override
        public Optional<PackMounts.Size> size(ItemStack gun) {
            return gun.is(Items.CROSSBOW) ? Optional.of(PackMounts.Size.LONG) : Optional.empty();
        }

        @Override public boolean locked(ServerPlayer player) { return false; }

        @Override public int rigSwapTicks() { return 0; }

        @Override
        public IntStream storage(ServerPlayer player) {
            return IntStream.concat(IntStream.range(0, Inventory.getSelectionSize()), IntStream.of(CARTON));
        }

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

    private ExternalSwapCheck() {}

    /** An equal magazine comes in, before the first round and right before the second one. Without the report the refill follows it. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void anAcceptedSwapEndsTheRefill(GameTestHelper helper) {
        playing(helper, player -> {
            int[] redirected = new int[2];
            for (boolean reported : new boolean[] {false, true}) for (int moved = 0; moved < 2; moved++) {
                var what = "reported=" + reported + " after " + moved;
                refilling(helper, player, PackActions.Action.REFILL_HELD, moved);
                var first = held(player);
                var other = HOST.outside = first.copy();
                int all = rounds(player);
                helper.assertTrue(HOST.swap(player, HAND, true, reported) && held(player) == other && HOST.outside == first, "not swapped, " + what);
                // In the same call, not only in the next tick.
                helper.assertTrue(PackActions.active(player) != reported, "wrong state after the swap, " + what);
                run(player, 4 * PackActions.REFILL_TICKS);
                int gained = inside(held(player)) - STARTED - moved;
                helper.assertTrue(gained == (reported ? 0 : 4) && inside(first) == STARTED + moved && rounds(player) == all
                        && HOST.syncs == moved + gained, "gained " + gained + ", " + what);
                if (gained > 0) redirected[reported ? 1 : 0]++;
                if (!reported) continue;
                // The new magazine is filled as soon as someone asks for it.
                PackActions.request(player, PackActions.Action.REFILL_HELD, 0);
                run(player, PackActions.REFILL_TICKS);
                helper.assertTrue(inside(held(player)) == STARTED + moved + 1 && inside(first) == STARTED + moved && rounds(player) == all,
                        "a new request does not work, " + what);
            }
            LogUtils.getLogger().info("AF5 external swap: accepted redirected={} of 2 unreported, {} of 2 reported", redirected[0], redirected[1]);
        });
    }

    /** Refused by the place itself, or because nothing suitable lies there. The next round comes in its own tick. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aRefusedSwapChangesNothing(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean allowed : new boolean[] {false, true}) for (int moved = 0; moved < 2; moved++) {
                var what = "allowed=" + allowed + " after " + moved;
                refilling(helper, player, PackActions.Action.REFILL_HELD, moved);
                var first = held(player);
                var there = HOST.outside = allowed ? new ItemStack(Items.DIRT) : first.copy();
                int all = rounds(player);
                helper.assertTrue(!HOST.swap(player, HAND, allowed, true) && held(player) == first && HOST.outside == there, "not refused, " + what);
                nextRoundInTime(helper, player, moved, what);
                helper.assertTrue(HOST.outside == there && rounds(player) == all, "not conserved, " + what);
            }
            LogUtils.getLogger().info("AF5 external swap: refused goes on 4 of 4");
        });
    }

    /** Another slot, no slot at all, another player, and the slot selected now instead of the one the refill began with. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void anUnrelatedSwapLeavesTheRefillAlone(GameTestHelper helper) {
        playing(helper, player -> {
            refilling(helper, player, PackActions.Action.REFILL_HELD, 1);
            var spare = held(player).copy();
            player.getInventory().setItem(OTHER, spare);
            var there = HOST.outside = held(player).copy();
            int all = rounds(player);
            helper.assertTrue(HOST.swap(player, OTHER, true, true) && player.getInventory().getItem(OTHER) == there && HOST.outside == spare,
                    "the other slot was not swapped");
            nextRoundInTime(helper, player, 1, "another slot");
            helper.assertTrue(rounds(player) == all && inside(there) == STARTED + 1 && inside(spare) == STARTED + 1, "another slot was changed");

            for (int wrong : new int[] {-1, HAND + Inventory.getSelectionSize(), CARTON, Integer.MIN_VALUE}) {
                refilling(helper, player, PackActions.Action.REFILL_HELD, 1);
                PackActions.beforeExternalSwap(player, wrong);
                nextRoundInTime(helper, player, 1, "slot " + wrong);
            }

            var second = helper.makeMockServerPlayerInLevel();
            try {
                refilling(helper, player, PackActions.Action.REFILL_HELD, 0);
                // Draws on the same made-up carton, which only one of them does here.
                refilling(helper, second, PackActions.Action.REFILL_HELD, 0);
                PackActions.beforeExternalSwap(second, HAND);
                helper.assertTrue(!PackActions.active(second), "the second player's own refill goes on");
                nextRoundInTime(helper, player, 0, "another player");
            } finally {
                PackActions.stop(second, "stopped");
                second.discard();
            }

            refilling(helper, player, PackActions.Action.REFILL_HELD, 0);
            player.getInventory().selected = OTHER;
            PackActions.beforeExternalSwap(player, OTHER);
            helper.assertTrue(PackActions.active(player), "judged by the slot selected now");
            PackActions.beforeExternalSwap(player, HAND);
            helper.assertTrue(!PackActions.active(player), "not judged by the slot of the refill");
            // Nothing is running any more, and a report must not start or break anything.
            PackActions.beforeExternalSwap(player, HAND);
            helper.assertTrue(!PackActions.active(player), "a report started something");
            LogUtils.getLogger().info("AF5 external swap: unrelated reports leave the refill alone");
        });
    }

    /** "Refill all" looks up every magazine again for each round. Stowing and drawing have their own rules. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void otherActionsGoOn(GameTestHelper helper) {
        playing(helper, player -> {
            refilling(helper, player, PackActions.Action.REFILL_ALL, 1);
            var first = held(player);
            HOST.outside = first.copy();
            int all = rounds(player);
            helper.assertTrue(HOST.swap(player, HAND, true, true) && HOST.outside == first, "not swapped during refill all");
            nextRoundInTime(helper, player, 1, "refill all");
            helper.assertTrue(inside(first) == STARTED + 1 && rounds(player) == all, "refill all did not conserve the rounds");

            PackActions.stop(player, "stopped");
            var gun = new ItemStack(Items.CROSSBOW);
            player.getInventory().clearContent();
            player.getInventory().setItem(HAND, gun.copy());
            HOST.pack = new ItemStack(Items.LEATHER);
            for (var action : List.of(PackActions.Action.STOW, PackActions.Action.DRAW)) {
                boolean stowed = action == PackActions.Action.STOW;
                PackActions.request(player, action, 0);
                helper.assertTrue(PackActions.active(player), action + " did not start");
                PackActions.beforeExternalSwap(player, HAND);
                run(player, PackActions.ticks(HOST, action) - 1);
                helper.assertTrue(PackActions.active(player), action + " was ended by the report");
                run(player, 1);
                helper.assertTrue(!PackActions.active(player) && ItemStack.matches(PackMounts.gun(HOST.pack, 0), stowed ? gun : ItemStack.EMPTY)
                        && ItemStack.matches(held(player), stowed ? ItemStack.EMPTY : gun), action + " did not finish");
            }
            LogUtils.getLogger().info("AF5 external swap: refill all, stowing and drawing go on");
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
            player.discard();
        }
        helper.succeed();
    }

    /** A fresh start, and a refill that has moved no round yet, or one and is about to move the second. */
    private static void refilling(GameTestHelper helper, ServerPlayer player, PackActions.Action action, int moved) {
        PackActions.stop(player, "stopped");
        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.selected = HAND;
        var magazine = new ItemStack(Items.GLASS_BOTTLE);
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.PAPER, STARTED))));
        inventory.setItem(HAND, magazine);
        HOST.pack = HOST.outside = ItemStack.EMPTY;
        HOST.carton = ReserveBox.empty(0);
        if (ReserveBox.put(HOST.carton, new ItemStack(Items.PAPER, BOXED)) != BOXED) throw new IllegalStateException("AF5 external swap fixture");
        HOST.syncs = 0;
        PackActions.request(player, action, 0);
        run(player, moved == 0 ? 0 : 2 * PackActions.REFILL_TICKS - 1);
        helper.assertTrue(PackActions.active(player) && inside(held(player)) == STARTED + moved, "wrong start with " + moved);
    }

    /** The round that was due without the report comes in exactly that tick, and the refill is still running. */
    private static void nextRoundInTime(GameTestHelper helper, ServerPlayer player, int moved, String what) {
        run(player, moved == 0 ? PackActions.REFILL_TICKS - 1 : 0);
        helper.assertTrue(PackActions.active(player) && inside(held(player)) == STARTED + moved, "ended or too early, " + what);
        run(player, 1);
        helper.assertTrue(PackActions.active(player) && inside(held(player)) == STARTED + moved + 1 && HOST.syncs == moved + 1,
                "the next round did not come, " + what);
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

    private static int rounds(ServerPlayer player) {
        return ReserveBox.count(HOST.carton) + inside(HOST.outside)
                + IntStream.range(0, Inventory.getSelectionSize()).map(slot -> inside(player.getInventory().getItem(slot))).sum();
    }
}
