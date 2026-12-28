package dev.afterfall;

import java.io.IOException;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.contraptions.glue.SuperGlueEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;

/** Hosted overworld only. Independent pickup boundary, never an automatic retry. */
final class LaundryFence extends SavedData {
    static final boolean ENABLED = "true".equals(System.getenv("AF_PAIR_FENCE"));
    private static final BlockPos BEFORE = LaundryPort.FEED.north(5), ENTERED = BEFORE.east(16),
            MISSING = BEFORE.east(32), CONTROL = ENTERED.south(10).above(12);
    private static final BlockPos[] LANES = {CONTROL, MISSING, BEFORE, ENTERED};
    private static final String FILE = "afterfall_trial_pickup_fence";
    private static final Factory<LaundryFence> FACTORY = new Factory<>(LaundryFence::new, LaundryFence::read);
    private CompoundTag records = new CompoundTag();

    private static LaundryFence read(CompoundTag tag, HolderLookup.Provider provider) {
        var result = new LaundryFence();
        result.records = tag.getCompound("Records").copy();
        return result;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.put("Records", records.copy());
        return tag;
    }

    private static LaundryFence book(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, FILE);
    }

    private static CompoundTag disk(ServerLevel level) {
        var file = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(FILE + ".dat");
        try {
            return NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("data").getCompound("Records");
        } catch (IOException ex) {
            throw new IllegalStateException("Pickup journal unreadable", ex);
        }
    }

    private static String key(BlockPos p) { return Long.toString(p.asLong()); }

    private static CompoundTag expected(ServerLevel level, BlockPos p, String stage) {
        var result = new CompoundTag();
        result.put("Bound", LaundryPair.ledger(level, p).getPersistentData().copy());
        result.putLong("From", p.asLong());
        result.putLong("To", p.east(4).asLong());
        result.putString("Stage", stage);
        return result;
    }

    private static boolean confirmed(ServerLevel level, BlockPos p, String stage) {
        var expected = expected(level, p, stage);
        return expected.equals(book(level).records.getCompound(key(p)))
                && expected.equals(disk(level).getCompound(key(p)));
    }

    private static void persist(GameTestHelper h, BlockPos p, String stage) {
        var level = h.getLevel();
        var journal = book(level);
        journal.records.put(key(p), expected(level, p, stage));
        journal.setDirty();
        LaundryCut.flush(h);
        h.assertTrue(confirmed(level, p, stage), "Journal failed readback");
    }

    static boolean enter(GameTestHelper h, BlockPos p, BlockPos target) {
        var level = h.getLevel();
        h.assertTrue(target.equals(p.east(4)) && "spent".equals(LaundryReplay.entry(level, p).getString("Status")),
                "Unexpected approval");
        if (p.equals(MISSING)) return false;
        if (LaundryOlder.ENABLED) LaundryOlder.advance(h, p, "prepared");
        persist(h, p, "prepared");
        if (p.equals(BEFORE)) return false;
        if (LaundryOlder.ENABLED) {
            if (p.equals(ENTERED)) LaundryOlder.snapshot(h);
            LaundryOlder.advance(h, p, "entered");
        }
        persist(h, p, "entered");
        return !p.equals(ENTERED);
    }

    static boolean beforePickup(ServerLevel level, BlockPos p) {
        var grant = LaundryReplay.entry(level, p);
        var record = LaundryPair.ledger(level, p);
        return "spent".equals(grant.getString("Status")) && grant.getCompound("Bound").equals(record.getPersistentData())
                && LaundrySelective.releasedPair(level, p) && LaundryBinding.bound(level, p, record)
                && SuperGlueEntity.isGlued(level, p, Direction.UP, null)
                && level.isEmptyBlock(p.east(4)) && level.isEmptyBlock(p.east(4).above())
                && confirmed(level, p, "prepared");
    }

    private static void audit(GameTestHelper h, LaundryCut rig) {
        var level = h.getLevel();
        for (var p : LANES) {
            h.assertTrue(!LaundryReplay.valid(level, p)
                    && "spent".equals(LaundryReplay.entry(level, p).getString("Status")), "Reopened grant");
            if (p.equals(CONTROL)) {
                h.assertTrue(confirmed(level, p, "entered") && level.isEmptyBlock(p) && level.isEmptyBlock(p.above())
                        && LaundrySelective.releasedPair(level, p.east(4)), "Missing moved control");
                LaundryPair.blocked(h, p.east(4));
            } else {
                h.assertTrue(LaundrySelective.releasedPair(level, p)
                        && LaundryBinding.bound(level, p, LaundryPair.ledger(level, p))
                        && level.isEmptyBlock(p.east(4)) && level.isEmptyBlock(p.east(4).above()), "Source changed");
                h.assertTrue((LaundryOlder.ENABLED ? LaundryOlder.eligible(level, p) : beforePickup(level, p)) == p.equals(BEFORE), "Unsafe classification");
                LaundryPair.blocked(h, p);
            }
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(p).expandTowards(4, 1, 0)
                    .inflate(2)).isEmpty(), "Unexpected salvage");
        }
        if (LaundryOlder.ENABLED) LaundryOlder.mismatch(h, ENTERED);
        else h.assertTrue(confirmed(level, ENTERED, "entered"), "Missing entered record");
        h.assertTrue(!disk(level).contains(key(MISSING)), "Fault setup");
        LaundryMining.audit(h, rig);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        h.assertTrue("github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && "true".equals(System.getenv("GITHUB_ACTIONS")) && level == level.getServer().overworld(),
                "Hosted overworld only");
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{rig.feed, rig.outlet, CONTROL, MISSING, BEFORE, ENTERED}) {
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
                LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
            }
            for (var p : LANES) {
                level.setBlockAndUpdate(p.east(4).below(), Blocks.BARREL.defaultBlockState());
                LaundryPair.glue(h, p, p.above());
            }
        }
        h.runAtTickTime(100, () -> {
            LaundryPair.register();
            if (seed) {
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                for (var p : LANES) {
                    LaundryReplay.issue(level, p);
                    LaundryPair.move(h, p, p.east(4));
                }
                for (long ticket : level.getForcedChunks().toLongArray()) {
                    var pos = new ChunkPos(ticket);
                    level.setChunkForced(pos.x, pos.z, false);
                }
                LaundryCut.flush(h);
                System.err.println("AF_FENCE crash prepared=1 entered=1 missing=1 control=1 exit=86");
                System.err.flush();
                Runtime.getRuntime().halt(86);
            }
            audit(h, rig);
        });
        h.runAtTickTime(940, () -> {
            audit(h, rig);
            if (LaundryOlder.ENABLED)
                LogUtils.getLogger().info("AF_OLDER PASS {} stale=held legacy=before genuine=before", phase);
            LogUtils.getLogger().info("AF_FENCE PASS {} before=1 ambiguous=2 moved=1 retries=0 drops=0", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
