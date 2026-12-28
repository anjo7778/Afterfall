package dev.afterfall;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Checks the rounds of the real TaCZ build. It uses no TaCZ class and does not assume how a caliber is stored: the rounds
 * are the ones TaCZ puts into its own creative tabs.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class TaczAmmoGameTest {
    private static final ResourceLocation AMMO = ResourceLocation.fromNamespaceAndPath("tacz", "ammo");
    /** Ammo definitions in the default gun pack of 1.2.0 hotfix2. */
    private static final int CALIBERS = 25;
    private static final int SLOT = 9, RIGHT = 1;

    private TaczAmmoGameTest() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void taczRoundsHaveTheirOwnIdentity(GameTestHelper helper) {
        var rounds = rounds(helper);
        for (var stack : rounds)
            System.out.println("AF5 TaCZ round " + stack.getComponentsPatch() + " stacks to " + stack.getMaxStackSize());
        helper.assertTrue(rounds.size() == CALIBERS, "calibers in the creative tabs: " + rounds.size());
        for (int i = 0; i < rounds.size(); i++) {
            helper.assertTrue(rounds.get(i).is(FieldMagazine.ROUNDS), "not accepted: " + rounds.get(i).getComponentsPatch());
            for (int j = 0; j < i; j++)
                helper.assertTrue(!ItemStack.isSameItemSameComponents(rounds.get(i), rounds.get(j)),
                        "two calibers look the same: " + rounds.get(i).getComponentsPatch());
        }
        helper.succeed();
    }

    /** Fill, refuse another caliber, save, load and unload. TaCZ has to get back exactly the rounds it made. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void taczRoundsSurviveTheMagazine(GameTestHelper helper) {
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        try {
            flag.set(true);
            var rounds = rounds(helper);
            helper.assertTrue(rounds.size() > 1, "needs two calibers");
            for (int i = 0; i < rounds.size(); i++) cycle(helper, rounds.get(i), rounds.get((i + 1) % rounds.size()));
        } finally {
            flag.set(previous);
        }
        helper.succeed();
    }

    private static void cycle(GameTestHelper helper, ItemStack round, ItemStack other) {
        var what = " " + round.getComponentsPatch();
        var registries = helper.getLevel().registryAccess();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var menu = player.inventoryMenu;
        int stack = round.getMaxStackSize(), held = Math.min(FieldMagazine.CAPACITY, stack);

        menu.getSlot(SLOT).set(magazine(ItemStack.EMPTY));
        menu.setCarried(round.copyWithCount(stack));
        menu.clicked(SLOT, RIGHT, ClickType.PICKUP, player);
        var filled = magazine(round.copyWithCount(held));
        helper.assertTrue(ItemStack.matches(menu.getSlot(SLOT).getItem(), filled), "filled with the wrong rounds" + what);
        helper.assertTrue(menu.getCarried().getCount() == stack - held, "rounds lost or doubled while filling" + what);

        menu.setCarried(other.copyWithCount(1));
        menu.clicked(SLOT, RIGHT, ClickType.PICKUP, player);
        helper.assertTrue(ItemStack.matches(menu.getSlot(SLOT).getItem(), filled)
                && ItemStack.matches(menu.getCarried(), other.copyWithCount(1)), "mixed calibers" + what);

        var loaded = ItemStack.parse(registries, menu.getSlot(SLOT).getItem().save(registries)).orElseThrow();
        helper.assertTrue(ItemStack.matches(loaded, filled), "changed by saving" + what);
        menu.getSlot(SLOT).set(loaded);
        menu.setCarried(ItemStack.EMPTY);
        menu.clicked(SLOT, RIGHT, ClickType.PICKUP, player);
        helper.assertTrue(ItemStack.matches(menu.getCarried(), round.copyWithCount(held))
                && ItemStack.matches(menu.getSlot(SLOT).getItem(), magazine(ItemStack.EMPTY)), "wrong rounds unloaded" + what);
    }

    private static List<ItemStack> rounds(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated test only");
        helper.assertTrue(BuiltInRegistries.ITEM.containsKey(AMMO), "no item " + AMMO);
        CreativeModeTabs.tryRebuildTabContents(level.enabledFeatures(), true, level.registryAccess());
        var ammo = BuiltInRegistries.ITEM.get(AMMO);
        var found = new ArrayList<ItemStack>();
        for (var tab : CreativeModeTabs.allTabs())
            for (var stack : tab.getDisplayItems())
                if (stack.is(ammo) && found.stream().noneMatch(known -> ItemStack.isSameItemSameComponents(known, stack)))
                    found.add(stack.copy());
        return found;
    }

    private static ItemStack magazine(ItemStack contents) {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(
                ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "field_magazine")));
        stack.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(contents)));
        return stack;
    }
}
