package dev.afterfall;

import static dev.afterfall.GovernorSupply.Status.*;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("afterfall_governor")
public final class GovernorSupplyCheck {
    private static final BlockPos A = new BlockPos(1032, 72, 8);
    private static final BlockPos B = new BlockPos(2056, 72, 8);

    private static GovernorSupply.Binding down(BlockPos p) {
        return new GovernorSupply.Binding("east", p, Direction.DOWN);
    }

    private static GovernorSupply.Sample scan(GameTestHelper h, BlockPos first) {
        return GovernorSupply.scan(h.getLevel(), "east", List.of(down(first), down(B), down(B),
                new GovernorSupply.Binding("east", B, Direction.UP)));
    }

    private static void expect(GameTestHelper h, BlockPos first, int left, int right) {
        var sample = scan(h, first);
        h.assertTrue(sample.complete() && sample.stores().size() == 2
                && sample.stores().get(first).pureMb() == left && sample.stores().get(B).pureMb() == right
                && sample.observedMb() == left + right, "wrong independent stock " + left + "/" + right);
    }

    private static void place(GameTestHelper h, BlockPos pos, int amount) {
        var level = h.getLevel();
        h.assertTrue(level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState()), "fixture placement");
        var inlet = (ShelterInlet) level.getBlockEntity(pos);
        h.assertTrue(inlet.receiveEnergy(amount + 25, false) == amount + 25
                && inlet.importPure(amount) == amount, "fixture import");
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 1200)
    public static void observe(GameTestHelper h) {
        if ("true".equals(System.getenv("AF_NATIVE_OFFICE"))) {
            BlockActionCheck.run(h);
            return;
        }
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "disposable world only");
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        flag.set(true);
        String phase = System.getProperty("afterfall.waterCheck");
        if ("observeWrite".equals(phase)) {
            place(h, A, 375);
            place(h, B, 625);
            expect(h, A, 375, 625);
            var claims = List.of(down(A), down(B), new GovernorSupply.Binding("west", B, Direction.UP));
            for (String name : List.of("east", "west")) {
                var result = GovernorSupply.scan(level, name, claims);
                h.assertTrue(!result.complete() && result.stores().get(B).status() == UNKNOWN
                        && result.observedMb() == (name.equals("east") ? 375 : 0), "ownership conflict");
            }
            flag.set(false);
            var disabled = scan(h, A);
            h.assertTrue(!disabled.complete() && disabled.observedMb() == 0, "disabled stock");
            flag.set(true);
            var port = level.getCapability(Capabilities.FluidHandler.BLOCK, B, Direction.DOWN);
            h.assertTrue(port.drain(125, EXECUTE).getAmount() == 125, "external draw");
            expect(h, A, 375, 500);
            LogUtils.getLogger().info("AF_GOV PASS observeWrite independent=2 aliases=3 conflict=excluded mb=875");
            h.succeed();
            return;
        }
        h.assertTrue("observeRead".equals(phase), "wrong phase");
        level.getChunkAt(A);
        level.getChunkAt(B);
        expect(h, A, 375, 500);
        for (var pos : List.of(A, B))
            h.assertTrue(((ShelterInlet) level.getBlockEntity(pos)).getEnergyStored() == 25, "changed charge");
        var old = (ShelterInlet) level.getBlockEntity(B);
        var local = h.absolutePos(new BlockPos(1, 2, 1));
        place(h, local, 175);
        expect(h, local, 175, 500);
        var remote = new ChunkPos(B);
        int[] detached = {0};
        for (int t = 10; t <= 1100; t += 10) {
            int tick = t;
            h.runAtTickTime(tick, () -> {
                var chunks = level.getChunkSource();
                if (chunks.getChunkNow(remote.x, remote.z) != null || !old.isRemoved()) {
                    h.assertTrue(detached[0] == 0 && tick < 1100, "remote stayed loaded or woke");
                    return;
                }
                var partial = scan(h, local);
                h.assertTrue(!partial.complete() && partial.stores().get(B).status() == UNLOADED
                        && partial.observedMb() == 175 && chunks.getChunkNow(remote.x, remote.z) == null
                        && !level.getForcedChunks().contains(remote.toLong()), "unloaded observation");
                if (++detached[0] < 5) return;
                // Only the fixture explicitly reopens the remote chunk.
                level.getChunkAt(B);
                h.assertTrue(level.getBlockEntity(B) != old, "expected new owner");
                expect(h, local, 175, 500);
                level.setBlockAndUpdate(B, Blocks.AIR.defaultBlockState());
                var missing = scan(h, local);
                h.assertTrue(missing.stores().get(B).status() == UNKNOWN && missing.observedMb() == 175,
                        "removed inlet still counted");
                place(h, B, 0);
                expect(h, local, 175, 0);
                LogUtils.getLogger().info("AF_GOV PASS observeRead reopened=875 detached=5 local=175 restored=500 replacement=0");
                h.succeed();
            });
        }
    }
}
