package dev.afterfall;

import java.util.UUID;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;

/** Two one-shot grants outside the copied blocks. Empty replicas are fault inputs, never salvage. */
final class LaundryReplay extends SavedData {
    static final boolean ENABLED = "true".equals(System.getenv("AF_PAIR_REPLAY"));
    private static final BlockPos FIRST = LaundryPort.FEED.north(5), FRESH = FIRST.east(32);
    private static final BlockPos ARCHIVE = FIRST.east(16);
    private static final String KEY = "TrialPairGrant";
    private static final Factory<LaundryReplay> FACTORY =
            new Factory<>(LaundryReplay::new, LaundryReplay::read);
    private CompoundTag grants = new CompoundTag();

    private static LaundryReplay read(CompoundTag tag, HolderLookup.Provider provider) {
        var result = new LaundryReplay();
        result.grants = tag.getCompound("Grants").copy();
        return result;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.put("Grants", grants.copy());
        return tag;
    }

    private static LaundryReplay book(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, "afterfall_trial_pair_grants");
    }

    private static void issue(ServerLevel level, BlockPos p) {
        LaundryBinding.issue(level, p);
        var record = LaundryPair.ledger(level, p);
        var data = record.getPersistentData();
        data.putLong(LaundryPair.ORIGIN, p.asLong());
        data.putUUID(KEY, UUID.randomUUID());
        record.setChanged();
        var book = book(level);
        var entry = new CompoundTag();
        entry.put("Bound", data.copy());
        entry.putString("Status", "open");
        book.grants.put(Long.toString(p.asLong()), entry);
        book.setDirty();
    }

    private static CompoundTag entry(ServerLevel level, BlockPos p) {
        return book(level).grants.getCompound(Long.toString(p.asLong()));
    }

    static boolean valid(ServerLevel level, BlockPos p) {
        var entry = entry(level, p);
        var data = LaundryPair.ledger(level, p).getPersistentData();
        return data.hasUUID(KEY) && entry.getCompound("Bound").equals(data) && "open".equals(entry.getString("Status"));
    }

    static void consume(GameTestHelper h, BlockPos p) {
        var level = h.getLevel();
        h.assertTrue(valid(level, p) && LaundrySelective.releasedPair(level, p)
                && LaundryBinding.bound(level, p, LaundryPair.ledger(level, p)), "Approval changed");
        entry(level, p).putString("Status", "spent");
        book(level).setDirty();
        LaundryCut.flush(h);
        h.assertTrue(!valid(level, p), "Grant still active");
    }

    private static void snapshot(ServerLevel level, boolean restore) {
        var archive = level.getBlockEntity(ARCHIVE);
        for (int dy = -1; dy <= 1; dy++) {
            var p = FIRST.above(dy);
            var key = "Part" + dy;
            if (!restore) {
                archive.getPersistentData().put(key, level.getBlockEntity(p).saveWithFullMetadata(level.registryAccess()));
            } else {
                if (dy >= 0) level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                var part = level.getBlockEntity(p);
                part.loadWithComponents(archive.getPersistentData().getCompound(key).copy(), level.registryAccess());
                part.setChanged();
            }
        }
        archive.setChanged();
    }

    private static void reject(GameTestHelper h) {
        var level = h.getLevel();
        var record = LaundryPair.ledger(level, FIRST);
        var grant = entry(level, FIRST);
        h.assertTrue(LaundrySelective.releasedPair(level, FIRST) && LaundryBinding.bound(level, FIRST, record)
                && record.getPersistentData().getLong(LaundryPair.ORIGIN) == FIRST.asLong()
                && SuperGlueEntity.isGlued(level, FIRST, Direction.UP, null)
                && grant.getCompound("Bound").equals(record.getPersistentData())
                && "spent".equals(grant.getString("Status")) && !valid(level, FIRST), "Missing exact replay");
        LaundryPair.blocked(h, FIRST);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block"), copy = phase.equals("release");
        rig.open(seed);
        if (seed) {
            level.setBlockAndUpdate(ARCHIVE, Blocks.BARREL.defaultBlockState());
            for (var p : new BlockPos[]{rig.feed, rig.outlet, FIRST, FRESH}) {
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
                LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                if (p.equals(FIRST) || p.equals(FRESH)) {
                    level.setBlockAndUpdate(p.east(4).below(), Blocks.BARREL.defaultBlockState());
                    LaundryPair.glue(h, p, p.above());
                }
            }
        }
        h.runAtTickTime(100, () -> {
            LaundryPair.register();
            if (seed) {
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                issue(level, FIRST);
                issue(level, FRESH);
                snapshot(level, false);
                LaundryPair.move(h, FIRST, FIRST.east(4));
            } else if (copy) {
                h.assertTrue(level.isEmptyBlock(FIRST) && level.isEmptyBlock(FIRST.above()), "Unexpected origin");
                snapshot(level, true);
                LaundryPair.glue(h, FIRST, FIRST.above());
            }
        });
        h.runAtTickTime(260, () -> {
            if (!seed) reject(h);
            if (copy) LaundryPair.move(h, FRESH, FRESH.east(4));
        });
        h.runAtTickTime(940, () -> {
            if (!seed) reject(h);
            for (var p : new BlockPos[]{FIRST, FRESH}) {
                boolean moved = p.equals(FIRST) || !seed;
                var current = moved ? p.east(4) : p;
                h.assertTrue(LaundrySelective.releasedPair(level, current)
                        && LaundryBinding.bound(level, current, LaundryPair.ledger(level, current)), "Lost pair");
                if (moved) {
                    h.assertTrue("spent".equals(entry(level, p).getString("Status")), "Missing debit");
                    LaundryPair.blocked(h, current);
                }
                if (moved && (seed || p.equals(FRESH)))
                    h.assertTrue(level.isEmptyBlock(p) && level.isEmptyBlock(p.above()), "Unplanned duplicate");
                h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(p).expandTowards(4, 1, 0)
                        .inflate(2)).isEmpty(), "Duplicate salvage");
            }
            LaundryMining.audit(h, rig);
            LogUtils.getLogger().info("AF_PAIR_REPLAY PASS {} spent={} copyHeld={} drops=0 disputed=held",
                    phase, seed ? 1 : 2, !seed);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
