package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Keep a consumer-side cache alive across powered replacements sharing the barrel type. */
@GameTestHolder("afterfall_mixed_ports")
public final class MixedPortCheck {
    private static final class Line {
        final BlockPos pos;
        final BlockCapabilityCache<IEnergyStorage, Direction> cache;
        final List<IEnergyStorage> retired = new ArrayList<>();
        IEnergyStorage live;
        int changes;

        Line(GameTestHelper h, BlockPos pos) {
            this.pos = pos;
            cache = BlockCapabilityCache.create(Capabilities.EnergyStorage.BLOCK, h.getLevel(), pos,
                    Direction.NORTH, () -> true, () -> changes++);
        }

        void replace(GameTestHelper h, Block next, int credit) {
            var level = h.getLevel();
            int before = changes;
            if (live != null) {
                h.assertTrue(live.getEnergyStored() == credit, "Unexpected balance before swap");
                retired.add(live);
            }
            level.setBlockAndUpdate(pos, next.defaultBlockState());
            if (next == FridgeBlock.INSTANCE)
                next.setPlacedBy(level, pos, next.defaultBlockState(), null, new ItemStack(next));
            if (!retired.isEmpty())
                h.assertTrue(changes > before, "No FE cache invalidation on replacement");
            h.assertTrue(level.getBlockEntity(pos) instanceof BarrelBlockEntity store
                    && store.getType() == BlockEntityType.BARREL && store.getType().isValid(store.getBlockState())
                    && store.getBlockState().is(next), "Wrong shared block entity registration");
            live = null;
        }

        void connect(GameTestHelper h, Block expected, int credit) {
            var level = h.getLevel();
            live = cache.getCapability();
            for (var old : retired) {
                h.assertTrue(!old.canReceive() && !old.canExtract() && old.getEnergyStored() == 0
                        && old.receiveEnergy(1, true) == 0 && old.receiveEnergy(1, false) == 0
                        && old.extractEnergy(1, false) == 0, "Retired FE connection survived");
            }
            for (var side : Direction.values()) {
                var direct = level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, side);
                h.assertTrue((direct != null) == (side == Direction.NORTH && expected != Blocks.BARREL),
                        "Mixed provider side leak");
            }
            h.assertTrue(level.getCapability(Capabilities.EnergyStorage.BLOCK, pos, (Direction) null) == null,
                    "Mixed provider unsided leak");
            if (expected == Blocks.BARREL) {
                h.assertTrue(live == null, "Cache exposed ordinary barrel");
                return;
            }
            int capacity = expected == FridgeBlock.INSTANCE ? 10 : 2048;
            h.assertTrue(live != null && live.canReceive() && !live.canExtract()
                    && live.getMaxEnergyStored() == capacity && live.getEnergyStored() == 0,
                    "Wrong or inherited receiver");
            h.assertTrue(live.receiveEnergy(credit, true) == credit && live.getEnergyStored() == 0
                    && live.receiveEnergy(credit, false) == credit, "Wrong receipt");
            var store = (BarrelBlockEntity) level.getBlockEntity(pos);
            h.assertTrue(FridgeEnergy.read(store).equals(new FridgeEnergy.State(false, credit, 0)),
                    "Cached transfer did not reach replacement ledger");
            if (expected instanceof DoorController controller) {
                controller.mode.read(store);
                h.assertTrue(!store.getPersistentData().contains("afterfall:trial_fridge_v1"), "Fridge state leaked");
            } else {
                FridgeAging.sensor(store);
                h.assertTrue(!store.getPersistentData().contains("afterfall:room_heat_trial_v1")
                        && !store.getPersistentData().contains("afterfall:room_cool_trial_v1"), "Climate state leaked");
            }
        }
    }

    @GameTest(template = "empty", timeoutTicks = 35)
    @PrefixGameTestTemplate(false)
    public static void coexist(GameTestHelper h) {
        h.assertTrue(FridgeEnergy.HYDRO && !FridgeEnergy.LIVE && !"true".equals(System.getenv("AF_FOOD_FRIDGE")),
                "Expected block-specific providers only");
        Block[] devices = {FridgeBlock.INSTANCE, DoorController.heater, DoorController.cooler};
        var lines = new Line[3];
        for (int i = 0; i < lines.length; i++)
            lines[i] = new Line(h, h.absolutePos(new BlockPos(1 + 2 * i, 2, 1)));
        // Forward and reverse cycles cover every ordered pair. Include cached absence on reattach.
        int[] order = {0, 1, 0, -1, 0};
        for (int step = 0; step < order.length; step++) {
            int offset = order[step];
            int tick = 1 + step * 2;
            h.runAtTickTime(tick, () -> {
                for (int i = 0; i < lines.length; i++)
                    lines[i].replace(h, offset < 0 ? Blocks.BARREL : devices[(i + offset) % 3], i + 2);
            });
            h.runAtTickTime(tick + 1, () -> {
                for (int i = 0; i < lines.length; i++)
                    lines[i].connect(h, offset < 0 ? Blocks.BARREL : devices[(i + offset) % 3], i + 2);
            });
        }
        h.runAtTickTime(11, () -> {
            for (int i = 0; i < lines.length; i++)
                h.assertTrue(lines[i].changes >= 4 && lines[i].retired.size() == 3
                        && lines[i].live.getEnergyStored() == i + 2, "Final connection mismatch");
            LogUtils.getLogger().info("AF_MIXED devices=3 swaps=6 retired=9 barrels=3 reattached=3");
            h.succeed();
        });
    }
}
