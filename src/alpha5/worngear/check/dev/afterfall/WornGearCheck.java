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
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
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
 * The smallest reserve box in worn equipment that is only handed out as a copy. The equipment is two places outside the inventory, a
 * piece is a saddle with Minecraft's container data. Each case runs in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class WornGearCheck {
    private static final String NINE = "test:9mm", RIFLE = "test:556";
    private static final int LOOSE = 0, MAGAZINE = 1;

    /** The only place where worn pieces are kept. Reading and writing both copy. */
    private static final class Body implements WornGear {
        final ItemStack[] worn = {ItemStack.EMPTY, ItemStack.EMPTY};
        int writes;
        boolean refuses, fails;

        @Override public int pieces() { return worn.length; }

        @Override public ItemStack read(ServerPlayer player, int piece) { return worn[piece].copy(); }

        @Override
        public void write(ServerPlayer player, int piece, ItemStack stack) {
            writes++;
            if (fails) throw new IllegalStateException("AF5 worn gear: intended failure");
            if (!refuses) worn[piece] = stack.copy();
        }
    }

    private static final class Base extends TrialPacks.Host {
        int syncs, refused = -1;

        @Override public Optional<PackMounts.Size> size(ItemStack gun) { return Optional.empty(); }

        @Override public boolean locked(ServerPlayer player) { return false; }

        @Override
        public boolean round(ItemStack stack) {
            return stack.is(Items.PAPER) && stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().contains("AmmoId");
        }

        @Override
        public void write(ServerPlayer player, int slot, ItemStack stack) {
            if (slot != refused) super.write(player, slot, stack);
        }

        @Override
        public void sync(ServerPlayer player) {
            syncs++;
            super.sync(player);
        }
    }

    private static final Body BODY = new Body();
    private static final Base BASE = new Base();

    @EventBusSubscriber(modid = Afterfall.MOD_ID, bus = EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        private Setup() {}

        @SubscribeEvent
        public static void setup(FMLCommonSetupEvent event) {
            event.enqueueWork(() -> PackHost.install(new WornGearHost(BASE, BODY)));
        }
    }

    private WornGearCheck() {}

    /** Magazine in the hand, in the same piece and in the other piece. Looks at every tick. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void everyRoundWritesEachPieceOnce(GameTestHelper helper) {
        playing(helper, player -> {
            var piece = piece(box(RIFLE, 30), box(NINE, 40), magazine(NINE, 5));
            piece.set(DataComponents.CUSTOM_NAME, Component.literal("mine"));
            BODY.worn[0] = piece;
            player.getInventory().setItem(MAGAZINE, magazine(NINE, 28));
            // Counted by hand once, so the sum is right and not only constant.
            long round = grams(rounds(NINE, 1));
            helper.assertTrue(round > 0 && BODY.hidden(BODY.read(player, 0), WornGearCheck::grams)
                    == 2 * grams(ReserveBox.empty(0)) + grams(magazine(NINE, 5)) + 30 * grams(rounds(RIFLE, 1)) + 40 * round, "wrong weight");
            // First the two missing in the hand, then the 25 in the piece.
            refill(helper, player, 27, 1);
            helper.assertTrue(loaded(player.getInventory().getItem(MAGAZINE)) == 30 && loaded(inside(0, 2)) == 30
                    && ReserveBox.count(inside(0, 1)) == 13 && ReserveBox.count(inside(0, 0)) == 30, "wrong end");
            helper.assertTrue(ItemStack.matches(BODY.worn[0], BODY.with(piece, BODY.contents(BODY.worn[0]))), "lost other data");
            LogUtils.getLogger().info("AF5 worn gear: rounds=27 writebacks={} syncs={}", BODY.writes, BASE.syncs);

            player.getInventory().clearContent();
            BODY.worn[0] = piece(box(NINE, 40));
            BODY.worn[1] = piece(magazine(NINE, 27));
            refill(helper, player, 3, 2);
            helper.assertTrue(ReserveBox.count(inside(0, 0)) == 37 && loaded(inside(1, 0)) == 30, "wrong between two pieces");
        });
    }

    /** Refused or failed by the equipment, or by the ordinary slot on the other side of the step. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aRefusedWritebackChangesNothing(GameTestHelper helper) {
        playing(helper, player -> {
            for (boolean fails : new boolean[] {false, true})
                for (boolean hand : new boolean[] {false, true}) {
                    BODY.worn[0] = hand ? piece(box(NINE, 40)) : piece(box(NINE, 40), magazine(NINE, 3));
                    player.getInventory().setItem(MAGAZINE, hand ? magazine(NINE, 3) : ItemStack.EMPTY);
                    BODY.fails = fails;
                    BODY.refuses = !fails;
                    unchanged(helper, player, 1, "equipment, hand=" + hand + " fails=" + fails);
                    BODY.fails = BODY.refuses = false;
                }
            // The box in the piece is written, then put back.
            BODY.worn[0] = piece(box(NINE, 40));
            player.getInventory().setItem(MAGAZINE, magazine(NINE, 3));
            BASE.refused = MAGAZINE;
            unchanged(helper, player, 2, "magazine in the hand");
            // The box in the ordinary slot refuses first, so the piece is not touched at all.
            BODY.worn[0] = piece(magazine(NINE, 3));
            player.getInventory().setItem(MAGAZINE, box(NINE, 40));
            unchanged(helper, player, 0, "box in the inventory");
        });
    }

    /** The same pouch serves while it is worn, and never while it is loose, nested or taken off. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void onlyWornPiecesServeARefill(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            var pouch = piece(box(NINE, 40));
            inventory.setItem(MAGAZINE, magazine(NINE, 3));
            inventory.setItem(LOOSE, pouch.copy());
            request(helper, player, false, "a loose pouch");
            BODY.worn[0] = piece(box(RIFLE, 30));
            request(helper, player, false, "a loose pouch next to another caliber");
            BODY.worn[0] = piece(pouch.copy());
            request(helper, player, false, "a pouch in a pouch");
            helper.assertTrue(BODY.writes == 0 && ItemStack.matches(inventory.getItem(LOOSE), pouch), "touched a loose pouch");

            // Worn it works at once. Taken off in the middle it stops and keeps the rest.
            inventory.setItem(LOOSE, ItemStack.EMPTY);
            BODY.worn[0] = pouch.copy();
            request(helper, player, true, "a worn pouch");
            run(player, PackActions.REFILL_TICKS);
            inventory.setItem(LOOSE, BODY.worn[0]);
            BODY.worn[0] = ItemStack.EMPTY;
            run(player, 20);
            helper.assertTrue(!PackActions.active(player) && loaded(inventory.getItem(MAGAZINE)) == 4 && BODY.writes == 1
                    && ItemStack.matches(inventory.getItem(LOOSE), piece(box(NINE, 39))), "went on after taking it off");
        });
    }

    // Helpers

    /** An empty player with the setting on, and everything shared is put back. */
    @SuppressWarnings("removal")
    private static void playing(GameTestHelper helper, Consumer<ServerPlayer> what) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() instanceof WornGearHost, "another host");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        var player = helper.makeMockServerPlayerInLevel();
        reset();
        try {
            flag.set(true);
            player.getInventory().clearContent();
            player.getInventory().selected = MAGAZINE;
            what.accept(player);
        } finally {
            flag.set(previous);
            PackActions.stop(player, "stopped");
            reset();
            player.discard();
        }
        helper.succeed();
    }

    private static void reset() {
        Arrays.fill(BODY.worn, ItemStack.EMPTY);
        BODY.writes = BASE.syncs = 0;
        BODY.refuses = BODY.fails = false;
        BASE.refused = -1;
    }

    private static void request(GameTestHelper helper, ServerPlayer player, boolean expected, String what) {
        PackActions.request(player, PackActions.Action.REFILL_ALL, 0);
        helper.assertTrue(PackActions.active(player) == expected, what + (expected ? " refused" : " started a refill"));
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    /** Until nothing fits any more. Rounds and weight are compared in every tick, writebacks with the rounds moved. */
    private static void refill(GameTestHelper helper, ServerPlayer player, int moves, int pieces) {
        BODY.writes = BASE.syncs = 0;
        int all = count(player);
        long weight = weight(player);
        request(helper, player, true, "refill");
        for (int age = 1; age <= moves * PackActions.REFILL_TICKS; age++) {
            PackActions.tick(player);
            int moved = age / PackActions.REFILL_TICKS;
            helper.assertTrue(BODY.writes == moved * pieces && BASE.syncs == moved && count(player) == all && weight(player) == weight,
                    "tick " + age + ": writebacks=" + BODY.writes + " syncs=" + BASE.syncs + " rounds=" + count(player) + " of " + all
                            + " grams=" + weight(player) + " of " + weight);
        }
        run(player, PackActions.REFILL_TICKS);
        helper.assertTrue(!PackActions.active(player) && BODY.writes == moves * pieces && BASE.syncs == moves, "goes on after the last round");
    }

    private static void unchanged(GameTestHelper helper, ServerPlayer player, int writes, String what) {
        BODY.writes = 0;
        var before = BODY.worn[0].copy();
        var slot = player.getInventory().getItem(MAGAZINE).copy();
        request(helper, player, true, what);
        run(player, 20);
        helper.assertTrue(!PackActions.active(player) && BODY.writes == writes && ItemStack.matches(before, BODY.worn[0])
                && ItemStack.matches(slot, player.getInventory().getItem(MAGAZINE)), "half a step, refused by " + what + ", writes=" + BODY.writes);
    }

    private static ItemStack piece(ItemStack... contents) {
        var piece = new ItemStack(Items.SADDLE);
        piece.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return piece;
    }

    private static ItemStack rounds(String caliber, int count) {
        var rounds = new ItemStack(Items.PAPER, count);
        var data = new CompoundTag();
        data.putString("AmmoId", caliber);
        CustomData.set(DataComponents.CUSTOM_DATA, rounds, data);
        return rounds;
    }

    private static ItemStack magazine(String caliber, int count) {
        var magazine = new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine")));
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(rounds(caliber, count))));
        return magazine;
    }

    private static ItemStack box(String caliber, int count) {
        var box = ReserveBox.empty(0);
        if (ReserveBox.put(box, rounds(caliber, count)) != count) throw new IllegalStateException("AF5 worn gear fixture: " + count);
        return box;
    }

    private static ItemStack inside(int piece, int index) {
        return BODY.contents(BODY.worn[piece]).get(index);
    }

    private static ItemStack roundsIn(ItemStack magazine) {
        return magazine.getItem() instanceof FieldMagazine
                ? magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne() : ItemStack.EMPTY;
    }

    private static int loaded(ItemStack magazine) {
        return roundsIn(magazine).getCount();
    }

    /** The trial's weights do not know the rounds in a magazine. */
    private static long grams(ItemStack stack) {
        var loaded = roundsIn(stack);
        return BASE.grams(stack) + (loaded.isEmpty() ? 0 : BASE.grams(loaded));
    }

    private static List<ItemStack> ordinary(ServerPlayer player) {
        return IntStream.range(0, 36).mapToObj(player.getInventory()::getItem).filter(stack -> !stack.isEmpty()).toList();
    }

    /** Rounds in boxes and magazines, read from the real places and not through the host. */
    private static int count(ServerPlayer player) {
        var all = new ArrayList<>(ordinary(player));
        for (var worn : BODY.worn) all.addAll(BODY.contents(worn));
        return all.stream().mapToInt(stack -> ReserveBox.count(stack) + loaded(stack)).sum();
    }

    /** As a stamina rule would do it: every stack once, with one of the two sums for what is hidden in it. */
    private static long weight(ServerPlayer player) {
        long sum = 0;
        for (var stack : ordinary(player)) sum += grams(stack) + PackWeight.hidden(stack, WornGearCheck::grams);
        for (int piece = 0; piece < BODY.pieces(); piece++) {
            var worn = BODY.read(player, piece);
            if (!worn.isEmpty()) sum += grams(worn) + BODY.hidden(worn, WornGearCheck::grams);
        }
        return sum;
    }
}
