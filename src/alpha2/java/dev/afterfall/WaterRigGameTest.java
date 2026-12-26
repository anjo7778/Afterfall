package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class WaterRigGameTest {
    private WaterRigGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void pumpThroughSandFilter(GameTestHelper h) {
        var rig = new WaterRig(h.getLevel(), h.absolutePos(new BlockPos(1, 2, 1)));
        rig.install();
        for (int tick : new int[]{80, 160, 240, 400}) {
            h.runAtTickTime(tick, () -> {
                rig.check(tick);
                if (tick == 400) h.succeed();
            });
        }
    }
}
