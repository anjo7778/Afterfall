package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.mrh0.createaddition.blocks.connector.base.AbstractConnectorBlock;
import com.mrh0.createaddition.blocks.connector.base.ConnectorMode;
import com.mrh0.createaddition.energy.IWireNode;
import com.mrh0.createaddition.energy.WireType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Separate grid and backup routes into a finite clinic buffer. No temperature assumptions. */
@GameTestHolder(Afterfall.MOD_ID)
public final class ClinicPowerGameTest {
    private ClinicPowerGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 340)
    public static void clinicChangeover(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "isolated power trial only");
        var clinic = h.absolutePos(new BlockPos(1, 12, 1));
        var grid = clinic.west(5);
        var backup = clinic.east(5);
        var bank = WaterRig.state("createaddition:modular_accumulator");
        for (var p : new BlockPos[]{grid, clinic, backup}) level.setBlockAndUpdate(p, bank);
        var gridOut = grid.east();
        var gridIn = clinic.west();
        var backupOut = backup.west();
        var backupIn = clinic.east();
        connector(h, gridOut, Direction.WEST, ConnectorMode.Pull);
        connector(h, gridIn, Direction.EAST, ConnectorMode.Push);
        connector(h, backupOut, Direction.EAST, ConnectorMode.None);
        connector(h, backupIn, Direction.WEST, ConnectorMode.Push);
        h.runAtTickTime(20, () -> {
            check(h, clinic, 0, 0, 0);
            wire(h, gridOut, gridIn, true);
            wire(h, backupOut, backupIn, true);
            charge(h, grid, 120);
            charge(h, backup, 180);
        });
        h.runAtTickTime(80, () -> {
            check(h, clinic, 0, 120, 180);
            draw(h, clinic, 60);
            wire(h, gridOut, gridIn, false);
            mode(h, gridOut, ConnectorMode.None);
        });
        h.runAtTickTime(100, () -> {
            check(h, clinic, 0, 60, 180);
            mode(h, backupOut, ConnectorMode.Pull);
        });
        for (int t = 81; t < 240; t++) {
            h.runAtTickTime(t, () -> h.assertTrue(port(h, clinic).getEnergyStored() >= 60,
                    "clinic lost its one-cycle reserve"));
        }
        h.runAtTickTime(160, () -> {
            check(h, clinic, 0, 240, 0);
            draw(h, clinic, 180);
            mode(h, backupOut, ConnectorMode.None);
            charge(h, grid, 120);
            charge(h, backup, 90);
        });
        h.runAtTickTime(180, () -> {
            check(h, clinic, 120, 60, 90);
            wire(h, gridOut, gridIn, true);
            mode(h, gridOut, ConnectorMode.Pull);
        });
        h.runAtTickTime(240, () -> {
            check(h, clinic, 0, 180, 90);
            draw(h, clinic, 180);
        });
        h.runAtTickTime(300, () -> {
            check(h, clinic, 0, 0, 90);
            h.assertTrue(port(h, clinic).extractEnergy(1, false) == 0, "drew from standby");
            LogUtils.getLogger().info("AF_CLINIC_POWER PASS 510 FE supplied, 420 drawn, 90 standby");
            h.succeed();
        });
    }

    private static void connector(GameTestHelper h, BlockPos p, Direction direction, ConnectorMode mode) {
        var state = WaterRig.state("createaddition:connector").setValue(AbstractConnectorBlock.FACING, direction)
                .setValue(AbstractConnectorBlock.MODE, mode);
        h.getLevel().setBlockAndUpdate(p, state);
    }

    private static void mode(GameTestHelper h, BlockPos p, ConnectorMode mode) {
        var level = h.getLevel();
        level.setBlockAndUpdate(p, level.getBlockState(p).setValue(AbstractConnectorBlock.MODE, mode));
        h.assertTrue(level.getBlockState(p).getValue(AbstractConnectorBlock.MODE) == mode, "connector mode");
    }

    private static void wire(GameTestHelper h, BlockPos from, BlockPos to, boolean connect) {
        var level = h.getLevel();
        var a = IWireNode.getWireNode(level, from);
        var b = IWireNode.getWireNode(level, to);
        h.assertTrue(a != null && b != null, "missing wire endpoint");
        var result = connect ? IWireNode.connect(level, from, a.getAvailableNode(), to, b.getAvailableNode(), WireType.COPPER)
                : IWireNode.disconnect(level, from, to);
        h.assertTrue(a.hasConnectionTo(to) == connect && b.hasConnectionTo(from) == connect,
                "wrong topology after " + result);
    }

    private static IEnergyStorage port(GameTestHelper h, BlockPos p) {
        var energy = h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, p, Direction.NORTH);
        h.assertTrue(energy != null && energy.getMaxEnergyStored() > 0, "missing bank at " + p);
        return energy;
    }

    private static void charge(GameTestHelper h, BlockPos p, int amount) {
        var energy = port(h, p);
        h.assertTrue(energy.receiveEnergy(amount, true) == amount && energy.getEnergyStored() == 0
                && energy.receiveEnergy(amount, false) == amount && energy.getEnergyStored() == amount, "charge");
    }

    private static void draw(GameTestHelper h, BlockPos p, int amount) {
        var energy = port(h, p);
        int initial = energy.getEnergyStored();
        h.assertTrue(energy.extractEnergy(amount, true) == amount && energy.getEnergyStored() == initial
                && energy.extractEnergy(amount, false) == amount && energy.getEnergyStored() == initial - amount,
                "clinic draw " + amount);
    }

    private static void check(GameTestHelper h, BlockPos clinic, int primary, int local, int reserve) {
        int g = port(h, clinic.west(5)).getEnergyStored();
        int c = port(h, clinic).getEnergyStored();
        int b = port(h, clinic.east(5)).getEnergyStored();
        h.assertTrue(g == primary && c == local && b == reserve, "grid/clinic/backup FE " + g + "/" + c + "/" + b);
    }
}
