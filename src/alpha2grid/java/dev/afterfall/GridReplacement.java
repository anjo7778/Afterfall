package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import com.mrh0.createaddition.blocks.connector.base.AbstractConnectorBlock;
import com.mrh0.createaddition.blocks.connector.base.ConnectorMode;
import com.mrh0.createaddition.energy.IWireNode;
import com.mrh0.createaddition.energy.WireType;
import com.mrh0.createaddition.energy.network.WireGraph;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.fluids.FluidStack;

/** Replace an empty inlet and the receiving connector, then reconnect the finite source. */
final class GridReplacement {
    private static final BlockPos BANK = new BlockPos(269, 72, 8);
    private static final BlockPos MACHINE = BANK.east(5);
    private static final BlockPos OUT = BANK.east();
    private static final BlockPos IN = MACHINE.west();
    private final GameTestHelper h;
    private final boolean disconnectedBoot = DisconnectedRoute.ENABLED;

    GridReplacement(GameTestHelper helper) { h = helper; }

    void run(int pass) {
        var level = h.getLevel();
        var flag = AfterfallConfig.ALPHA2_UTILITIES;
        boolean previous = flag.get();
        flag.set(true);
        for (var pos : new BlockPos[]{BANK, MACHINE}) {
            level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
            level.getChunkAt(pos);
        }
        if (pass == 1) {
            for (var pos : new BlockPos[]{BANK, OUT, IN, MACHINE})
                h.assertTrue(level.isEmptyBlock(pos), "Dirty site");
            level.setBlockAndUpdate(BANK, WaterRig.state("createaddition:modular_accumulator"));
            level.setBlockAndUpdate(MACHINE, ShelterInlet.BLOCK.get().defaultBlockState());
            connector(OUT, Direction.WEST, ConnectorMode.Pull);
            connector(IN, Direction.EAST, ConnectorMode.Push);
            h.runAtTickTime(20, () -> {
                wire(true);
                charge(120);
            });
            h.runAtTickTime(90, () -> {
                check(0, 120, 0);
                spend(120);
                check(0, 0, 0);
                wire(false);
                var stale = port(MACHINE);
                var old = level.getBlockEntity(IN);
                level.removeBlock(IN, false);
                level.removeBlock(MACHINE, false);
                level.setBlockAndUpdate(MACHINE, ShelterInlet.BLOCK.get().defaultBlockState());
                connector(IN, Direction.EAST, ConnectorMode.Push);
                h.assertTrue(old.isRemoved() && old != level.getBlockEntity(IN) && stale != port(MACHINE)
                        && stale.receiveEnergy(37, true) == 0 && stale.receiveEnergy(37, false) == 0
                        && stale.getEnergyStored() == 0, "Removed machine accepted charge");
                check(0, 0, 0);
                charge(180);
            });
            h.runAtTickTime(130, () -> {
                int buffered = network();
                h.assertTrue(buffered >= 0 && buffered <= 180, "Unaccounted standby power");
                check(180 - buffered, 0, 0, buffered);
                if (disconnectedBoot) disconnected();
                else wire(true);
            });
        } else if (disconnectedBoot) {
            h.runAtTickTime(20, this::disconnected);
            h.runAtTickTime(60, () -> {
                disconnected();
                wire(true);
            });
            h.runAtTickTime(150, () -> {
                check(0, 180, 0);
                spend(180);
                check(0, 0, 0);
            });
        } else {
            h.runAtTickTime(20, () -> {
                check(0, 180, 0);
                var node = IWireNode.getWireNode(level, OUT);
                h.assertTrue(node != null && node.hasConnectionTo(IN), "Wire lost on restart");
                spend(180);
                check(0, 0, 0);
                charge(60);
            });
        }
        if (disconnectedBoot) {
            h.runAtTickTime(180, () -> {
                if (pass == 1) disconnected();
                else check(0, 0, 0);
            });
            h.runAtTickTime(195, () -> {
                if (pass == 1) disconnected();
                else check(0, 0, 0);
                var audit = (AuditAccumulatorStorage) port(BANK);
                DisconnectedRoute.ledger(h, audit, pass);
                flag.set(previous);
                for (long ticket : level.getForcedChunks().toLongArray())
                    level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
                level.getServer().saveEverything(true, true, true);
                LogUtils.getLogger().info("AF_GRID PASS {} disconnected credit={} debit={} remaining={}", pass,
                        audit.creditedFe, audit.notifiedFe, pass == 1 ? 180 : 0);
                h.succeed();
            });
            return;
        }
        h.runAtTickTime(180, () -> check(0, pass == 1 ? 180 : 60, 0));
        h.runAtTickTime(195, () -> {
            check(0, pass == 1 ? 180 : 60, 0);
            var audit = (AuditAccumulatorStorage) port(BANK);
            int supplied = pass == 1 ? 300 : 60;
            h.assertTrue(audit.notifiedFe == supplied && audit.creditedFe == supplied,
                    "Bank credit/debit " + audit.creditedFe + "/" + audit.notifiedFe);
            flag.set(previous);
            for (long ticket : level.getForcedChunks().toLongArray())
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            level.getServer().saveEverything(true, true, true);
            LogUtils.getLogger().info("AF_GRID PASS {} replacement supplied={} remaining={}", pass, supplied,
                    pass == 1 ? 180 : 60);
            h.succeed();
        });
    }

    private void disconnected() {
        var level = h.getLevel();
        var a = IWireNode.getWireNode(level, OUT);
        var b = IWireNode.getWireNode(level, IN);
        h.assertTrue(a != null && b != null && !a.hasConnectionTo(IN) && !b.hasConnectionTo(OUT),
                "Unexpected wire while disconnected");
        check(160, 0, 0, 20);
    }

    private void connector(BlockPos pos, Direction facing, ConnectorMode mode) {
        h.getLevel().setBlockAndUpdate(pos, WaterRig.state("createaddition:connector")
                .setValue(AbstractConnectorBlock.FACING, facing).setValue(AbstractConnectorBlock.MODE, mode));
    }

    private void wire(boolean connect) {
        var level = h.getLevel();
        var a = IWireNode.getWireNode(level, OUT);
        var b = IWireNode.getWireNode(level, IN);
        if (connect) IWireNode.connect(level, OUT, a.getAvailableNode(), IN, b.getAvailableNode(), WireType.COPPER);
        else IWireNode.disconnect(level, OUT, IN);
        h.assertTrue(a.hasConnectionTo(IN) == connect && b.hasConnectionTo(OUT) == connect, "Wire topology");
    }

    private IEnergyStorage port(BlockPos pos) {
        var cap = h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.NORTH);
        h.assertTrue(cap != null, "Missing power port");
        return cap;
    }

    private void charge(int amount) {
        var bank = port(BANK);
        h.assertTrue(bank.receiveEnergy(amount, true) == amount && bank.getEnergyStored() == 0
                && bank.receiveEnergy(amount, false) == amount, "Unexpected source credit");
    }

    private void spend(int amount) {
        var inlet = (ShelterInlet) port(MACHINE);
        var water = h.getLevel().getCapability(Capabilities.FluidHandler.BLOCK, MACHINE, Direction.DOWN);
        h.assertTrue(inlet.importPure(amount) == amount && inlet.importPure(1) == 0
                && FluidStack.matches(water.drain(amount, EXECUTE), ShelterInlet.pure(amount))
                && water.drain(1, EXECUTE).isEmpty(), "Unavailable dose or duplicated draw");
    }

    private int network() {
        // Each isolated wire network has one buffer record. Do not add both connectors' displayed energy.
        var level = h.getLevel();
        var data = WireGraph.get(level).save(new CompoundTag(), level.registryAccess());
        h.assertTrue(data.contains("Buffers", 9), "No wire snapshot");
        var records = data.getList("Buffers", 10);
        int total = 0;
        for (int i = 0; i < records.size(); i++) {
            var row = records.getCompound(i);
            var at = BlockPos.of(row.getLong("Pos"));
            int input = row.getInt("In");
            int output = row.getInt("Out");
            h.assertTrue((at.equals(OUT) || at.equals(IN)) && row.contains("In", 3) && row.contains("Out", 3)
                    && input >= 0 && output >= 0, "Unattributed wire storage");
            total = Math.addExact(total, Math.addExact(input, output));
        }
        return total;
    }

    private void check(int source, int sink, int water) {
        check(source, sink, water, 0);
    }

    private void check(int source, int sink, int water, int buffered) {
        var inlet = (ShelterInlet) port(MACHINE);
        int bank = port(BANK).getEnergyStored();
        int stored = inlet.getEnergyStored();
        int mb = inlet.saveWithFullMetadata(h.getLevel().registryAccess()).getInt("PureMb");
        int wire = network();
        LogUtils.getLogger().info("AF_ROUTE bank={} wire={} inlet={} water={}", bank, wire, stored, mb);
        h.assertTrue(bank == source && wire == buffered && stored == sink && mb == water,
                "Actual source/sink/water " + bank + "/" + stored + "/" + mb);
    }
}
