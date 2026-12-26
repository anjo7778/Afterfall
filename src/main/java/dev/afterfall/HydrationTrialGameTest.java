package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.GameType;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.util.INBTSerializable;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

@GameTestHolder(Afterfall.MOD_ID)
public final class HydrationTrialGameTest {
    private HydrationTrialGameTest() {}

    @SuppressWarnings("unchecked")
    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void drinkAndRestore(GameTestHelper helper) throws Exception {
        var profile = System.getProperty("afterfall.thirstTrial");
        var mod = ModList.get().getModContainerById("thirst").orElseThrow().getModInfo();
        var path = mod.getOwningFile().getFile().getFilePath();
        var hash = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path));
        LogUtils.getLogger().info("AF_THIRST {} {} {} SHA-256 {}", profile, mod.getVersion(),
                path.getFileName(), HexFormat.of().formatHex(hash));
        var registry = NeoForgeRegistries.ATTACHMENT_TYPES;
        var key = ResourceLocation.fromNamespaceAndPath("thirst", "player_thirst");
        LogUtils.getLogger().info("AF_THIRST available attachments {}", registry.keySet());
        var type = registry.get(key);
        helper.assertTrue(type != null, "missing player_thirst attachment");
        var level = helper.getLevel();
        var provider = level.registryAccess();
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        var data = (INBTSerializable<CompoundTag>) player.getData(type);
        var initial = data.serializeNBT(provider);
        LogUtils.getLogger().info("AF_THIRST initial {}", initial);
        helper.assertTrue(initial.contains("thirst"), "unknown hydration format");
        initial.putInt("thirst", 8);
        initial.putInt("quenched", 0);
        data.deserializeNBT(provider, initial);
        helper.assertTrue(Hydration.read(player).orElse(-1) == 8, "initial Afterfall hydration mismatch");
        var bottle = PotionContents.createItemStack(Items.POTION, Potions.WATER);
        var result = bottle.finishUsingItem(level, player);
        var hydrated = data.serializeNBT(provider);
        LogUtils.getLogger().info("AF_THIRST water {} remainder {}", hydrated, result);
        int value = hydrated.getInt("thirst");
        helper.assertTrue(value > 8 && value <= 20, "water failed to replenish hydration");
        helper.assertTrue(Hydration.read(player).orElse(-1) == value, "Afterfall did not report the new amount");
        helper.assertTrue(result.is(Items.GLASS_BOTTLE), "missing glass bottle");
        CompoundTag save = player.saveWithoutId(new CompoundTag());
        var restored = helper.makeMockPlayer(GameType.SURVIVAL);
        restored.load(save);
        var reloaded = ((INBTSerializable<CompoundTag>) restored.getData(type)).serializeNBT(provider);
        LogUtils.getLogger().info("AF_THIRST reload {}", reloaded);
        helper.assertTrue(hydrated.equals(reloaded), "attachment changed after loading player data");
        var displayed = Hydration.read(restored);
        helper.assertTrue(displayed.orElse(-1) == value, "Afterfall lost hydration on load");
        helper.assertTrue(hydrated.equals(data.serializeNBT(provider)), "Afterfall changed the original data");
        LogUtils.getLogger().info("AF_THIRST Afterfall {} -> {} -> {}", 8, value, displayed.getAsInt());
        helper.succeed();
    }
}
