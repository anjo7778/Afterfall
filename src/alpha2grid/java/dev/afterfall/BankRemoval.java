package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.List;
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

/** Single-block batteries only. Keep the unrestricted removal probe separate from the guarded stock. */
final class BankRemoval {
    private static final BlockPos BANK = new BlockPos(264, 72, 8);
    private static final BlockPos SINK = BANK.east(16);
    private static final BlockPos RAW = BANK.south(16);
    private static final BlockPos STORE = BANK.north(3);
    private static final boolean FENCE = "true".equals(System.getenv("AF_BANK_FENCE"));
    private static final int CAP = 2_000_000;
    private final GameTestHelper h;

    BankRemoval(GameTestHelper helper) { h = helper; }

    private IEnergyStorage port(BlockPos pos) {
        return h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.NORTH);
    }

    private BarrelBlockEntity box() { return (BarrelBlockEntity) h.getLevel().getBlockEntity(STORE); }

    private List<ItemEntity> items(BlockPos pos) {
        return h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3));
    }

    private void install(BlockPos pos) {
        var level = h.getLevel();
        h.assertTrue(level.isEmptyBlock(pos), "Occupied bank");
        level.setBlockAndUpdate(pos, WaterRig.state("createaddition:modular_accumulator"));
    }

    private boolean live(IEnergyStorage handle) {
        return h.getLevel().hasChunkAt(BANK) && port(BANK) == handle;
    }

    private boolean evacuate(IEnergyStorage source, IEnergyStorage target) {
        if (!live(source) || !h.getLevel().hasChunkAt(SINK) || port(SINK) != target) return false;
        int amount = source.getEnergyStored();
        if (amount <= 0 || source.extractEnergy(amount, true) != amount
                || target.receiveEnergy(amount, true) != amount) return false;
        // Exclusive, stable pair of identical providers. No assumption of arbitrary transactional FE.
        h.assertTrue(source.extractEnergy(amount, false) == amount
                && target.receiveEnergy(amount, false) == amount && source.getEnergyStored() == 0, "Short transfer");
        return h.getLevel().destroyBlock(BANK, true);
    }

    private void collect(BlockPos pos, int slot) {
        var drops = items(pos);
        h.assertTrue(drops.size() == 1 && box().getItem(slot).isEmpty(), "Drop count " + drops.size());
        var entity = drops.getFirst();
        var stack = entity.getItem();
        var plain = new ItemStack(WaterRig.state("createaddition:modular_accumulator").getBlock());
        h.assertTrue(stack.getCount() == 1 && stack.is(plain.getItem()), "Wrong bank drop");
        LogUtils.getLogger().info("AF_BANK slot={} plain={}", slot, ItemStack.matches(stack, plain));
        box().setItem(slot, stack.copy());
        box().setChanged();
        entity.discard();
        h.assertTrue(items(pos).isEmpty(), "Uncollected output");
    }

    private void first() {
        var level = h.getLevel();
        var raw = port(RAW);
        h.assertTrue(raw.receiveEnergy(512, false) == 512 && level.destroyBlock(RAW, true)
                && port(RAW) == null, "Raw removal");
        collect(RAW, 0);
        // Quote and extract only in the disposable negative control. Never credit the orphan FE.
        int preview = raw.extractEnergy(512, true);
        int extracted = raw.extractEnergy(512, false);
        LogUtils.getLogger().warn("AF_BANK raw initial=512 stalePreview={} staleExecute={} residual={}",
                preview, extracted, raw.getEnergyStored());
        if (FENCE) {
            h.assertTrue(preview == 0 && extracted == 0 && raw.getEnergyStored() == 512
                    && raw.receiveEnergy(17, true) == 0 && raw.receiveEnergy(17, false) == 0, "Detached access");
            install(RAW);
        }
        var bank = port(BANK);
        var sink = port(SINK);
        h.assertTrue(bank.receiveEnergy(512, false) == 512 && sink.getMaxEnergyStored() == CAP, "Bank seed");
        for (int left = CAP - 128; left > 0; left -= 5000) {
            int part = Math.min(left, 5000);
            h.assertTrue(sink.receiveEnergy(part, false) == part, "Sink seed");
        }
        h.assertTrue(!evacuate(bank, sink) && live(bank) && bank.getEnergyStored() == 512
                && sink.getEnergyStored() == CAP - 128 && items(BANK).isEmpty(), "Partial space admitted");
        h.assertTrue(sink.receiveEnergy(128, false) == 128 && !evacuate(bank, sink)
                && bank.getEnergyStored() == 512 && sink.getEnergyStored() == CAP, "Full sink admitted");
        h.assertTrue(sink.extractEnergy(512, false) == 512 && evacuate(bank, sink)
                && sink.getEnergyStored() == CAP && port(BANK) == null, "Evacuation failed");
        collect(BANK, 1);
        install(BANK);
        h.runAtTickTime(385, () -> {
            h.assertTrue(!live(bank) && !evacuate(bank, sink) && port(BANK).getEnergyStored() == 0
                    && port(BANK).receiveEnergy(77, false) == 77, "Replacement or replay");
            if (FENCE) {
                var fresh = port(RAW);
                h.assertTrue(fresh != raw && fresh.getEnergyStored() == 0
                        && fresh.receiveEnergy(93, false) == 93 && raw.extractEnergy(512, true) == 0
                        && raw.extractEnergy(512, false) == 0 && raw.receiveEnergy(17, false) == 0
                        && raw.getEnergyStored() == 512 && fresh.getEnergyStored() == 93
                        && bank.receiveEnergy(19, false) == 0, "Replacement alias");
                LogUtils.getLogger().info("AF_BANK fenced staleIn=0 staleOut=0 fresh=93");
            }
            finish(1);
        });
    }

    private void finish(int pass) {
        var level = h.getLevel();
        var plain = new ItemStack(WaterRig.state("createaddition:modular_accumulator").getBlock());
        h.assertTrue(port(BANK).getEnergyStored() == 77 && port(SINK).getEnergyStored() == CAP
                && (FENCE ? port(RAW).getEnergyStored() == 93 : port(RAW) == null) && box().getItem(0).is(plain.getItem()) && box().getItem(0).getCount() == 1
                && ItemStack.matches(plain, box().getItem(1)) && items(BANK).isEmpty() && items(RAW).isEmpty(), "Stock changed");
        for (int i = 2; i < box().getContainerSize(); i++) h.assertTrue(box().getItem(i).isEmpty(), "Extra drop");
        if (pass == 2) {
            if (FENCE) {
                h.assertTrue(port(RAW).extractEnergy(512, false) == 93
                        && port(RAW).extractEnergy(1, false) == 0, "Repeated replacement debit");
                LogUtils.getLogger().info("AF_BANK fenced reopen=93 repeat=0");
            }
            h.assertTrue(port(BANK).extractEnergy(512, false) == 77 && port(BANK).extractEnergy(1, false) == 0
                    && port(SINK).extractEnergy(512, false) == 512 && port(SINK).getEnergyStored() == CAP - 512,
                    "Unspendable stock");
        }
        for (long ticket : level.getForcedChunks().toLongArray())
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        level.getServer().saveEverything(true, true, true);
        LogUtils.getLogger().info("AF_GRID PASS {} bank moved=512 replacement=77 drawn={}", pass, pass == 2 ? 589 : 0);
        h.succeed();
    }

    void run(int pass) {
        var level = h.getLevel();
        for (var pos : new BlockPos[]{BANK, RAW, SINK}) {
            level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
            level.getChunkAt(pos);
            if (pass == 1) install(pos);
        }
        if (pass == 1) {
            h.assertTrue(level.isEmptyBlock(STORE), "Occupied store");
            level.setBlockAndUpdate(STORE, Blocks.BARREL.defaultBlockState());
            h.runAtTickTime(340, this::first);
        } else h.runAtTickTime(80, () -> finish(2));
    }
}
