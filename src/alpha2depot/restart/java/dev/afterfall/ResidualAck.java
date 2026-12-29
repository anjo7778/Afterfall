package dev.afterfall;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;

/** Closed trial only. A controlled replacement revokes its independent authorization first. */
final class ResidualAck {
    static final boolean ENABLED = "true".equals(System.getenv("AF_RESIDUAL_ACK"));
    static final boolean DURABLE = "true".equals(System.getenv("AF_DURABLE_ACK"));
    private static final String STATE = "TrialState";

    static void issue(GameTestHelper h, BlockPos p) {
        var level = h.getLevel();
        var pos = p.north(2);
        h.assertTrue(level.isEmptyBlock(pos), "Occupied ledger");
        level.setBlockAndUpdate(pos, Blocks.BARREL.defaultBlockState());
        var book = level.getBlockEntity(pos);
        book.getPersistentData().merge(level.getBlockEntity(p).getPersistentData().copy());
        book.getPersistentData().putString(STATE, "pending");
        book.setChanged();
    }

    static boolean matches(GameTestHelper h, BlockPos p, String state) {
        var level = h.getLevel();
        var pos = p.north(2);
        if (!level.hasChunkAt(pos) || !level.hasChunkAt(p)
                || !(level.getBlockEntity(pos) instanceof BarrelBlockEntity book)
                || level.getBlockEntity(p) == null) return false;
        var record = book.getPersistentData();
        var tag = level.getBlockEntity(p).getPersistentData();
        return record.contains("TrialTo", net.minecraft.nbt.Tag.TAG_LONG)
                && record.contains("TrialFrom", net.minecraft.nbt.Tag.TAG_LONG)
                && state.equals(record.getString(STATE)) && record.hasUUID(ResidualSplit.KEY)
                && tag.hasUUID(ResidualSplit.KEY) && record.getUUID(ResidualSplit.KEY).equals(tag.getUUID(ResidualSplit.KEY))
                && record.getLong("TrialTo") == p.asLong() && record.getLong("TrialFrom") == tag.getLong("TrialFrom");
    }

    static void mark(GameTestHelper h, BlockPos p, String state) {
        h.assertTrue(matches(h, p, "pending"), "Unexpected receipt state");
        var book = h.getLevel().getBlockEntity(p.north(2));
        book.getPersistentData().putString(STATE, state);
        book.setChanged();
    }

    static void copy(GameTestHelper h, BlockPos p, int amount) {
        var level = h.getLevel();
        var old = level.getBlockEntity(p).getPersistentData().copy();
        ResidualReplacement.swap(h, p, amount);
        var substitute = level.getBlockEntity(p);
        substitute.getPersistentData().merge(old);
        substitute.setChanged();
        h.assertTrue(old.equals(substitute.getPersistentData()), "Receipt was not cloned exactly");
    }
}
