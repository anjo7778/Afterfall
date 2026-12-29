package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.mrh0.createaddition.blocks.connector.base.AbstractConnectorBlock;
import com.mrh0.createaddition.blocks.connector.base.ConnectorMode;
import com.mrh0.createaddition.energy.IWireNode;
import com.mrh0.createaddition.energy.WireType;
import com.mrh0.createaddition.energy.network.WireGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.FridgeGameCheck.A;
import static dev.afterfall.FridgeGameCheck.B;

/** Two independent hydro circuits. Only shafts change during delivery. No direct FE transfers. */
@GameTestHolder("afterfall_hydrofood")
public final class HydroFood {
    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 540)
    public static void wiredFood(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "Disposable GameTest only");
        new HydroFood(h).run(System.getProperty("afterfall.foodBoot"));
    }

    private final GameTestHelper h;
    final FridgeGameCheck food;
    private final BlockPos[] stores = {A, B};

    private HydroFood(GameTestHelper helper) {
        h = helper;
        food = new FridgeGameCheck(h);
    }

    private static BlockState state(String id) {
        var block = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id));
        if (block == Blocks.AIR) throw new IllegalStateException(id);
        return block.defaultBlockState();
    }

    static BlockPos gen(BlockPos p) { return p.north().west(5); }

    void install(BlockPos p) {
        var level = h.getLevel();
        var g = gen(p);
        for (var site : new BlockPos[]{p, p.north(), g, g.east(), g.south()})
            h.assertTrue(level.isEmptyBlock(site), "Dirty hydro fixture");
        rotor(g);
        level.setBlockAndUpdate(p, Blocks.BARREL.defaultBlockState());
        FridgeEnergy.install(food.store(p), false);
        var connector = state("createaddition:connector");
        level.setBlockAndUpdate(g.east(), connector.setValue(AbstractConnectorBlock.FACING, Direction.WEST)
                .setValue(AbstractConnectorBlock.MODE, ConnectorMode.Pull));
        level.setBlockAndUpdate(p.north(), connector.setValue(AbstractConnectorBlock.FACING, Direction.SOUTH)
                .setValue(AbstractConnectorBlock.MODE, ConnectorMode.Push));
    }

    void rotor(BlockPos g) {
        var level = h.getLevel();
        // Same three-wheel trough and rotor orientation as the hydro restart control.
        var wheel = state("create:water_wheel").setValue(BlockStateProperties.FACING, Direction.SOUTH);
        var wall = Blocks.GLASS.defaultBlockState();
        for (int z = 1; z <= 5; z++) {
            for (int x = -2; x <= 2; x++) {
                var cell = g.offset(x, 1, z);
                if (z == 1 || z == 5 || Math.abs(x) == 2) level.setBlockAndUpdate(cell, wall);
                else level.setBlockAndUpdate(cell.below(), x == 0 ? wheel : wall);
            }
        }
        for (int z = 2; z <= 4; z++) level.setBlockAndUpdate(g.offset(-1, 1, z), Blocks.WATER.defaultBlockState());
        level.setBlockAndUpdate(g, state("createaddition:alternator")
                .setValue(BlockStateProperties.FACING, Direction.SOUTH));
    }

    void wire(BlockPos p, boolean create) {
        var level = h.getLevel();
        var out = gen(p).east();
        var in = p.north();
        var a = IWireNode.getWireNode(level, out);
        var b = IWireNode.getWireNode(level, in);
        h.assertTrue(a != null && b != null, "Missing copper endpoint");
        if (create) IWireNode.connect(level, out, a.getAvailableNode(), in, b.getAvailableNode(), WireType.COPPER);
        h.assertTrue(a.hasConnectionTo(in) && b.hasConnectionTo(out), "Broken copper route");
    }

    void shaft(BlockPos p, boolean on) {
        var at = gen(p).south();
        var level = h.getLevel();
        h.assertTrue(level.isEmptyBlock(at) == on, "Unexpected shaft state");
        if (on) level.setBlockAndUpdate(at, state("create:shaft").setValue(BlockStateProperties.AXIS, Direction.Axis.Z));
        else level.removeBlock(at, false);
    }

    // Count each network buffer record once, separately from generator and receiver.
    record Reading(int rotor, int wire) {}

    Reading measure(BlockPos p) {
        var level = h.getLevel();
        wire(p, false);
        var g = gen(p);
        var source = level.getCapability(Capabilities.EnergyStorage.BLOCK, g, Direction.EAST);
        var data = WireGraph.get(level).save(new CompoundTag(), level.registryAccess());
        h.assertTrue(source != null && data.contains("Buffers", 9), "Missing FE evidence");
        var buffers = data.getList("Buffers", 10);
        int wire = 0;
        for (int i = 0; i < buffers.size(); i++) {
            var row = buffers.getCompound(i);
            var pos = BlockPos.of(row.getLong("Pos"));
            h.assertTrue(row.contains("In", 3) && row.contains("Out", 3)
                    && row.getInt("In") >= 0 && row.getInt("Out") >= 0, "Invalid wire counters");
            if (pos.equals(g.east()) || pos.equals(p.north()))
                wire = Math.addExact(wire, Math.addExact(row.getInt("In"), row.getInt("Out")));
            else {
                var other = p.equals(A) ? B : A;
                h.assertTrue(pos.equals(gen(other).east()) || pos.equals(other.north()), "Unattributed FE");
            }
        }
        return new Reading(source.getEnergyStored(), wire);
    }

    void audit(BlockPos p, int generated, int consumed) {
        var reading = measure(p);
        int wire = reading.wire();
        var sink = FridgeEnergy.read(food.store(p));
        LogUtils.getLogger().info("AF_HYDRO_FOOD {} expected={} rotor={} wire={} sink={}",
                p.equals(A) ? "A" : "B", generated, reading.rotor(), wire, sink);
        h.assertTrue(h.getLevel().isEmptyBlock(gen(p).south()) && reading.rotor() == 0 && wire == 0
                && !sink.source() && sink.spent() == consumed && sink.charge() == generated - consumed,
                "Unsettled or unbalanced hydro circuit " + p);
    }

    void sample(boolean restored) {
        for (var p : stores) {
            var store = food.store(p);
            var before = FridgeEnergy.read(store);
            int debit = before.charge() >= 10 ? 10 : 0;
            if (restored || p.equals(B)) h.assertTrue(debit == 10, "Unexpected loss of cooling");
            FridgeAging.sample(store);
            var reading = FridgeAging.sensor(store);
            var stack = store.getItem(0).copy();
            FridgeAging.sample(store);
            var after = FridgeEnergy.read(store);
            h.assertTrue(after.charge() == before.charge() - debit && after.spent() == before.spent() + debit
                    && reading.equals(FridgeAging.sensor(store)) && ItemStack.matches(stack, store.getItem(0)),
                    "Compressor debit or replay failure");
        }
    }

    private void outage() {
        audit(A, 330, 330);
        audit(B, 1100, 800);
        food.cabinets(80, food.start + 80);
        food.check(A, 0, 4, 32, 48);
        food.check(B, 0, 3, 80, 0);
        food.emptyFrom(1);
    }

    private void recovered() {
        audit(A, 979, 930);
        audit(B, 1749, 1400);
        food.cabinets(20, food.start + 140 + food.gap);
        food.check(A, 0, 3, 73, 67);
        food.check(B, 0, 3, 140, 0);
        food.check(B, 1, 1, 73, 67);
        food.emptyFrom(2);
        var probe = food.port(B).extractItem(1, 1, true);
        h.assertTrue(ItemStack.matches(probe, food.port(B).insertItem(0, probe, true))
                && food.port(A).insertItem(0, probe, true).isEmpty(), "History mismatch on merge preview");
    }

    private void run(String phase) {
        String climate = System.getenv("AF_ROOM_CLIMATE");
        if (climate != null && climate.startsWith("SHARED_")) {
            new SharedRoomCheck(h, this, climate).run(phase);
            return;
        }
        if ("BOUNDS".equals(climate)) {
            new RoomBounds(h, this).run(phase);
            return;
        }
        if (climate != null) {
            new RoomCheck(h, this, RoomClimate.valueOf(climate)).run(phase);
            return;
        }
        if (FridgeEnergy.LIVE) {
            new LiveHydro(h, this, phase).run();
            return;
        }
        var level = h.getLevel();
        for (var p : stores) {
            level.setChunkForced(p.getX() >> 4, p.getZ() >> 4, true);
            level.getChunkAt(p);
            if (phase.equals("outage")) install(p);
        }
        if (phase.equals("outage")) {
            h.runAtTickTime(20, () -> { for (var p : stores) wire(p, true); });
            h.runAtTickTime(80, () -> {
                for (var p : stores) {
                    audit(p, 0, 0);
                    shaft(p, true);
                }
            });
            // One startup tick, then 11 FE per tick. A gets a short second pulse during the deficit.
            h.runAtTickTime(101, () -> shaft(A, false));
            h.runAtTickTime(120, () -> {
                audit(A, 220, 0);
                food.start = level.getGameTime();
                for (var p : stores) new FridgeAging.Sensor(food.start, 20).save(food.store(p));
                var lot = new ItemStack(Items.BEEF, 7);
                CustomData.update(DataComponents.CUSTOM_DATA, lot, tag -> tag.putString("other", "retained"));
                FridgeAging.enroll(lot, 40, food.start);
                food.store(A).setItem(0, lot);
            });
            for (int i = 1; i <= 80; i++) {
                int tick = i;
                h.runAtTickTime(120 + i, () -> {
                    sample(false);
                    if (tick == 10) {
                        food.move(3, 0);
                        food.check(A, 0, 4, 10, 0);
                        food.check(B, 0, 3, 10, 0);
                    }
                    if (tick == 46) {
                        audit(A, 220, 220);
                        food.check(A, 0, 4, 32, 14);
                        shaft(A, true);
                    }
                    if (tick == 57) {
                        var spent = FridgeEnergy.read(food.store(A)).spent();
                        h.assertTrue(spent > 220 && spent < 330, "No intermittent delivery");
                        LogUtils.getLogger().info("AF_HYDRO_FOOD brownout spent={} temp={}", spent,
                                FridgeAging.sensor(food.store(A)).temperature());
                        shaft(A, false);
                    }
                    if (tick == 61) shaft(B, false);
                    if (tick == 80) outage();
                });
            }
            h.runAtTickTime(215, () -> { outage(); finish(phase); });
            return;
        }
        var prior = FridgeAging.read(food.store(A).getItem(0)).history();
        food.start = prior.startTick();
        if (phase.equals("return")) {
            long delay = Math.max(80, prior.throughTick() + 5 - level.getGameTime());
            h.assertTrue(delay < 420, "Excessive clock rollback");
            h.runAtTickTime(delay, () -> {
                outage();
                for (var p : stores) shaft(p, true);
            });
            h.runAtTickTime(delay + 15, () -> {
                food.gap = level.getGameTime() - prior.throughTick();
                h.assertTrue(food.gap >= 19 && FridgeAging.read(food.store(A).getItem(0)).history().equals(prior),
                        "Gap or pre-cooling reset");
            });
            for (int i = 1; i <= 60; i++) {
                int tick = i;
                h.runAtTickTime(delay + 15 + i, () -> {
                    sample(true);
                    if (tick == 19) food.check(A, 0, 4, 32, 67);
                    if (tick == 20) {
                        food.move(1, 1);
                        food.check(B, 1, 1, 33, 67);
                    }
                    if (tick == 45) for (var p : stores) shaft(p, false);
                });
            }
            h.runAtTickTime(delay + 100, () -> { recovered(); finish(phase); });
        } else if (phase.equals("verify")) {
            food.gap = prior.throughTick() - food.start - 140;
            h.assertTrue(food.gap >= 19, "Restart erased gap");
            h.runAtTickTime(40, this::recovered);
            h.runAtTickTime(140, () -> { recovered(); finish(phase); });
        } else throw new IllegalArgumentException(phase);
    }

    private void finish(String phase) {
        var level = h.getLevel();
        for (var p : stores) level.setChunkForced(p.getX() >> 4, p.getZ() >> 4, false);
        level.getServer().saveEverything(true, true, true);
        LogUtils.getLogger().info("AF_FOOD PASS {} hydro stock=7 drops=0 gap={} A={} B={}", phase, food.gap,
                FridgeAging.read(food.store(A).getItem(0)).age(), FridgeAging.read(food.store(B).getItem(0)).age());
        h.succeed();
    }
}
