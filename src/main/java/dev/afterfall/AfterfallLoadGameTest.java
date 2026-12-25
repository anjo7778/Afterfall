package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class AfterfallLoadGameTest {
    private AfterfallLoadGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void modLoadsAtSaveVersionOne(GameTestHelper helper) {
        helper.assertTrue(ModList.get().isLoaded(Afterfall.MOD_ID), "afterfall was not loaded");
        helper.assertTrue(SaveVersion.CURRENT == 1, "save version is not 1");
        helper.succeed();
    }
}
