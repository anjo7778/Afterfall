package dev.afterfall;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * As ForeignMagazineDataGameTest, with six families that TaCZ Magazines 0.2.9-hotfix-Beta reported on a server. Caliber
 * and capacity are read from the family's name. A brick stands in for the item. Nothing here says which gun takes which
 * magazine.
 */
@GameTestHolder(Afterfall.MOD_ID)
public final class ForeignMagazineFamilyGameTest {
    private static final int LIMIT = 6;

    private record Family(String id, String caliber, int capacity) {}

    private static final List<Family> FAMILIES = List.of(
            new Family("556x45_30", "tacz:556x45", 30), new Family("556x45_20", "tacz:556x45", 20),
            new Family("762x39_30", "tacz:762x39", 30), new Family("9mm_17", "tacz:9mm", 17),
            new Family("9mm_30", "tacz:9mm", 30), new Family("308_20", "tacz:308", 20));

    private ForeignMagazineFamilyGameTest() {}

    /** Neither the same caliber nor the capacity of a field magazine makes one acceptable. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void noForeignFamilyCountsAsRounds(GameTestHelper helper) {
        check(helper, () -> {
            for (var caliber : calibers()) {
                for (var shell : List.of(magazine(ItemStack.EMPTY), magazine(rounds(caliber, 13)))) {
                    for (var foreign : samples()) {
                        var tray = new SimpleContainer(ItemStack.EMPTY, shell.copy(), foreign.copy());
                        helper.assertTrue(bench(tray, caliber).fill(30) == 0, caliber + " loaded " + describe(foreign));
                        unchanged(helper, tray, shell, foreign);
                    }
                    var tray = new SimpleContainer(ItemStack.EMPTY, shell.copy(), rounds(caliber, 5));
                    helper.assertTrue(bench(tray, caliber).fill(30) == 5, "refused rounds of " + caliber);
                }
            }
        });
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void noForeignFamilyIsFilledOrUnloaded(GameTestHelper helper) {
        check(helper, () -> {
            for (var caliber : calibers()) {
                for (var foreign : samples()) {
                    var tray = new SimpleContainer(ItemStack.EMPTY, foreign.copy(), rounds(caliber, 30));
                    helper.assertTrue(bench(tray, caliber).fill(30) == 0, caliber + " filled " + describe(foreign));
                    helper.assertTrue(bench(tray, caliber).unpack(30).isEmpty(), "unloaded " + describe(foreign));
                    unchanged(helper, tray, foreign, rounds(caliber, 30));
                }
            }
        });
    }

    /**
     * All hold 13 rounds, so families of one caliber differ only in name and capacity, and those of one capacity only in
     * name and caliber. A barrel keeps them apart, stacks equal ones to six and starts a new stack with the seventh.
     */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void foreignFamiliesNeverMerge(GameTestHelper helper) {
        check(helper, () -> {
            var barrel = new BarrelBlockEntity(BlockPos.ZERO, Blocks.BARREL.defaultBlockState());
            for (int round = 0; round < LIMIT + 1; round++)
                for (var family : FAMILIES)
                    helper.assertTrue(HopperBlockEntity.addItem(null, barrel, foreign(family, 13, 1), null).isEmpty(),
                            "no room for " + family);
            for (int slot = 0; slot < barrel.getContainerSize(); slot++) {
                int group = slot / FAMILIES.size();
                var expected = group > 1 ? ItemStack.EMPTY
                        : foreign(FAMILIES.get(slot % FAMILIES.size()), 13, group == 0 ? LIMIT : 1);
                helper.assertTrue(ItemStack.matches(barrel.getItem(slot), expected),
                        "slot " + slot + " holds " + describe(barrel.getItem(slot)));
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

    private static List<String> calibers() {
        return FAMILIES.stream().map(Family::caliber).distinct().toList();
    }

    /** Tests item and caliber like TaczRounds, with paper in place of tacz:ammo. */
    private static Armory bench(SimpleContainer tray, String caliber) {
        Predicate<ItemStack> wanted = stack -> stack.is(Items.PAPER) && caliber.equals(
                stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getString("AmmoId"));
        return new Armory(tray, magazine(ItemStack.EMPTY).getItem(), wanted, 30);
    }

    /** Each family empty, with 13 and full, as a stack of 1, 6 and 7. */
    private static List<ItemStack> samples() {
        var samples = new ArrayList<ItemStack>();
        for (var family : FAMILIES)
            for (int ammo : new int[] {0, 13, family.capacity()})
                for (int count : new int[] {1, LIMIT, LIMIT + 1}) samples.add(foreign(family, ammo, count));
        return samples;
    }

    private static ItemStack foreign(Family family, int ammo, int count) {
        var stack = new ItemStack(Items.BRICK, count);
        var data = new CompoundTag();
        data.putString("MagazineFamily", family.id());
        data.putInt("MaxCapacity", family.capacity());
        data.putString("AmmoId", family.caliber());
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
