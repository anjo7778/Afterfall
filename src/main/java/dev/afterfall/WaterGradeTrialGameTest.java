package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.thirstwastaken2.api.ThirstApi;
import com.thirstwastaken2.data.HealthRegen;
import com.thirstwastaken2.data.ThirstData;
import com.thirstwastaken2.data.ThirstManager;
import com.thirstwastaken2.effect.ThirstEffects;
import com.thirstwastaken2.effect.WaterSickness;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class WaterGradeTrialGameTest {
    private WaterGradeTrialGameTest() {}

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void dirtyWaterAndFirstAid(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated trial only");
        var preview = AfterfallConfig.ALPHA1_OUTBREAK;
        boolean previous = preview.get();
        try {
            preview.set(true);
            for (int grade = 0; grade <= 3; grade++) {
                var player = helper.makeMockPlayer(GameType.SURVIVAL);
                ThirstManager.set(player, ThirstData.full());
                // Force the provider's worst roll. This checks consequences, not probability.
                WaterSickness.drink(player, grade, Difficulty.NORMAL, () -> 0.0F);
                boolean dirty = grade < 2;
                helper.assertTrue(player.hasEffect(ThirstEffects.UPSET_STOMACH) == dirty
                        && player.hasEffect(MobEffects.POISON) == dirty
                        && HealthRegen.blocksFoodHeal(player) == dirty, "illness policy for grade " + grade);
                player.setHealth(10);
                var zombie = EntityType.ZOMBIE.create(level);
                Wounds.injure(player, player.damageSources().mobAttack(zombie), 3);
                helper.assertTrue(Wounds.remaining(player) > 0, "expected bleeding");
                var bandage = new ItemStack(Afterfall.BANDAGE.get());
                bandage.finishUsingItem(level, player);
                helper.assertTrue(bandage.isEmpty() && player.getHealth() == 12 && Wounds.remaining(player) == 0
                        && player.hasEffect(ThirstEffects.UPSET_STOMACH) == dirty
                        && player.hasEffect(MobEffects.POISON) == dirty, "first aid crossed effects at grade " + grade);
                LogUtils.getLogger().info("AF_WATER forced grade={} foodHealBlocked={} bandage=10->12 bleeding=0",
                        grade, dirty);
            }
        } finally {
            preview.set(previous);
        }
        helper.succeed();
    }

    @SuppressWarnings("removal")
    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void drinkEveryGradeAndReload(GameTestHelper helper) throws Exception {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "isolated trial only");
        var log = LogUtils.getLogger();
        var mods = ModList.get();
        helper.assertTrue(!mods.isLoaded("thirst"), "another hydration mod loaded");
        var mod = mods.getModContainerById("thirstwastaken2").orElseThrow().getModInfo();
        var path = mod.getOwningFile().getFile().getFilePath();
        var hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
        log.info("AF_WATER {} {} SHA-256 {} API {}", mod.getVersion(), path.getFileName(),
                HexFormat.of().formatHex(hash), ThirstApi.API_VERSION);
        helper.assertTrue(ThirstApi.API_VERSION >= 2 && ThirstApi.maxThirst() == 20, "incompatible report format");
        helper.assertTrue(ThirstApi.minPurity() == 0 && ThirstApi.maxPurity() == 3, "unexpected grade range");
        for (int grade = 0; grade <= 3; grade++) {
            var player = helper.makeMockPlayer(GameType.SURVIVAL);
            // Seed a known deficit in the test only. Gameplay must never write its own water state.
            ThirstManager.set(player, new ThirstData(8, 0, 0.0F, true));
            helper.assertTrue(Hydration.read(player).orElse(-1) == 8, "missing starting thirst");
            var water = ThirstApi.waterBottle(grade);
            helper.assertTrue(!ThirstApi.isSalt(water) && ThirstApi.purity(water) == grade, "wrong grade");
            player.setItemInHand(InteractionHand.MAIN_HAND, water);
            var left = water.finishUsingItem(level, player);
            player.setItemInHand(InteractionHand.MAIN_HAND, left);
            int amount = ThirstApi.thirst(player);
            int buffer = ThirstApi.quenched(player);
            var restored = helper.makeMockPlayer(GameType.SURVIVAL);
            restored.load(player.saveWithoutId(new CompoundTag()));
            log.info("AF_WATER grade={} before=8 after={} buffer={} reload={} remainder={}", grade,
                    amount, buffer, Hydration.read(restored).orElse(-1), left);
            helper.assertTrue(left.is(Items.GLASS_BOTTLE) && left.getCount() == 1, "wrong bottle remainder");
            helper.assertTrue(amount > 8 && amount <= 20 && Hydration.read(player).orElse(-1) == amount,
                    "failed drink or mismatched report at grade " + grade);
            helper.assertTrue(Hydration.read(restored).orElse(-1) == amount && ThirstApi.quenched(restored) == buffer,
                    "hydration changed on reload");
            ThirstManager.set(restored, new ThirstData(amount, buffer, 0.0F, false));
            helper.assertTrue(Hydration.read(restored).isEmpty(), "reported disabled thirst");
        }
        var serverPlayer = helper.makeMockServerPlayerInLevel();
        try {
            serverPlayer.setGameMode(GameType.SURVIVAL);
            for (int value : new int[] {0, 14, 20}) {
                ThirstManager.set(serverPlayer, new ThirstData(value, 0, 0.0F, true));
                var report = SurvivalNeeds.report(serverPlayer);
                var waterLines = report.getSiblings().stream().map(part -> part.getContents())
                        .filter(part -> part instanceof TranslatableContents line
                                && line.getKey().equals("message.afterfall.water"))
                        .map(TranslatableContents.class::cast).toList();
                helper.assertTrue(waterLines.size() == 1 && waterLines.getFirst().getArgs()[0].equals(value)
                        && ThirstApi.thirst(serverPlayer) == value, "expected one read-only water value");
            }
            ThirstManager.set(serverPlayer, new ThirstData(14, 0, 0.0F, false));
            helper.assertTrue(SurvivalNeeds.report(serverPlayer).getSiblings().stream().noneMatch(part ->
                    part.getContents() instanceof TranslatableContents line && line.getKey().equals("message.afterfall.water")),
                    "water shown while disabled");
            log.info("AF_WATER status=0,14,20 disabled=omitted");
        } finally {
            serverPlayer.discard();
        }
        helper.succeed();
    }
}
