package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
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
 * What UtilityHostCheck leaves open about loading by hand and key 4: work on the carton instead of the magazine, both beginning in the same
 * tick, work that is over before the refill looks again, and work that reports nothing because it finishes every round in one call.
 *
 * <p>All loading here is made up and says nothing about a private build. A magazine is a bottle and a round a piece of paper. Each case runs
 * in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class ManualCartonCheck {
    private static final int HAND = 1, SPARE = 10, STARTED = 3, FULL = 30, BOXED = 40, SPARES = 20;
    /** Rounds loaded by hand, one a tick. Long enough for two rounds of the refill. */
    private static final int TICKS = 2 * PackActions.REFILL_TICKS;

    private static final class Host extends UtilityHost {
        ItemStack carton = ItemStack.EMPTY;
        boolean manual;

        @Override int utilitySlots(ServerPlayer player) { return 1; }

        @Override ItemStack utility(ServerPlayer player, int index) { return carton; }

        @Override void utility(ServerPlayer player, int index, ItemStack stack) { carton = stack; }

        @Override boolean weaponBusy(ServerPlayer player) { return false; }

        @Override boolean manualLoading(ServerPlayer player) { return manual; }

        @Override public void sync(ServerPlayer player) {}

        @Override public boolean round(ItemStack stack) { return stack.is(Items.PAPER); }

        @Override public boolean magazine(ItemStack stack) { return stack.is(Items.GLASS_BOTTLE); }

        @Override
        public void load(ItemStack magazine, ItemStack loose) {
            int inside = inside(magazine);
            if (inside >= FULL || loose.isEmpty()) return;
            fill(magazine, inside + 1);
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

    /** Looks at the magazine or the carton once, puts loose rounds into that copy, and writes it back at the end. The worst kind. */
    private static final class Loader {
        private final ServerPlayer player;
        private final boolean carton;
        private final ItemStack noted;
        private int taken;

        Loader(ServerPlayer player, boolean carton, boolean reports) {
            HOST.manual = reports;
            this.player = player;
            this.carton = carton;
            noted = (carton ? HOST.carton : held(player)).copy();
        }

        void tick() {
            var round = new ItemStack(Items.PAPER);
            if (carton) ReserveBox.put(noted, round);
            else HOST.load(noted, round);
            if (!round.isEmpty()) throw new IllegalStateException("AF5 manual carton: the fixture has no room");
            taken++;
        }

        void end() {
            if (carton) HOST.carton = noted;
            else player.getInventory().setItem(HAND, noted);
            player.getInventory().getItem(SPARE).shrink(taken);
            HOST.manual = false;
        }
    }

    private ManualCartonCheck() {}

    /** A carton is filled by hand while key 4 empties it. Reported, the refill waits. The control reports nothing and doubles rounds. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aNotedCartonIsSafeOnlyWhenReported(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean early : new boolean[] {true, false}) {
                beforeSecondRound(helper, player);
                int all = rounds(player);
                var loader = new Loader(player, true, true);
                during(helper, player, loader, early, 1, all, "early=" + early);
                finish(helper, player, loader, 1, all, "early=" + early);
            }

            beforeSecondRound(helper, player);
            int all = rounds(player);
            var loader = new Loader(player, true, false);
            for (int tick = 0; tick < TICKS; tick++) {
                loader.tick();
                PackActions.tick(player);
            }
            int moved = inside(held(player)) - STARTED - 1;
            loader.end();
            helper.assertTrue(moved == 2 && rounds(player) == all + moved, "the control proves nothing, moved " + moved + ", " + rounds(player)
                    + " of " + all);
            LogUtils.getLogger().info("AF5 manual carton: noted carton kept when reported, control doubled {}", moved);
        });
    }

    /** Key and loading between two ticks of the refill, in both orders, for the magazine and for the carton. Loading wins each time. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void bothBeginInTheSameTick(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean carton : new boolean[] {false, true}) for (boolean keyFirst : new boolean[] {true, false})
                for (boolean early : new boolean[] {true, false}) {
                    var what = "carton=" + carton + " keyFirst=" + keyFirst + " early=" + early;
                    start(player);
                    int all = rounds(player);
                    if (keyFirst) request(helper, player, true, "the key before loading, " + what);
                    var loader = new Loader(player, carton, true);
                    if (!keyFirst) request(helper, player, false, "the key after loading, " + what);
                    during(helper, player, loader, early, 0, all, what);
                    finish(helper, player, loader, 0, all, what);
                }
            LogUtils.getLogger().info("AF5 manual carton: same tick 8 of 8 conserved");
        });
    }

    /**
     * Loading that begins and ends between two ticks of the refill, which therefore never sees the report. After a changed magazine the refill
     * ends, by tools/held-refill-identity.patch. After a changed carton it goes on with the new one.
     */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void loadingTheRefillNeverSees(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean carton : new boolean[] {false, true}) for (int phase = 0; phase < PackActions.REFILL_TICKS; phase++) {
                var what = "carton=" + carton + " phase=" + phase;
                start(player);
                int all = rounds(player);
                request(helper, player, true, "the refill, " + what);
                run(player, phase);
                var loader = new Loader(player, carton, true);
                loader.tick();
                loader.tick();
                loader.end();
                run(player, 2 * PackActions.REFILL_TICKS);
                int moved = carton ? 2 : 0;
                helper.assertTrue(rounds(player) == all && PackActions.active(player) == carton && boxed() == BOXED + (carton ? 2 : 0) - moved
                        && inside(held(player)) == STARTED + (carton ? 0 : 2) + moved && loose(player) == SPARES - 2, "not conserved, " + what
                        + ", " + boxed() + "+" + inside(held(player)) + "+" + loose(player));
            }
            LogUtils.getLogger().info("AF5 manual carton: unseen loading 10 of 10 conserved");
        });
    }

    /** One round in each call and nothing noted in between. The contract allows that without a report. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void roundByRoundNeedsNoReport(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean copies : new boolean[] {true, false}) for (boolean early : new boolean[] {true, false}) {
                var what = "copies=" + copies + " early=" + early;
                beforeSecondRound(helper, player);
                int all = rounds(player);
                for (int tick = 0; tick < TICKS; tick++) {
                    if (early) byHand(player, copies);
                    PackActions.tick(player);
                    if (!early) byHand(player, copies);
                    helper.assertTrue(rounds(player) == all, "rounds lost or doubled at tick " + tick + ", " + what);
                }
                // A new stack with other data ends the refill, at the latest in the tick after it. A change in the stack itself does not.
                int moved = !copies ? 3 : early ? 1 : 2;
                helper.assertTrue(PackActions.active(player) != copies && boxed() == BOXED - moved
                        && inside(held(player)) == STARTED + moved + TICKS && loose(player) == SPARES - TICKS, "wrong end, " + what + ", " + boxed());
            }
            LogUtils.getLogger().info("AF5 manual carton: round by round 4 of 4 conserved without a report");
        });
    }

    // Helpers

    /** Loading goes on, and nothing of the refill may. */
    private static void during(GameTestHelper helper, ServerPlayer player, Loader loader, boolean early, int moved, int all, String what) {
        for (int tick = 0; tick < TICKS; tick++) {
            if (early) loader.tick();
            PackActions.tick(player);
            if (!early) loader.tick();
            request(helper, player, false, "a refill during loading, " + what);
            helper.assertTrue(boxed() == BOXED - moved && rounds(player) == all, "a round at tick " + tick + ", " + what);
        }
    }

    /** Everything loaded by hand has arrived once, the refill does not come back by itself, and the key works again. */
    private static void finish(GameTestHelper helper, ServerPlayer player, Loader loader, int moved, int all, String what) {
        loader.end();
        run(player, TICKS);
        int box = BOXED - moved + (loader.carton ? TICKS : 0), magazine = STARTED + moved + (loader.carton ? 0 : TICKS);
        helper.assertTrue(!PackActions.active(player) && boxed() == box && inside(held(player)) == magazine && loose(player) == SPARES - TICKS
                && rounds(player) == all, "after loading " + boxed() + "+" + inside(held(player)) + "+" + loose(player) + ", " + what);
        request(helper, player, true, "the key after loading, " + what);
        run(player, PackActions.REFILL_TICKS);
        helper.assertTrue(boxed() == box - 1 && inside(held(player)) == magazine + 1 && rounds(player) == all, "the refill after loading, " + what);
    }

    private static void byHand(ServerPlayer player, boolean copies) {
        var magazine = copies ? held(player).copy() : held(player);
        HOST.load(magazine, player.getInventory().getItem(SPARE));
        if (copies) player.getInventory().setItem(HAND, magazine);
    }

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
            HOST.manual = false;
            player.discard();
        }
        helper.succeed();
    }

    private static void start(ServerPlayer player) {
        PackActions.stop(player, "stopped");
        HOST.manual = false;
        var inventory = player.getInventory();
        inventory.clearContent();
        inventory.selected = HAND;
        inventory.setItem(HAND, fill(new ItemStack(Items.GLASS_BOTTLE), STARTED));
        inventory.setItem(SPARE, new ItemStack(Items.PAPER, SPARES));
        HOST.carton = ReserveBox.empty(0);
        if (ReserveBox.put(HOST.carton, new ItemStack(Items.PAPER, BOXED)) != BOXED) throw new IllegalStateException("AF5 manual carton fixture");
    }

    private static void beforeSecondRound(GameTestHelper helper, ServerPlayer player) {
        start(player);
        request(helper, player, true, "the refill");
        run(player, 2 * PackActions.REFILL_TICKS - 1);
        helper.assertTrue(boxed() == BOXED - 1, "not one round before loading");
    }

    private static void request(GameTestHelper helper, ServerPlayer player, boolean expected, String what) {
        PackActions.request(player, PackActions.Action.REFILL_HELD, 0);
        helper.assertTrue(PackActions.active(player) == expected, what + (expected ? " refused" : " started"));
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    private static ItemStack held(ServerPlayer player) {
        return player.getInventory().getItem(HAND);
    }

    private static ItemStack fill(ItemStack magazine, int count) {
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(new ItemStack(Items.PAPER, count))));
        return magazine;
    }

    private static int inside(ItemStack magazine) {
        return magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne().getCount();
    }

    private static int boxed() {
        return ReserveBox.count(HOST.carton);
    }

    private static int loose(ServerPlayer player) {
        return player.getInventory().getItem(SPARE).getCount();
    }

    private static int rounds(ServerPlayer player) {
        return boxed() + inside(held(player)) + loose(player);
    }
}
