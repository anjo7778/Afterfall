package dev.afterfall;

import com.mojang.datafixers.util.Pair;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Clicks a field magazine in a real inventory menu. Paper stands in for rounds of a weapon mod that uses one item for all
 * calibers and keeps the caliber and its stack limit in the stack. That TaCZ works this way is an assumption, so passing
 * says nothing about TaCZ itself.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class FieldMagazineGameTest {
    private static final int SLOT = 9, LEFT = 0, RIGHT = 1;

    private FieldMagazineGameTest() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazineKeepsCalibersApart(GameTestHelper helper) {
        check(helper, player -> {
            hold(player, magazine(rounds("test:9mm", 20, 60)), rounds("test:556", 10, 60));
            click(player, RIGHT);
            expect(helper, player, magazine(rounds("test:9mm", 20, 60)), rounds("test:556", 10, 60), "mixed calibers");
            player.inventoryMenu.setCarried(rounds("test:9mm", 15, 60));
            click(player, RIGHT);
            expect(helper, player, magazine(rounds("test:9mm", 30, 60)), rounds("test:9mm", 5, 60), "same caliber");
            click(player, RIGHT);
            expect(helper, player, magazine(rounds("test:9mm", 30, 60)), rounds("test:9mm", 5, 60), "full magazine");
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazineChangesCaliberOnlyWhenEmpty(GameTestHelper helper) {
        check(helper, player -> {
            hold(player, magazine(rounds("test:9mm", 12, 60)), ItemStack.EMPTY);
            click(player, RIGHT);
            expect(helper, player, magazine(), rounds("test:9mm", 12, 60), "unload");
            player.inventoryMenu.setCarried(rounds("test:556", 8, 60));
            click(player, RIGHT);
            expect(helper, player, magazine(rounds("test:556", 8, 60)), ItemStack.EMPTY, "new caliber");
        });
    }

    /** Large calibers may stack to less than the magazine holds. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazineRespectsShortStacks(GameTestHelper helper) {
        check(helper, player -> {
            hold(player, magazine(rounds("test:50bmg", 6, 10)), rounds("test:50bmg", 10, 10));
            click(player, RIGHT);
            expect(helper, player, magazine(rounds("test:50bmg", 10, 10)), rounds("test:50bmg", 6, 10), "short stack");
            click(player, RIGHT);
            expect(helper, player, magazine(rounds("test:50bmg", 10, 10)), rounds("test:50bmg", 6, 10), "past the limit");
        });
    }

    /** A changed gun pack can lower the stack limit of rounds that are already loaded. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazineReturnsRoundsAboveTheirLimit(GameTestHelper helper) {
        check(helper, player -> {
            hold(player, magazine(rounds("test:gone", 30, 1)), rounds("test:gone", 1, 1));
            click(player, RIGHT);
            expect(helper, player, magazine(rounds("test:gone", 30, 1)), rounds("test:gone", 1, 1), "added past the limit");
            player.inventoryMenu.setCarried(ItemStack.EMPTY);
            click(player, RIGHT);
            expect(helper, player, magazine(), rounds("test:gone", 30, 1), "unload past the limit");
            player.inventoryMenu.clicked(SLOT + 1, LEFT, ClickType.PICKUP, player);
            int placed = player.inventoryMenu.getSlot(SLOT + 1).getItem().getCount();
            helper.assertTrue(placed + player.inventoryMenu.getCarried().getCount() == 30, "rounds lost when placed");
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazineSavesItsCaliber(GameTestHelper helper) {
        check(helper, player -> {
            var registries = helper.getLevel().registryAccess();
            for (var shell : List.of(magazine(), magazine(rounds("test:9mm", 7, 60)), magazine(rounds("test:556", 30, 60)),
                    magazine(rounds("test:gone", 30, 1)))) {
                var loaded = ItemStack.parse(registries, shell.save(registries)).orElseThrow();
                helper.assertTrue(ItemStack.matches(shell, loaded), "changed by saving: " + shell);
            }
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazineLeavesOtherClicksAlone(GameTestHelper helper) {
        check(helper, player -> {
            var stone = new ItemStack(Items.STONE, 3);
            hold(player, magazine(rounds("test:9mm", 5, 60)), stone.copy());
            click(player, RIGHT);
            expect(helper, player, stone, magazine(rounds("test:9mm", 5, 60)), "ordinary swap");
            hold(player, magazine(), ItemStack.EMPTY);
            click(player, RIGHT);
            expect(helper, player, ItemStack.EMPTY, magazine(), "pick up an empty magazine");
            hold(player, magazine(rounds("test:9mm", 5, 60)), ItemStack.EMPTY);
            click(player, LEFT);
            expect(helper, player, ItemStack.EMPTY, magazine(rounds("test:9mm", 5, 60)), "pick up a loaded magazine");
        });
    }

    /** The first version always counted to 30, so a full magazine of a large caliber looked unfinished. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazineShowsTheRealLimit(GameTestHelper helper) {
        check(helper, player -> {
            shows(helper, magazine(), 0, 30, 0);
            shows(helper, magazine(rounds("test:9mm", 1, 60)), 1, 30, 1);
            shows(helper, magazine(rounds("test:9mm", 30, 60)), 30, 30, 13);
            shows(helper, magazine(rounds("test:50bmg", 4, 10)), 4, 10, 5);
            shows(helper, magazine(rounds("test:50bmg", 10, 10)), 10, 10, 13);
            // Loaded before the limit dropped to one.
            shows(helper, magazine(rounds("test:gone", 30, 1)), 30, 30, 13);
        });
    }

    /** Only commands or edited saves can make one. In the first version a right-click on it threw an exception. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void magazineInsideMagazineIsHarmless(GameTestHelper helper) {
        check(helper, player -> {
            for (var inner : List.of(magazine(), magazine(rounds("test:9mm", 5, 60)))) {
                hold(player, magazine(inner), rounds("test:9mm", 5, 60));
                click(player, RIGHT);
                expect(helper, player, magazine(inner), rounds("test:9mm", 5, 60), "fill a nested magazine");
                player.inventoryMenu.setCarried(ItemStack.EMPTY);
                click(player, RIGHT);
                expect(helper, player, ItemStack.EMPTY, magazine(inner), "pick up a nested magazine");
            }
        });
    }

    private interface Case {
        void run(Player player);
    }

    /** Turns the setting on and lets paper count as rounds, then puts both back. */
    private static void check(GameTestHelper helper, Case test) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        Map<TagKey<Item>, List<Holder<Item>>> tags = BuiltInRegistries.ITEM.getTags()
                .collect(Collectors.toMap(Pair::getFirst, tag -> tag.getSecond().stream().toList()));
        // An absent tag would otherwise keep the paper after the test.
        tags.putIfAbsent(FieldMagazine.ROUNDS, List.of());
        var changed = new HashMap<>(tags);
        var accepted = new ArrayList<>(tags.get(FieldMagazine.ROUNDS));
        accepted.add(Items.PAPER.builtInRegistryHolder());
        changed.put(FieldMagazine.ROUNDS, accepted);
        try {
            flag.set(true);
            BuiltInRegistries.ITEM.bindTags(changed);
            test.run(helper.makeMockPlayer(GameType.SURVIVAL));
        } finally {
            BuiltInRegistries.ITEM.bindTags(tags);
            flag.set(previous);
        }
        helper.succeed();
    }

    private static void hold(Player player, ItemStack slot, ItemStack cursor) {
        player.inventoryMenu.getSlot(SLOT).set(slot);
        player.inventoryMenu.setCarried(cursor);
    }

    private static void click(Player player, int button) {
        player.inventoryMenu.clicked(SLOT, button, ClickType.PICKUP, player);
    }

    private static void expect(GameTestHelper helper, Player player, ItemStack slot, ItemStack cursor, String what) {
        var actual = player.inventoryMenu.getSlot(SLOT).getItem();
        var carried = player.inventoryMenu.getCarried();
        helper.assertTrue(ItemStack.matches(actual, slot) && ItemStack.matches(carried, cursor),
                what + ": slot " + describe(actual) + ", cursor " + describe(carried));
    }

    /** A bar width of zero stands for no bar. */
    private static void shows(GameTestHelper helper, ItemStack magazine, int count, int limit, int bar) {
        var lines = new ArrayList<Component>();
        magazine.getItem().appendHoverText(magazine, Item.TooltipContext.EMPTY, lines, TooltipFlag.NORMAL);
        helper.assertTrue(lines.contains(Component.translatable("tooltip.afterfall.field_magazine.count", count, limit)),
                "expected " + count + "/" + limit + " in " + lines);
        int width = magazine.isBarVisible() ? magazine.getBarWidth() : 0;
        helper.assertTrue(width == bar, "bar " + width + " for " + count + "/" + limit);
    }

    private static String describe(ItemStack stack) {
        return stack + " " + stack.getComponentsPatch();
    }

    private static ItemStack magazine(ItemStack... contents) {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(
                ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "field_magazine")));
        // An unloaded magazine keeps an empty component, so an untouched one is given the same.
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return stack;
    }

    private static ItemStack rounds(String caliber, int count, int limit) {
        var stack = new ItemStack(Items.PAPER, count);
        var data = new CompoundTag();
        data.putString("AmmoId", caliber);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        stack.set(DataComponents.MAX_STACK_SIZE, limit);
        return stack;
    }
}
