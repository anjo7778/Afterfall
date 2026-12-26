package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class SurvivalNeedsGameTest {
    private SurvivalNeedsGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void hydrationOnlyReportsKnownData(GameTestHelper helper) {
        var tag = new CompoundTag();
        helper.assertTrue(Hydration.parse(tag).isEmpty(), "reported missing data as dehydration");
        tag.putString("thirst", "10");
        helper.assertTrue(Hydration.parse(tag).isEmpty(), "accepted unknown format");
        for (int value : new int[] {-1, 21}) {
            tag.putInt("thirst", value);
            helper.assertTrue(Hydration.parse(tag).isEmpty(), "accepted out of range hydration");
        }
        for (int value : new int[] {0, 10, 20}) {
            tag.putInt("thirst", value);
            helper.assertTrue(Hydration.parse(tag).orElse(-1) == value, "lost valid hydration");
        }
        tag.putBoolean("enable", false);
        helper.assertTrue(Hydration.parse(tag).isEmpty(), "reported disabled hydration");
        helper.succeed();
    }

    @SuppressWarnings("removal")
    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void sprintCostFollowsVanillaRestStat(GameTestHelper helper) {
        helper.assertTrue(helper.getLevel().getServer() instanceof GameTestServer,
                "use the isolated GameTest server for this config test");
        // Create broadcasts train and conveyor state on login. A vanilla mock connection has
        // no negotiated NeoForge channels. This stat test needs a ServerPlayer, not a login.
        var player = ModList.get().isLoaded("create")
                ? new net.neoforged.neoforge.common.util.FakePlayer(helper.getLevel(),
                        new com.mojang.authlib.GameProfile(java.util.UUID.randomUUID(), "rest-test"))
                : helper.makeMockServerPlayerInLevel();
        var flag = AfterfallConfig.ALPHA1_OUTBREAK;
        var minutes = AfterfallConfig.FATIGUE_MINUTES;
        boolean previous = flag.get();
        int interval = minutes.get();
        try {
            player.setGameMode(GameType.SURVIVAL);
            // Vanilla's test player hardcodes isCreative() to true even after setGameMode.
            helper.assertTrue(player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                    && !player.getAbilities().invulnerable, "expected survival");
            var food = player.getFoodData();
            food.setFoodLevel(13);
            var report = SurvivalNeeds.report(player);
            if (!ModList.get().isLoaded("thirstwastaken2") && !ModList.get().isLoaded("thirst")) {
                helper.assertTrue(Hydration.read(player).isEmpty() && report.getSiblings().stream().noneMatch(part ->
                        part.getContents() instanceof TranslatableContents line && line.getKey().equals("message.afterfall.water")),
                        "water shown without a provider");
            }
            helper.assertTrue(report.getContents() instanceof TranslatableContents message
                    && message.getKey().equals("message.afterfall.food") && message.getArgs()[0].equals(13),
                    "incorrect personal food");
            var rest = Stats.CUSTOM.get(Stats.TIME_SINCE_REST);
            float initial = food.getExhaustionLevel();
            player.getStats().setValue(player, rest, 2400);
            player.setSprinting(true);
            flag.set(false);
            minutes.set(1);
            SurvivalNeeds.second(player);
            flag.set(true);
            minutes.set(0);
            SurvivalNeeds.second(player);
            minutes.set(1);
            player.setSprinting(false);
            SurvivalNeeds.second(player);
            player.setSprinting(true);
            player.getStats().setValue(player, rest, 2399);
            SurvivalNeeds.second(player);
            helper.assertTrue(food.getExhaustionLevel() == initial, "charged before eligible");

            player.getStats().setValue(player, rest, 2400);
            SurvivalNeeds.second(player);
            helper.assertTrue(food.getExhaustionLevel() == initial + 0.25F, "wrong exhausted sprint cost");
            player.getStats().setValue(player, rest, 0);
            SurvivalNeeds.second(player);
            player.setGameMode(GameType.CREATIVE);
            helper.assertTrue(player.gameMode.getGameModeForPlayer() == GameType.CREATIVE
                    && player.getAbilities().invulnerable, "expected creative");
            player.getStats().setValue(player, rest, 2400);
            player.setSprinting(true);
            SurvivalNeeds.second(player);
            helper.assertTrue(food.getExhaustionLevel() == initial + 0.25F, "charged after rest or in creative");
        } finally {
            flag.set(previous);
            minutes.set(interval);
            player.discard();
        }
        helper.succeed();
    }
}
