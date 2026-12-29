package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The smallest reserve box as a carton inside a loose pouch. PM1 has checked the box in ordinary slots. Here its slot is only data of
 * another stack. Every round is counted in slots, pouch, box, magazine and on the cursor. Each case runs in one server tick.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class PouchCheck {
    private static final int POUCH = 0, MAGAZINE = 1, RIGHT = 1, CAPACITY = 60;
    private static final String NINE = "test:9mm", RIFLE = "test:556";

    private PouchCheck() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void aBoxFillsAndEmptiesInsideThePouch(GameTestHelper helper) {
        playing(helper, player -> {
            helper.assertTrue(PackConfig.CAPACITY[0].get() == CAPACITY, "capacity changed");
            player.getInventory().setItem(POUCH, PouchHost.pouch(ReserveBox.empty(0)));
            var menu = open(player, false);

            // Partly, then only as much as fits, then nothing more.
            int[][] steps = {{25, 25, 0}, {50, 60, 15}, {15, 60, 15}};
            for (int[] step : steps) {
                menu.setCarried(PouchHost.rounds(NINE, step[0]));
                int all = rounds(player, NINE);
                click(player, 0);
                helper.assertTrue(boxed(player, 0) == step[1] && menu.getCarried().getCount() == step[2] && rounds(player, NINE) == all,
                        "filled wrong with " + step[0] + ": " + boxed(player, 0) + " and " + menu.getCarried());
            }

            // Another caliber, into a full box and into one with room.
            for (int left : new int[] {60, 20}) {
                player.getInventory().setItem(POUCH, PouchHost.pouch(box(NINE, left)));
                menu = open(player, false);
                var before = player.getInventory().getItem(POUCH).copy();
                menu.setCarried(PouchHost.rounds(RIFLE, 7));
                click(player, 0);
                helper.assertTrue(menu.getCarried().getCount() == 7 && ItemStack.matches(before, player.getInventory().getItem(POUCH)),
                        "mixed with " + left + " inside");
            }

            // Out onto the cursor. After that the box is new and takes the other caliber.
            menu.setCarried(ItemStack.EMPTY);
            click(player, 0);
            helper.assertTrue(ItemStack.matches(menu.getCarried(), PouchHost.rounds(NINE, 20)), "took " + menu.getCarried());
            helper.assertTrue(ItemStack.matches(inPouch(player, 0), ReserveBox.empty(0)), "an emptied box is not like new");
            menu.setCarried(PouchHost.rounds(RIFLE, 7));
            click(player, 0);
            helper.assertTrue(menu.getCarried().isEmpty() && boxed(player, 0) == 7 && rounds(player, RIFLE) == 7, "keeps its old kind");
            close(player);
            helper.succeed();
        });
    }

    /** The rounds are on the cursor when the screen closes. What finds no place has to lie on the ground, once. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void takingOutWithAFullInventoryKeepsEveryRound(GameTestHelper helper) {
        playing(helper, player -> {
            var place = helper.absolutePos(new BlockPos(1, 2, 1)).getCenter();
            player.moveTo(place);
            var inventory = player.getInventory();
            for (int loose : new int[] {54, 64}) {
                crowd(player);
                inventory.setItem(POUCH, PouchHost.pouch(box(NINE, CAPACITY)));
                inventory.setItem(MAGAZINE, PouchHost.rounds(NINE, loose));
                var before = copy(player);
                open(player, false);
                click(player, 0);
                helper.assertTrue(player.containerMenu.getCarried().getCount() == CAPACITY && boxed(player, 0) == 0
                        && rounds(player, NINE) == CAPACITY + loose, "wrong on the cursor");
                close(player);
                var found = helper.getLevel().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(place, 6, 6, 6));
                var dropped = found.stream().map(each -> each.getItem().copy()).toList();
                found.forEach(ItemEntity::discard);
                helper.assertTrue(dropped.size() == 1 && ItemStack.matches(dropped.getFirst(), PouchHost.rounds(NINE, CAPACITY + loose - 64)),
                        "on the ground with " + loose + " loose: " + dropped);
                helper.assertTrue(inventory.getItem(MAGAZINE).getCount() == 64 && rounds(player, NINE) == 64
                        && ItemStack.matches(inPouch(player, 0), ReserveBox.empty(0)), "wrong after closing");
                others(helper, before, player, "taking out");
            }
            helper.succeed();
        });
    }

    /** No free slot, a magazine in the hand and one next to the box, another caliber in the pouch, and a reload of the save halfway. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void refillingOutOfThePouchSurvivesAReload(GameTestHelper helper) {
        playing(helper, player -> {
            crowd(player);
            var inventory = player.getInventory();
            inventory.setItem(POUCH, PouchHost.pouch(box(RIFLE, 30), box(NINE, 40), magazine(NINE, 5)));
            inventory.setItem(MAGAZINE, magazine(NINE, 28));
            var before = copy(player);
            long weight = weight(player);
            int nine = rounds(player, NINE), needed = 2 + 25, half = 10;

            request(helper, player, PackActions.Action.REFILL_ALL, true);
            refill(helper, player, 0, half, nine, weight);
            // Leaving ends the job. The player comes back with exactly what was written.
            PackActions.stop(player, "stopped");
            var kept = copy(player);
            var saved = new CompoundTag();
            saved.put("Inventory", inventory.save(new ListTag()));
            inventory.clearContent();
            inventory.load(throughBytes(saved).getList("Inventory", Tag.TAG_COMPOUND));
            for (int slot = 0; slot < kept.size(); slot++)
                helper.assertTrue(ItemStack.matches(kept.get(slot), inventory.getItem(slot)), "slot " + slot + " changed by saving");
            run(player, 20);
            helper.assertTrue(boxed(player, 1) == 40 - half, "went on by itself after the reload");

            request(helper, player, PackActions.Action.REFILL_ALL, true);
            refill(helper, player, half, needed, nine, weight);
            run(player, PackActions.REFILL_TICKS);
            helper.assertTrue(!PackActions.active(player) && loaded(inventory.getItem(MAGAZINE)) == 30 && loaded(inPouch(player, 2)) == 30
                    && boxed(player, 1) == 40 - needed && boxed(player, 0) == 30, "wrong end");
            others(helper, before, player, "refilling");

            // Only the other caliber is left. Nothing may start.
            inventory.setItem(POUCH, PouchHost.pouch(box(RIFLE, 30)));
            inventory.setItem(MAGAZINE, magazine(NINE, 28));
            inventory.selected = MAGAZINE;
            before = copy(player);
            request(helper, player, PackActions.Action.REFILL_ALL, false);
            request(helper, player, PackActions.Action.REFILL_HELD, false);
            helper.assertTrue(ItemStack.matches(before.get(POUCH), inventory.getItem(POUCH))
                    && ItemStack.matches(before.get(MAGAZINE), inventory.getItem(MAGAZINE)), "wrong caliber moved");
            helper.succeed();
        });
    }

    /** Box and magazine are two writes into the same pouch. A slot that refuses, and a pouch that is opened, moved or gone. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void anInterruptedRefillLeavesNoHalfStep(GameTestHelper helper) {
        playing(helper, player -> {
            var inventory = player.getInventory();
            for (boolean inside : new boolean[] {true, false}) {
                int target = inside ? PouchHost.INSIDE + 1 : MAGAZINE;
                for (int refused : new int[] {PouchHost.INSIDE, target}) {
                    inventory.clearContent();
                    inventory.setItem(POUCH, inside ? PouchHost.pouch(box(NINE, 40), magazine(NINE, 3)) : PouchHost.pouch(box(NINE, 40)));
                    if (!inside) inventory.setItem(MAGAZINE, magazine(NINE, 3));
                    var before = copy(player);
                    PouchHost.refused = refused;
                    request(helper, player, PackActions.Action.REFILL_ALL, true);
                    run(player, 50);
                    PouchHost.refused = -1;
                    helper.assertTrue(!PackActions.active(player), "goes on although slot " + refused + " refuses");
                    for (int slot = 0; slot < before.size(); slot++)
                        helper.assertTrue(ItemStack.matches(before.get(slot), inventory.getItem(slot)), "half a step, slot " + refused + " refused");
                }
            }

            inventory.clearContent();
            inventory.setItem(POUCH, PouchHost.pouch(box(NINE, 40)));
            inventory.setItem(MAGAZINE, magazine(NINE, 3));
            // The opened pouch holds its own stacks. A refill must not write past them.
            request(helper, player, PackActions.Action.REFILL_ALL, true);
            run(player, 7);
            open(player, false);
            run(player, 50);
            helper.assertTrue(!PackActions.active(player) && boxed(player, 0) == 39 && rounds(player, NINE) == 43, "went on in an open pouch");
            close(player);

            // Moved it is found again. Taken away it is not, and keeps what is inside.
            request(helper, player, PackActions.Action.REFILL_ALL, true);
            run(player, 5);
            inventory.setItem(20, inventory.removeItemNoUpdate(POUCH));
            run(player, 5);
            var gone = inventory.removeItemNoUpdate(20);
            run(player, 50);
            helper.assertTrue(!PackActions.active(player) && loaded(inventory.getItem(MAGAZINE)) == 6
                    && ReserveBox.count(PouchHost.contents(gone).getFirst()) == 37, "wrong after moving and removing the pouch");
            helper.succeed();
        });
    }

    /**
     * The control. A pouch slot that hands out copies loses rounds while filling and doubles them while emptying. That is a mistake of
     * such a slot and not of the box, and the count above has to notice it.
     */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void theCountNoticesASlotThatHandsOutCopies(GameTestHelper helper) {
        playing(helper, player -> {
            player.getInventory().setItem(POUCH, PouchHost.pouch(ReserveBox.empty(0)));
            open(player, true).setCarried(PouchHost.rounds(NINE, 40));
            click(player, 0);
            int filled = rounds(player, NINE);
            player.getInventory().setItem(POUCH, PouchHost.pouch(box(NINE, 40)));
            open(player, true);
            click(player, 0);
            int emptied = rounds(player, NINE);
            LogUtils.getLogger().info("AF5 pouch control of 40 rounds: filled={} emptied={}", filled, emptied);
            helper.assertTrue(filled == 0 && emptied == 80, "the control found " + filled + " and " + emptied);
            player.containerMenu.setCarried(ItemStack.EMPTY);
            close(player);
            helper.succeed();
        });
    }

    // Helpers

    private interface Case { void run(ServerPlayer player); }

    /** As in PM1: an empty player with the setting on, and everything shared is put back. */
    @SuppressWarnings("removal")
    private static void playing(GameTestHelper helper, Case what) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(PackHost.current() instanceof PouchHost, "another host");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        var player = helper.makeMockServerPlayerInLevel();
        try {
            flag.set(true);
            player.getInventory().clearContent();
            player.getInventory().selected = 0;
            what.run(player);
        } finally {
            flag.set(previous);
            PouchHost.refused = -1;
            PackActions.stop(player, "stopped");
            player.containerMenu = player.inventoryMenu;
            player.discard();
        }
    }

    private static PouchHost.Menu open(ServerPlayer player, boolean copies) {
        var menu = new PouchHost.Menu(player, player.getInventory().getItem(POUCH), copies);
        player.containerMenu = menu;
        return menu;
    }

    private static void click(ServerPlayer player, int slot) {
        player.containerMenu.clicked(slot, RIGHT, ClickType.PICKUP, player);
    }

    /** Minecraft's own end of a screen, which gives back what is on the cursor. */
    private static void close(ServerPlayer player) {
        player.containerMenu.removed(player);
        player.containerMenu = player.inventoryMenu;
    }

    private static void request(GameTestHelper helper, ServerPlayer player, PackActions.Action action, boolean expected) {
        PackActions.request(player, action, 0);
        helper.assertTrue(PackActions.active(player) == expected, action + (expected ? " refused" : " started"));
    }

    private static void run(ServerPlayer player, int ticks) {
        for (int i = 0; i < ticks; i++) PackActions.tick(player);
    }

    /** From one number of moved rounds to another, looking at every tick. */
    private static void refill(GameTestHelper helper, ServerPlayer player, int from, int to, int all, long weight) {
        for (int age = 1; age <= (to - from) * PackActions.REFILL_TICKS; age++) {
            PackActions.tick(player);
            int moved = from + age / PackActions.REFILL_TICKS;
            helper.assertTrue(boxed(player, 1) == 40 - moved && boxed(player, 0) == 30 && rounds(player, NINE) == all
                    && rounds(player, RIFLE) == 30 && weight(player) == weight, "wrong after " + moved + " rounds and " + age + " ticks");
        }
    }

    /** Every ordinary slot taken by something that has nothing to do with rounds. */
    private static void crowd(ServerPlayer player) {
        for (int slot = 0; slot < 36; slot++) player.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
    }

    private static List<ItemStack> copy(ServerPlayer player) {
        var inventory = player.getInventory();
        return IntStream.range(0, inventory.getContainerSize()).mapToObj(slot -> inventory.getItem(slot).copy()).toList();
    }

    private static void others(GameTestHelper helper, List<ItemStack> before, ServerPlayer player, String what) {
        for (int slot = 0; slot < before.size(); slot++)
            if (slot != POUCH && slot != MAGAZINE)
                helper.assertTrue(ItemStack.matches(before.get(slot), player.getInventory().getItem(slot)), what + " changed slot " + slot);
    }

    private static CompoundTag throughBytes(CompoundTag tag) {
        try {
            var bytes = new ByteArrayOutputStream();
            NbtIo.write(tag, new DataOutputStream(bytes));
            return NbtIo.read(new DataInputStream(new ByteArrayInputStream(bytes.toByteArray())));
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static ItemStack inPouch(ServerPlayer player, int slot) {
        return PackHost.current().read(player, PouchHost.INSIDE + slot);
    }

    private static int boxed(ServerPlayer player, int slot) {
        return ReserveBox.count(inPouch(player, slot));
    }

    private static ItemStack inside(ItemStack magazine) {
        return magazine.getItem() instanceof FieldMagazine
                ? magazine.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne() : ItemStack.EMPTY;
    }

    private static int loaded(ItemStack magazine) {
        return inside(magazine).getCount();
    }

    /** Slots, the pouch's own slots and the cursor. */
    private static List<ItemStack> carried(ServerPlayer player) {
        var host = PackHost.current();
        var all = new ArrayList<>(host.storage(player).mapToObj(slot -> host.read(player, slot)).toList());
        all.add(player.containerMenu.getCarried());
        return all;
    }

    private static int rounds(ServerPlayer player, String caliber) {
        var kind = PouchHost.rounds(caliber, 1);
        int sum = 0;
        for (var stack : carried(player)) {
            if (ItemStack.isSameItemSameComponents(stack, kind)) sum += stack.getCount();
            if (ItemStack.isSameItemSameComponents(inside(stack), kind)) sum += loaded(stack);
            if (ItemStack.isSameItemSameComponents(ReserveBox.round(stack), kind)) sum += ReserveBox.count(stack);
        }
        return sum;
    }

    /** The pouch's slots have to be listed one by one, because {@link PackWeight} does not look into a pouch. */
    private static long weight(ServerPlayer player) {
        var host = PackHost.current();
        return PackWeight.total(carried(player), stack -> host.grams(stack) + (inside(stack).isEmpty() ? 0 : host.grams(inside(stack))));
    }

    private static ItemStack magazine(String caliber, int count) {
        var magazine = new ItemStack(BuiltInRegistries.ITEM.get(PackMounts.id("field_magazine")));
        magazine.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(PouchHost.rounds(caliber, count))));
        return magazine;
    }

    private static ItemStack box(String caliber, int count) {
        var box = ReserveBox.empty(0);
        if (ReserveBox.put(box, PouchHost.rounds(caliber, count)) != count) throw new IllegalStateException("AF5 pouch fixture: " + count);
        return box;
    }
}
