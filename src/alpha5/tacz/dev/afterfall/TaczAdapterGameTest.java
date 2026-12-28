package dev.afterfall;

import com.tacz.guns.api.event.common.GunFireEvent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.LogicalSide;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The adapter against the real TaCZ build. It fires no gun: the shot events here are made by the test. */
@GameTestHolder(Afterfall.MOD_ID)
public final class TaczAdapterGameTest {
    /** Stack sizes in the default gun pack of 1.2.0 hotfix2. */
    private static final Map<String, Integer> SIZES = Map.ofEntries(
            Map.entry("12g", 36), Map.entry("22wmr", 64), Map.entry("300blk", 50), Map.entry("308", 48),
            Map.entry("30_06", 36), Map.entry("338", 30), Map.entry("357mag", 48), Map.entry("40mm", 6),
            Map.entry("45_70", 48), Map.entry("45acp", 60), Map.entry("46x30", 60), Map.entry("500mag", 42),
            Map.entry("50ae", 48), Map.entry("50bmg", 30), Map.entry("545x39", 60), Map.entry("556x45", 60),
            Map.entry("57x28", 60), Map.entry("58x42", 60), Map.entry("68x51fury", 60), Map.entry("762x25", 60),
            Map.entry("762x39", 60), Map.entry("762x54", 60), Map.entry("792x57", 36), Map.entry("9mm", 60),
            Map.entry("rpg_rocket", 6));

    private TaczAdapterGameTest() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void taczCalibersMatchTheReport(GameTestHelper helper) {
        var expected = new HashMap<ResourceLocation, Integer>();
        SIZES.forEach((name, size) -> expected.put(ResourceLocation.fromNamespaceAndPath("tacz", name), size));
        var found = new HashMap<ResourceLocation, Integer>();
        rounds(helper).forEach((caliber, round) -> found.put(caliber, round.getMaxStackSize()));
        helper.assertTrue(found.equals(expected), "calibers and stack sizes: " + found);

        var item = BuiltInRegistries.ITEM.get(TaczRounds.ITEM);
        var plain = new ItemStack(Items.PAPER);
        plain.set(DataComponents.CUSTOM_DATA, rounds(helper).values().iterator().next().get(DataComponents.CUSTOM_DATA));
        for (var stack : List.of(ItemStack.EMPTY, new ItemStack(item), plain))
            helper.assertTrue(TaczRounds.caliber(stack).isEmpty(), "caliber of " + stack);
        helper.succeed();
    }

    /** A full magazine of each caliber, and no other caliber on its bench. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void taczBenchServesOneCaliber(GameTestHelper helper) {
        var flag = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previous = flag.get();
        try {
            flag.set(true);
            var rounds = List.copyOf(rounds(helper).values());
            helper.assertTrue(rounds.size() > 1, "needs two calibers");
            Item shell = BuiltInRegistries.ITEM.get(
                    ResourceLocation.fromNamespaceAndPath(Afterfall.MOD_ID, "field_magazine"));
            for (int i = 0; i < rounds.size(); i++) {
                var round = rounds.get(i);
                var other = rounds.get((i + 1) % rounds.size());
                var what = " " + TaczRounds.caliber(round).orElseThrow();
                int stack = round.getMaxStackSize(), full = Math.min(30, stack);
                var tray = new SimpleContainer(ItemStack.EMPTY, new ItemStack(shell), other.copyWithCount(1));
                var bench = TaczRounds.bench(tray, shell, round, 30);
                helper.assertTrue(bench.capacity() == full, "capacity" + what);
                helper.assertTrue(bench.fill(1) == 0 && tray.getItem(Armory.SUPPLY).getCount() == 1, "wrong caliber" + what);

                tray.setItem(Armory.SUPPLY, round.copyWithCount(stack));
                helper.assertTrue(bench.fill(stack) == full, "not filled" + what);
                var contents = tray.getItem(Armory.MAGAZINE)
                        .getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).copyOne();
                helper.assertTrue(ItemStack.matches(contents, round.copyWithCount(full))
                        && tray.getItem(Armory.SUPPLY).getCount() == stack - full, "rounds changed" + what);
            }
        } finally {
            flag.set(previous);
        }
        helper.succeed();
    }

    /** Only the server's report of a Survival shot counts, and only with both settings on. */
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void taczShotsFollowTheNoiseRules(GameTestHelper helper) {
        isolated(helper);
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var logistics = AfterfallConfig.ALPHA5_LOGISTICS;
        boolean previousOutbreak = outbreak.get(), previousLogistics = logistics.get();
        try {
            outbreak.set(true);
            logistics.set(true);
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            var shot = new GunFireEvent(player, ItemStack.EMPTY, LogicalSide.SERVER);
            helper.assertTrue(TaczHearing.source(shot).filter(player.position()::equals).isPresent(), "shot not heard");
            helper.assertTrue(TaczHearing.source(new GunFireEvent(player, ItemStack.EMPTY, LogicalSide.CLIENT)).isEmpty(),
                    "client shot counted too");
            helper.assertTrue(TaczHearing.source(new GunFireEvent(helper.makeMockPlayer(GameType.CREATIVE), ItemStack.EMPTY,
                    LogicalSide.SERVER)).isEmpty(), "creative shot heard");
            logistics.set(false);
            helper.assertTrue(TaczHearing.source(shot).isEmpty(), "heard with logistics off");
            logistics.set(true);
            outbreak.set(false);
            helper.assertTrue(TaczHearing.source(shot).isEmpty(), "heard with the outbreak off");
        } finally {
            outbreak.set(previousOutbreak);
            logistics.set(previousLogistics);
        }
        helper.succeed();
    }

    private static void isolated(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer, "isolated test only");
    }

    /** One round of each caliber, as TaCZ puts them into its creative tabs. */
    private static Map<ResourceLocation, ItemStack> rounds(GameTestHelper helper) {
        isolated(helper);
        var level = helper.getLevel();
        CreativeModeTabs.tryRebuildTabContents(level.enabledFeatures(), true, level.registryAccess());
        var found = new HashMap<ResourceLocation, ItemStack>();
        for (var tab : CreativeModeTabs.allTabs()) for (var stack : tab.getDisplayItems())
            TaczRounds.caliber(stack).ifPresent(caliber -> found.putIfAbsent(caliber, stack.copy()));
        return found;
    }
}
