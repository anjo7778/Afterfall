package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

final class FridgeGameCheck {
    private static final BlockPos A = new BlockPos(264, 72, 8);
    private static final BlockPos B = A.east(3);
    private final GameTestHelper h;
    private long start;
    private long gap;

    FridgeGameCheck(GameTestHelper helper) { h = helper; }

    private BarrelBlockEntity store(BlockPos pos) {
        return (BarrelBlockEntity) h.getLevel().getBlockEntity(pos);
    }

    private IItemHandler port(BlockPos pos) {
        return h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
    }

    void run(String phase) {
        var level = h.getLevel();
        level.setChunkForced(A.getX() >> 4, A.getZ() >> 4, true);
        level.getChunkAt(A);
        if (phase.equals("outage")) {
            for (var pos : new BlockPos[]{A, B}) {
                h.assertTrue(level.isEmptyBlock(pos) && level.isEmptyBlock(pos.north()), "Dirty site");
                level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(pos.north(), Blocks.BARREL.defaultBlockState());
                FridgeEnergy.install(store(pos), false);
                FridgeEnergy.install(store(pos.north()), true);
            }
            h.runAtTickTime(10, () -> {
                start = level.getGameTime();
                for (var pos : new BlockPos[]{A, B}) new FridgeAging.Sensor(start, 20).save(store(pos));
                var food = new ItemStack(Items.BEEF, 7);
                net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA, food,
                        tag -> tag.putString("other", "retained"));
                FridgeAging.enroll(food, 40, start);
                store(A).setItem(0, food);
            });
            for (int i = 1; i <= 80; i++) {
                int tick = i;
                h.runAtTickTime(10 + i, () -> {
                    sample(tick <= 20 ? 10 : tick <= 39 ? 2 : 0);
                    int delivered = tick <= 20 ? tick * 10 : 200 + 2 * (Math.min(tick, 39) - 20);
                    balance(A, delivered - delivered % 10, delivered % 10);
                    balance(B, tick * 10, 0);
                    if (tick == 20) {
                        move(3, 0);
                        check(A, 0, 4, 20, 0);
                        check(B, 0, 3, 20, 0);
                    }
                    if (tick == 36) check(A, 0, 4, 36, 0);
                    if (tick == 39) {
                        check(A, 0, 4, 36, 3);
                        check(B, 0, 3, 39, 0);
                        h.assertTrue(FridgeAging.sensor(store(A)).temperature() == 46, "Brownout temperature");
                        LogUtils.getLogger().info("AF_FE brownout A=230+8 B=390+0 tempA=46");
                    }
                    if (tick == 80) {
                        outage();
                        finish(phase);
                    }
                });
            }
            return;
        }

        var prior = FridgeAging.read(store(A).getItem(0)).history();
        start = prior.startTick();
        if (phase.equals("return")) {
            outage();
            long delay = Math.max(10, prior.throughTick() + 20 - level.getGameTime());
            h.assertTrue(delay < 220, "Clock too far behind");
            h.runAtTickTime(delay, () -> {
                outage();
                gap = level.getGameTime() - prior.throughTick();
                h.assertTrue(gap >= 19, "Missing restart gap");
                balance(A, 230, 8);
                h.assertTrue(FridgeAging.read(store(A).getItem(0)).history().equals(prior), "Reset at power on");
            });
            for (int i = 1; i <= 60; i++) {
                int tick = i;
                h.runAtTickTime(delay + i, () -> {
                    sample(10);
                    balance(A, 230 + tick * 10, 0);
                    balance(B, 800 + tick * 10, 0);
                    if (tick == 19) {
                        check(A, 0, 4, 36, 63);
                        check(B, 0, 3, 99, 0);
                    }
                    if (tick == 20) {
                        check(A, 0, 4, 37, 63);
                        move(1, 1);
                        check(B, 1, 1, 37, 63);
                    }
                    if (tick == 60) {
                        restored();
                        finish(phase);
                    }
                });
            }
        } else if (phase.equals("verify")) {
            gap = prior.throughTick() - start - 140;
            h.assertTrue(gap >= 19, "Lost gap");
            restored();
            h.runAtTickTime(20, () -> {
                restored();
                finish(phase);
            });
        } else throw new IllegalArgumentException(phase);
    }

    // Synthetic cable limit. Resolve both sided capabilities anew after every reload.
    private void supply(BlockPos pos, int limit) {
        var level = h.getLevel();
        var energy = Capabilities.EnergyStorage.BLOCK;
        var source = level.getCapability(energy, pos.north(), Direction.SOUTH);
        var input = level.getCapability(energy, pos, Direction.NORTH);
        h.assertTrue(source != null && input != null && source.canExtract() && !source.canReceive()
                && input.canReceive() && !input.canExtract()
                && level.getCapability(energy, pos, Direction.DOWN) == null, "Wrong FE ports");
        int before = source.getEnergyStored();
        int held = input.getEnergyStored();
        int offered = source.extractEnergy(limit, true);
        int accepted = input.receiveEnergy(offered, true);
        h.assertTrue(offered == limit && accepted == Math.min(limit, 10 - held)
                && source.getEnergyStored() == before && input.getEnergyStored() == held
                && input.extractEnergy(10, false) == 0 && source.receiveEnergy(10, false) == 0, "FE preview");
        int sent = source.extractEnergy(accepted, false);
        h.assertTrue(sent == accepted && input.receiveEnergy(sent, false) == sent
                && source.getEnergyStored() == before - sent && input.getEnergyStored() == held + sent,
                "FE transfer mismatch");
    }

    private void balance(BlockPos pos, int spent, int held) {
        var source = FridgeEnergy.read(store(pos.north()));
        var sink = FridgeEnergy.read(store(pos));
        h.assertTrue(source.source() && !sink.source() && sink.spent() == spent && sink.charge() == held
                && source.charge() + held + spent == 1600, "FE balance " + pos + " " + source + " " + sink);
    }

    private void sample(int limit) {
        for (var pos : new BlockPos[]{A, B}) {
            supply(pos, pos.equals(A) ? limit : 10);
            FridgeAging.sample(store(pos));
            var first = FridgeAging.sensor(store(pos));
            var meter = FridgeEnergy.read(store(pos));
            FridgeAging.sample(store(pos));
            h.assertTrue(first.equals(FridgeAging.sensor(store(pos))) && meter.equals(FridgeEnergy.read(store(pos))),
                    "Duplicate thermal step or FE charge");
        }
    }

    private void move(int count, int slot) {
        var preview = port(A).extractItem(0, count, true);
        h.assertTrue(preview.getCount() == count && port(B).insertItem(slot, preview, true).isEmpty(), "Preview");
        var part = port(A).extractItem(0, count, false);
        h.assertTrue(ItemStack.matches(preview, part) && port(B).insertItem(slot, part, false).isEmpty(), "Split");
    }

    private void outage() {
        balance(A, 230, 8);
        balance(B, 800, 0);
        cabinets(80, start + 80);
        check(A, 0, 4, 36, 44);
        check(B, 0, 3, 80, 0);
        emptyFrom(1);
    }

    private void restored() {
        balance(A, 830, 0);
        balance(B, 1400, 0);
        cabinets(20, start + 140 + gap);
        check(A, 0, 3, 77, 63);
        check(B, 0, 3, 140, 0);
        check(B, 1, 1, 77, 63);
        var probe = port(B).extractItem(1, 1, true);
        h.assertTrue(ItemStack.matches(probe, port(B).insertItem(0, probe, true))
                && port(A).insertItem(0, probe, true).isEmpty(), "History merge mismatch");
        emptyFrom(2);
    }

    private void cabinets(int temp, long tick) {
        var level = h.getLevel();
        h.assertTrue(!level.hasNeighborSignal(A) && !level.hasNeighborSignal(B)
                && FridgeAging.sensor(store(A)).equals(new FridgeAging.Sensor(tick, temp))
                && FridgeAging.sensor(store(B)).equals(new FridgeAging.Sensor(tick, 20))
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(A).inflate(6)).isEmpty(), "Cabinet or spill");
    }

    private void emptyFrom(int bSlot) {
        for (int i = 1; i < 27; i++)
            h.assertTrue(store(A).getItem(i).isEmpty() && (i < bSlot || store(B).getItem(i).isEmpty()), "Extra food");
    }

    private void check(BlockPos pos, int slot, int count, long cold, long warm) {
        var item = store(pos).getItem(slot);
        var lot = FridgeAging.read(item);
        var history = new ColdStorageExposure(start, start + cold + warm + gap, warm, gap);
        long base = 40 + cold + 4 * warm;
        var age = lot.age();
        h.assertTrue(item.getCount() == count && lot.entryAge() == 40 && lot.history().equals(history)
                && item.get(DataComponents.CUSTOM_DATA).copyTag().getString("other").equals("retained")
                && age.minimumAge() == Math.min(500, base + gap)
                && age.maximumAge() == Math.min(500, base + 4 * gap)
                && history.observe(start, history.throughTick(), ColdStorageExposure.Condition.WARM).equals(history),
                "Incorrect lot " + pos + " " + lot + " expected " + history);
    }

    private void finish(String phase) {
        var level = h.getLevel();
        LogUtils.getLogger().info("AF_FE {} sourceA={} A={} sourceB={} B={}", phase,
                FridgeEnergy.read(store(A.north())).charge(), FridgeEnergy.read(store(A)),
                FridgeEnergy.read(store(B.north())).charge(), FridgeEnergy.read(store(B)));
        level.setChunkForced(A.getX() >> 4, A.getZ() >> 4, false);
        level.getServer().saveEverything(true, true, true);
        LogUtils.getLogger().info("AF_FOOD PASS {} fridge stock=7 drops=0 gap={} A={} B={}", phase, gap,
                FridgeAging.read(store(A).getItem(0)).age(), FridgeAging.read(store(B).getItem(0)).age());
        h.succeed();
    }
}
