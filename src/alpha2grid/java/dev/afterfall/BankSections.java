package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

/** Resolve a shared store once. Isolate member removal from controller removal. */
final class BankSections {
    private final GameTestHelper h;
    private final BlockPos base;
    private final BlockPos sink;
    private final int amount;
    private final boolean controller;
    private BlockPos removed;
    private BlockPos survivor;
    private IEnergyStorage cached;

    private BankSections(GameTestHelper helper, boolean removeController, int pass) {
        h = helper;
        controller = removeController;
        amount = controller ? 513 : 257;
        base = new BlockPos(264, 72, controller ? 8 : 24);
        sink = base.east(16);
        var level = h.getLevel();
        for (var pos : new BlockPos[]{base, base.above(), sink}) {
            level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
            level.getChunkAt(pos);
            if (pass == 1) {
                h.assertTrue(level.isEmptyBlock(pos), "Occupied");
                level.setBlockAndUpdate(pos, WaterRig.state("createaddition:modular_accumulator"));
            }
        }
    }

    private IEnergyStorage port(BlockPos pos) {
        return h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.NORTH);
    }

    private boolean controls(BlockPos pos) {
        return ((ModularAccumulatorBlockEntity) h.getLevel().getBlockEntity(pos)).isController();
    }

    private void pair() {
        var lower = port(base);
        var upper = port(base.above());
        LogUtils.getLogger().info("AF_SECTIONS controller={}/{} cap={}/{} same={}", controls(base), controls(base.above()),
                lower.getMaxEnergyStored(), upper.getMaxEnergyStored(), lower == upper);
        h.assertTrue(controls(base) != controls(base.above()) && lower.getMaxEnergyStored() == 4000000
                && upper.getMaxEnergyStored() == 4000000, "Expected two connected sections");
        removed = controls(base) == controller ? base : base.above();
        survivor = removed.equals(base) ? base.above() : base;
        cached = port(removed);
        h.assertTrue(cached.receiveEnergy(amount, false) == amount && lower.getEnergyStored() == amount
                && upper.getEnergyStored() == amount, "No shared balance");
    }

    private void dismantle() {
        var level = h.getLevel();
        var live = port(survivor);
        var output = port(sink);
        h.assertTrue(live.getEnergyStored() == amount && output.getEnergyStored() == 0
                && output.receiveEnergy(amount, true) == amount && live.extractEnergy(amount, true) == amount
                && live.extractEnergy(amount, false) == amount && output.receiveEnergy(amount, false) == amount
                && cached.getEnergyStored() == 0 && cached.extractEnergy(1, false) == 0, "Double counted");
        // No portable custody claim for the now empty member.
        h.assertTrue(level.removeBlock(removed, false) && port(removed) == null, "Section removal");
    }

    private void diagnose() {
        var live = port(survivor);
        var bank = (ModularAccumulatorBlockEntity) h.getLevel().getBlockEntity(survivor);
        LogUtils.getLogger().info("AF_SECTIONS removedController={} stock={} cached={} same={} ownerPort={} ownerRemoved={} preview={} cachedPreview={} sink={}",
                controller, live.getEnergyStored(), cached.getEnergyStored(), live == cached,
                live == bank.getEnergy(), bank.isRemoved(), live.receiveEnergy(93, true),
                cached.receiveEnergy(93, true), port(sink).getEnergyStored());
    }

    private void check(int pass) {
        if (pass == 2) {
            survivor = h.getLevel().isEmptyBlock(base) ? base.above() : base;
            removed = survivor.equals(base) ? base.above() : base;
        }
        var live = port(survivor);
        h.assertTrue(port(removed) == null && h.getLevel().isEmptyBlock(removed) && controls(survivor)
                && live.getMaxEnergyStored() == 2000000 && port(sink).getEnergyStored() == amount, "Bad split");
        if (pass == 1) {
            h.assertTrue(live.getEnergyStored() == 0, "Residual FE on survivor");
            h.assertTrue(live.receiveEnergy(93, false) == 93, "Survivor cannot receive");
            int preview = cached.extractEnergy(93, true);
            LogUtils.getLogger().info("AF_SECTIONS removedController={} cachedPreview={} sameAfter={}",
                    controller, preview, cached == live);
            // Never execute a detached request. A former member may have returned the surviving controller.
            h.assertTrue(port(removed) != cached && live.getEnergyStored() == 93, "Detached access");
        } else {
            h.assertTrue(live.getEnergyStored() == 93 && live.extractEnergy(1000, false) == 93
                    && port(sink).extractEnergy(1000, false) == amount
                    && live.extractEnergy(1, false) == 0 && port(sink).extractEnergy(1, false) == 0, "Repeat withdrawal");
        }
    }

    static void run(GameTestHelper h, int pass) {
        var a = new BankSections(h, true, pass);
        var b = new BankSections(h, false, pass);
        if (pass == 1) {
            h.runAtTickTime(60, () -> { a.pair(); b.pair(); });
            h.runAtTickTime(90, () -> { a.dismantle(); b.dismantle(); });
        }
        h.runAtTickTime(pass == 1 ? 160 : 60, () -> {
            if (pass == 1) { a.diagnose(); b.diagnose(); }
            a.check(pass);
            b.check(pass);
            var level = h.getLevel();
            for (long ticket : level.getForcedChunks().toLongArray())
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            level.getServer().saveEverything(true, true, true);
            LogUtils.getLogger().info("AF_GRID PASS {} sections evacuated=770 survivors=186 drawn={}", pass, pass == 2 ? 956 : 0);
            h.succeed();
        });
    }
}
