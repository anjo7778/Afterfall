package dev.afterfall;

import java.util.ArrayList;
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
 * As ForeignMagazineGameTest, with the data names and the stack limit of taczmagazines:magazine 0.2.9-hotfix-Beta, and
 * with stacks of 1, 6 and 7. Its AmmoId has the same name and place as in TaCZ rounds, so only the item tells them apart.
 * A brick still stands in for the item. The family names are guesses.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class ForeignMagazineDataGameTest {
    private static final int SLOT = 9, LEFT = 0, RIGHT = 1, LIMIT = 6;
    private static final String RIFLE = "tacz:556x45", PISTOL = "tacz:9mm";

    private ForeignMagazineDataGameTest() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void stackedForeignMagazinesAreNeverRounds(GameTestHelper helper) {
        check(helper, () -> {
            for (var caliber : List.of(RIFLE, PISTOL)) {
                for (var shell : List.of(magazine(ItemStack.EMPTY), magazine(rounds(caliber, 13)))) {
                    for (var foreign : samples()) {
                        var tray = new SimpleContainer(ItemStack.EMPTY, shell.copy(), foreign.copy());
                        helper.assertTrue(bench(tray, caliber).fill(30) == 0, "loaded " + describe(foreign));
                        unchanged(helper, tray, shell, foreign);
                    }
                    var tray = new SimpleContainer(ItemStack.EMPTY, shell.copy(), rounds(caliber, 5));
                    helper.assertTrue(bench(tray, caliber).fill(30) == 5, "refused rounds");
                }
            }
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void stackedForeignMagazinesAreNeverFilledOrUnloaded(GameTestHelper helper) {
        check(helper, () -> {
            for (var caliber : List.of(RIFLE, PISTOL)) {
                for (var foreign : samples()) {
                    var tray = new SimpleContainer(ItemStack.EMPTY, foreign.copy(), rounds(caliber, 30));
                    helper.assertTrue(bench(tray, caliber).fill(30) == 0, "filled " + describe(foreign));
                    helper.assertTrue(bench(tray, caliber).unpack(30).isEmpty(), "unloaded " + describe(foreign));
                    unchanged(helper, tray, foreign, rounds(caliber, 30));
                }
            }
        });
    }

    /** Minecraft does not place a stack above its limit, so seven stay on the cursor and nothing moves. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void stackedForeignMagazinesOnlySwap(GameTestHelper helper) {
        check(helper, () -> {
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var menu = player.inventoryMenu;
            for (var own : List.of(magazine(ItemStack.EMPTY), magazine(rounds(RIFLE, 13)))) {
                for (var foreign : samples()) {
                    for (int button : new int[] {LEFT, RIGHT}) {
                        boolean fits = foreign.getCount() <= LIMIT;
                        var what = "button " + button + ": " + describe(own) + " and " + describe(foreign);
                        menu.getSlot(SLOT).set(own.copy());
                        menu.setCarried(foreign.copy());
                        menu.clicked(SLOT, button, ClickType.PICKUP, player);
                        helper.assertTrue(ItemStack.matches(menu.getSlot(SLOT).getItem(), fits ? foreign : own)
                                && ItemStack.matches(menu.getCarried(), fits ? own : foreign), "foreign on cursor, " + what);

                        menu.getSlot(SLOT).set(foreign.copy());
                        menu.setCarried(own.copy());
                        menu.clicked(SLOT, button, ClickType.PICKUP, player);
                        helper.assertTrue(ItemStack.matches(menu.getSlot(SLOT).getItem(), own)
                                && ItemStack.matches(menu.getCarried(), foreign), "foreign in slot, " + what);
                    }
                }
            }
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void stackedForeignMagazinesGiveOneAsEquipment(GameTestHelper helper) {
        check(helper, () -> {
            for (var foreign : samples()) {
                var tray = new SimpleContainer(3);
                var source = foreign.copy();
                helper.assertTrue(bench(tray, RIFLE).depositEquipment(source), "refused " + describe(foreign));
                helper.assertTrue(ItemStack.matches(tray.getItem(Armory.EQUIPMENT), foreign.copyWithCount(1))
                        && ItemStack.matches(source, foreign.copyWithCount(foreign.getCount() - 1)),
                        "changed " + describe(foreign));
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

    /** Tests item and caliber like TaczRounds, with paper in place of tacz:ammo. */
    private static Armory bench(SimpleContainer tray, String caliber) {
        Predicate<ItemStack> wanted = stack -> stack.is(Items.PAPER) && caliber.equals(
                stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("AmmoId"));
        return new Armory(tray, magazine(ItemStack.EMPTY).getItem(), wanted, 30);
    }

    /** Empty, partly used and full for a rifle and a pistol, each as 1, 6 and 7. The constructor of a tray cuts nothing. */
    private static List<ItemStack> samples() {
        var samples = new ArrayList<ItemStack>();
        for (int count : new int[] {1, LIMIT, LIMIT + 1}) {
            for (int ammo : new int[] {0, 13, 30}) samples.add(foreign("m4", 30, RIFLE, ammo, count));
            for (int ammo : new int[] {0, 5, 17}) samples.add(foreign("glock", 17, PISTOL, ammo, count));
        }
        return samples;
    }

    private static ItemStack foreign(String family, int capacity, String caliber, int ammo, int count) {
        var stack = new ItemStack(Items.BRICK, count);
        var data = new CompoundTag();
        data.putString("MagazineFamily", family);
        data.putInt("MaxCapacity", capacity);
        data.putString("AmmoId", caliber);
        data.putInt("AmmoCount", ammo);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        stack.set(DataComponents.MAX_STACK_SIZE, LIMIT);
        return stack;
    }

    private static ItemStack magazine(ItemStack contents) {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(
                ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "field_magazine")));
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return stack;
    }

    private static ItemStack rounds(String caliber, int count) {
        var stack = new ItemStack(Items.PAPER, count);
        var data = new CompoundTag();
        data.putString("AmmoId", caliber);
        CustomData.set(DataComponents.CUSTOM_DATA, stack, data);
        return stack;
    }

    private static String describe(ItemStack stack) {
        return stack + " " + stack.getComponentsPatch();
    }
}
