package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import java.util.ArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

/** Controlled vertical pair. No over-capacity split, new credit or migration to another store. */
@net.neoforged.fml.common.EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class ChargedSections {
    private static final BlockPos CONTROL = new BlockPos(264, 72, 8);
    private static final BlockPos VAULT = CONTROL.east(6);

    @net.neoforged.bus.api.SubscribeEvent
    public static void preserve(net.neoforged.neoforge.event.level.BlockDropsEvent event) {
        if (!"true".equals(System.getenv("AF_CHARGED")) || !CONTROL.equals(event.getPos())
                || !(event.getLevel().getServer() instanceof net.minecraft.gametest.framework.GameTestServer)
                || !(event.getBlockEntity() instanceof ModularAccumulatorBlockEntity owner)) return;
        var storage = (AuditAccumulatorStorage) owner.getEnergy();
        var escrow = event.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, VAULT, Direction.NORTH);
        LogUtils.getLogger().info("AF_CHARGED drop stock={} controller={}", storage.getEnergyStored(), owner.isController());
        if (!storage.quarantine(escrow)) throw new IllegalStateException("Quarantine refused");
        var box = event.getLevel().getBlockEntity(VAULT);
        box.getPersistentData().putLong("HeldSplit", CONTROL.asLong());
        box.setChanged();
        if (escrow.extractEnergy(1, true) != 0 || escrow.extractEnergy(1, false) != 0)
            throw new IllegalStateException("Cached port leaked held stock");
    }

    private final GameTestHelper h;
    private final BlockPos base;
    private final BlockPos gone;
    private final BlockPos kept;
    private final int amount;
    private final boolean controller;
    private final ArrayList<IEnergyStorage> stale = new ArrayList<>();
    private final ItemStack plain = new ItemStack(WaterRig.state("createaddition:modular_accumulator").getBlock());

    private ChargedSections(GameTestHelper helper, boolean lower, int pass) {
        h = helper;
        controller = lower;
        amount = lower ? 2_000_000 : 1_999_999;
        base = new BlockPos(264, 72, lower ? 8 : 24);
        gone = lower ? base : base.above();
        kept = lower ? base.above() : base;
        var level = h.getLevel();
        level.setChunkForced(base.getX() >> 4, base.getZ() >> 4, true);
        level.getChunkAt(base);
        if (pass == 1) {
            for (var pos : new BlockPos[]{base, base.above(), base.east(3)})
                h.assertTrue(level.isEmptyBlock(pos), "Occupied site");
            level.setBlockAndUpdate(base, WaterRig.state("createaddition:modular_accumulator"));
            level.setBlockAndUpdate(base.above(), WaterRig.state("createaddition:modular_accumulator"));
            level.setBlockAndUpdate(base.east(3), Blocks.BARREL.defaultBlockState());
            if (lower) {
                h.assertTrue(level.isEmptyBlock(VAULT), "Occupied custody");
                level.setBlockAndUpdate(VAULT, WaterRig.state("createaddition:modular_accumulator"));
            }
        }
    }

    private BarrelBlockEntity box() { return (BarrelBlockEntity) h.getLevel().getBlockEntity(base.east(3)); }
    private ModularAccumulatorBlockEntity section(BlockPos pos) {
        return (ModularAccumulatorBlockEntity) h.getLevel().getBlockEntity(pos);
    }
    private IEnergyStorage port(BlockPos pos, Direction face) {
        return h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, pos, face);
    }

    private void seed() {
        var live = port(kept, Direction.NORTH);
        for (int i = 0; i < 7; i++) {
            var handle = port(gone, i == 6 ? null : Direction.values()[i]);
            h.assertTrue(handle instanceof SectionPort && handle.getMaxEnergyStored() == 4_000_000, "Missing face");
            stale.add(handle);
        }
        h.assertTrue(section(base).isController() && !section(base.above()).isController()
                && section(base).getEnergy() == section(base.above()).getEnergy(), "Wrong pair");
        for (int left = 2_000_001; left > 0; left -= 5000) {
            int part = Math.min(5000, left);
            h.assertTrue(live.receiveEnergy(part, false) == part, "Seed");
        }
        var storage = (AuditAccumulatorStorage) section(base).getEnergy();
        h.assertTrue(!storage.prepareSplit(section(kept)) && live.getEnergyStored() == 2_000_001
                && stale.getFirst().getEnergyStored() == 2_000_001, "Over-capacity admitted");
        int excess = 2_000_001 - amount;
        h.assertTrue(live.extractEnergy(excess, false) == excess && live.getEnergyStored() == amount, "Pre-split draw");
    }

    private void split() {
        var level = h.getLevel();
        var storage = (AuditAccumulatorStorage) section(base).getEnergy();
        h.assertTrue(storage.prepareSplit(section(kept)) && !storage.prepareSplit(section(kept))
                && stale.getFirst().extractEnergy(1, false) == 0, "Reservation");
        h.assertTrue(level.destroyBlock(gone, true) && level.isEmptyBlock(gone), "Removal");
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(base).inflate(4));
        LogUtils.getLogger().info("AF_CHARGED lower={} before={} after={} drops={} shared={}", controller,
                amount, section(kept).getEnergy().getEnergyStored(), drops.size(), storage == section(kept).getEnergy());
        h.assertTrue(drops.size() == 1 && ItemStack.matches(plain, drops.getFirst().getItem()), "Not one plain drop");
        box().setItem(0, drops.getFirst().getItem().copy());
        box().setChanged();
        drops.getFirst().discard();
        rejectStale();
    }

    private void rejectStale() {
        for (var handle : stale) {
            h.assertTrue(handle.getEnergyStored() == 0 && !handle.canReceive() && !handle.canExtract()
                    && handle.extractEnergy(5, true) == 0 && handle.extractEnergy(5, false) == 0
                    && handle.receiveEnergy(5, true) == 0 && handle.receiveEnergy(5, false) == 0, "Stale access");
        }
    }

    private void check(int pass) {
        var level = h.getLevel();
        var survivor = section(kept);
        var storage = (AuditAccumulatorStorage) survivor.getEnergy();
        var live = port(kept, Direction.NORTH);
        var stock = controller ? port(VAULT, Direction.NORTH) : live;
        LogUtils.getLogger().info("AF_CHARGED pass={} lower={} expected={} actual={} capacity={} held={}", pass, controller,
                amount, live.getEnergyStored(), live.getMaxEnergyStored(), controller ? stock.getEnergyStored() : 0);
        h.assertTrue(level.isEmptyBlock(gone) && port(gone, Direction.NORTH) == null
                && survivor.isController() && live.getMaxEnergyStored() == 2_000_000
                && live.getEnergyStored() == (controller ? 0 : amount) && stock.getEnergyStored() == amount
                && ItemStack.matches(plain, box().getItem(0))
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(base).inflate(4)).isEmpty(), "Split balance");
        if (controller) {
            var key = section(VAULT).getPersistentData();
            h.assertTrue(key.contains("HeldSplit", 4) && key.getLong("HeldSplit") == CONTROL.asLong(), "Lost lock");
            for (int i = 0; i < 7; i++) {
                var face = port(VAULT, i == 6 ? null : Direction.values()[i]);
                h.assertTrue(face.extractEnergy(5000, true) == 0 && face.extractEnergy(5000, false) == 0
                        && face.getEnergyStored() == amount, "Unassigned charge escaped");
            }
            LogUtils.getLogger().info("AF_CHARGED pass={} sealed=2000000 rejected=7", pass);
        }
        if (pass == 1) {
            h.assertTrue(live.extractEnergy(1, false) == 0 && storage.finishSplit(survivor)
                    && !storage.finishSplit(survivor), "Ambiguous handoff");
            rejectStale();
            h.assertTrue(stock.extractEnergy(1, true) == (controller ? 0 : 1) && stock.getEnergyStored() == amount
                    && (!controller || live.extractEnergy(1, false) == 0), "Unavailable or duplicated charge");
            LogUtils.getLogger().info("AF_CHARGED lower={} saved={} stale=7", controller, amount);
        } else {
            if (controller) {
                // Do not choose a recipient. Verify the full balance and keep it in the sealed fixture bank.
                h.assertTrue(stock.extractEnergy(5000, true) == 0 && stock.getEnergyStored() == amount
                        && live.extractEnergy(1, false) == 0 && !storage.finishSplit(survivor), "Held balance");
                return;
            }
            int total = 0;
            while (total < amount) {
                int moved = live.extractEnergy(Math.min(5000, amount - total), false);
                h.assertTrue(moved > 0 && moved <= amount - total, "Short recovery");
                total += moved;
            }
            h.assertTrue(live.getEnergyStored() == 0 && live.extractEnergy(1, false) == 0
                    && !storage.finishSplit(survivor), "Repeat debit");
        }
    }

    static void run(GameTestHelper h, int pass) {
        var lower = new ChargedSections(h, true, pass);
        var upper = new ChargedSections(h, false, pass);
        if (pass == 1) {
            h.runAtTickTime(320, () -> { lower.seed(); upper.seed(); });
            h.runAtTickTime(340, () -> { lower.split(); upper.split(); });
        }
        h.runAtTickTime(pass == 1 ? 400 : 90, () -> {
            lower.check(pass);
            upper.check(pass);
            var level = h.getLevel();
            for (long ticket : level.getForcedChunks().toLongArray())
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            level.getServer().saveEverything(true, true, true);
            LogUtils.getLogger().info("AF_GRID PASS {} charged supplied=4000002 priorDraw=3 remaining={}", pass,
                    pass == 1 ? 3999999 : 2000000);
            h.succeed();
        });
    }
}
