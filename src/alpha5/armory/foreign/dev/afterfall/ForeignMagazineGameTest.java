package dev.afterfall;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Magazines of another mod are never taken for rounds or for a field magazine, whatever their data says. A brick stands
 * in for taczmagazines:magazine, which keeps a family and a round count. The names of its data here are invented, so
 * passing says nothing about that mod itself. Paper stands in for TaCZ rounds.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class ForeignMagazineGameTest {
    private static final int SLOT = 9, LEFT = 0, RIGHT = 1;

    private ForeignMagazineGameTest() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void foreignMagazineIsNeverLoadedAsRounds(GameTestHelper helper) {
        check(helper, () -> {
            for (var shell : List.of(magazine(ItemStack.EMPTY), magazine(rounds(13)))) {
                for (var foreign : samples()) {
                    var tray = new SimpleContainer(ItemStack.EMPTY, shell.copy(), foreign.copy());
                    helper.assertTrue(bench(tray).fill(30) == 0, "loaded " + describe(foreign));
                    unchanged(helper, tray, shell, foreign);
                }
                // The same magazine does take real rounds.
                var tray = new SimpleContainer(ItemStack.EMPTY, shell.copy(), rounds(5));
                helper.assertTrue(bench(tray).fill(30) == 5, "refused rounds");
            }
        });
    }

    /** Includes samples that look empty to Afterfall, and one with matching rounds in Minecraft's container data. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void foreignMagazineIsNeverFilledOrUnloaded(GameTestHelper helper) {
        check(helper, () -> {
            for (var foreign : samples()) {
                var tray = new SimpleContainer(ItemStack.EMPTY, foreign.copy(), rounds(30));
                helper.assertTrue(bench(tray).fill(30) == 0, "filled " + describe(foreign));
                helper.assertTrue(bench(tray).unpack(30).isEmpty(), "unloaded " + describe(foreign));
                unchanged(helper, tray, foreign, rounds(30));
            }
            var tray = new SimpleContainer(ItemStack.EMPTY, magazine(rounds(13)), ItemStack.EMPTY);
            helper.assertTrue(ItemStack.matches(bench(tray).unpack(30), rounds(13)), "did not unload a field magazine");
        });
    }

    /** Clicking one with the other swaps them like any two items. No round moves. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void fieldMagazineAndForeignMagazineOnlySwap(GameTestHelper helper) {
        check(helper, () -> {
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var menu = player.inventoryMenu;
            for (var own : List.of(magazine(ItemStack.EMPTY), magazine(rounds(13)), magazine(rounds(30)))) {
                for (var foreign : samples()) {
                    for (int button : new int[] {LEFT, RIGHT}) {
                        menu.getSlot(SLOT).set(own.copy());
                        menu.setCarried(foreign.copy());
                        // The second click starts with the field magazine on the cursor and swaps them back.
                        for (var slot : List.of(foreign, own)) {
                            menu.clicked(SLOT, button, ClickType.PICKUP, player);
                            helper.assertTrue(ItemStack.matches(menu.getSlot(SLOT).getItem(), slot)
                                            && ItemStack.matches(menu.getCarried(), slot == own ? foreign : own),
                                    "button " + button + ": " + describe(own) + " and " + describe(foreign));
                        }
                    }
                }
            }
        });
    }

    /** The equipment slot takes anything that is not ammunition, one piece at a time and with all its data. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void foreignMagazineStaysWholeAsEquipment(GameTestHelper helper) {
        check(helper, () -> {
            for (var foreign : samples()) {
                var tray = new SimpleContainer(3);
                var source = foreign.copy();
                helper.assertTrue(bench(tray).depositEquipment(source), "refused " + describe(foreign));
                helper.assertTrue(ItemStack.matches(tray.getItem(Armory.EQUIPMENT), foreign.copyWithCount(1))
                        && source.getCount() == foreign.getCount() - 1, "changed " + describe(foreign));
                var second = foreign.copy();
                helper.assertTrue(!bench(tray).depositEquipment(second) && ItemStack.matches(second, foreign),
                        "slot taken twice by " + describe(foreign));
            }
        });
    }

    private static void check(GameTestHelper helper, Runnable test) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        try {
            flag.set(true);
            test.run();
        } finally {
            flag.set(previous);
        }
        helper.succeed();
    }

    private static void unchanged(GameTestHelper helper, SimpleContainer tray, ItemStack shell, ItemStack supply) {
        helper.assertTrue(ItemStack.matches(tray.getItem(Armory.MAGAZINE), shell)
                        && ItemStack.matches(tray.getItem(Armory.SUPPLY), supply),
                "changed " + describe(shell) + " or " + describe(supply));
    }

    private static Armory bench(SimpleContainer tray) {
        Predicate<ItemStack> nine = stack -> stack.is(Items.PAPER) && "test:9mm".equals(
                stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("AmmoId"));
        return new Armory(tray, magazine(ItemStack.EMPTY).getItem(), nine, 30);
    }

    private static List<ItemStack> samples() {
        var caliber = foreign("m4", 30, 1);
        CustomData.update(DataComponents.CUSTOM_DATA, caliber, data -> data.putString("AmmoId", "test:9mm"));
        var contents = foreign("m4", 0, 1);
        contents.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(rounds(13))));
        return List.of(new ItemStack(Items.BRICK), foreign("m4", 0, 1), foreign("m4", 13, 1), foreign("m4", 30, 1),
                // Another gun's family, more rounds than a field magazine holds, and a stack of partly used ones.
                foreign("glock", 17, 1), foreign("drum", 100, 1), foreign("m4", 13, 3), caliber, contents);
    }

    private static ItemStack foreign(String family, int ammo, int count) {
        var stack = new ItemStack(Items.BRICK, count);
        var data = new CompoundTag();
        data.putString("family", family);
        data.putInt("ammo", ammo);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }

    private static ItemStack magazine(ItemStack contents) {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(
                ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "field_magazine")));
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return stack;
    }

    private static ItemStack rounds(int count) {
        var stack = new ItemStack(Items.PAPER, count);
        var data = new CompoundTag();
        data.putString("AmmoId", "test:9mm");
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }

    private static String describe(ItemStack stack) {
        return stack + " " + stack.getComponentsPatch();
    }
}
