package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** One private journal, two separate target chunks. Keep both targets offline during repair. */
final class BankCrash {
    private final GameTestHelper h;
    private final BankClaim claims;
    private final String phase = System.getenv("AF_BANK_PHASE");

    BankCrash(GameTestHelper helper, BankClaim trial) {
        h = helper;
        claims = trial;
    }

    private int amount(int lane) { return lane == 0 ? 512 : 257; }
    private CompoundTag proof(int lane) {
        return h.getLevel().getBlockEntity(BankClaim.target(lane)).getPersistentData();
    }
    private AuditAccumulatorStorage bank(int lane) {
        return (AuditAccumulatorStorage) claims.port(BankClaim.target(lane));
    }

    private boolean retire(int lane, UUID token) {
        var record = claims.record(lane);
        if (!"pending".equals(record.getString("State")) || !record.getUUID("Claim").equals(token)
                || !proof(lane).getUUID("Installed").equals(token)
                || !proof(lane).contains("Locked") || record.getInt("Charge") != amount(lane)) return false;
        record.putString("State", "retired");
        claims.box().setChanged();
        return true;
    }

    private boolean credit(int lane, UUID token) {
        var record = claims.record(lane);
        if (!record.getUUID("Claim").equals(token) || record.getInt("Charge") != amount(lane)
                || !record.contains("Target", 4) || record.getLong("Target") != BankClaim.target(lane).asLong()
                || !("pending".equals(record.getString("State")) || "retired".equals(record.getString("State"))))
            return false;
        return bank(lane).recover(token, amount(lane));
    }

    private void check(int lane, boolean retired, boolean credited, boolean spent) {
        var record = claims.record(lane);
        var token = record.getUUID("Claim");
        var evidence = proof(lane);
        var storage = bank(lane);
        var level = h.getLevel();
        h.assertTrue((spent ? "spent" : retired ? "retired" : "pending").equals(record.getString("State"))
                && record.getInt("Charge") == (spent ? 0 : amount(lane))
                && evidence.getUUID("Installed").equals(token) && evidence.contains("Locked") != spent
                && evidence.getInt("Applied") == (credited ? amount(lane) : 0)
                && storage.getEnergyStored() == (credited && !spent ? amount(lane) : 0)
                && claims.box().getItem(lane).isEmpty() && claims.port(BankClaim.source(lane)) == null
                && level.isEmptyBlock(BankClaim.source(lane)) && !claims.claim(lane, claims.slip(lane), BankClaim.target(lane))
                && ItemStack.matches(claims.box().getItem(2), new ItemStack(Items.GOLD_INGOT, 3)), "Bad image " + lane);
        h.assertTrue(!retire(lane, UUID.randomUUID()) && !credit(lane, claims.record(1-lane).getUUID("Claim")),
                "Wrong token");
        if (!spent) h.assertTrue(storage.extractEnergy(512, true) == 0 && storage.extractEnergy(512, false) == 0
                && storage.receiveEnergy(10, false) == 0, "Pending access");
    }

    private void repair(int lane) {
        var token = claims.record(lane).getUUID("Claim");
        boolean missingCredit = !proof(lane).contains("Applied");
        boolean missingRetirement = "pending".equals(claims.record(lane).getString("State"));
        h.assertTrue(credit(lane, token) == missingCredit && retire(lane, token) == missingRetirement
                && !credit(lane, token) && !retire(lane, token), "Repeat correction");
        check(lane, true, true, false);
    }

    private void flush() {
        var level = h.getLevel();
        for (long ticket : level.getForcedChunks().toLongArray())
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        h.assertTrue(level.getServer().saveEverything(true, true, true), "Flush failed");
    }

    private void cut(int code) {
        System.err.println("AF_BANK cut " + phase + " exit=" + code);
        System.err.flush();
        Runtime.getRuntime().halt(code);
    }

    private void step() {
        switch (phase) {
            case "split" -> {
                for (int lane = 0; lane < 2; lane++) {
                    proof(lane).putBoolean("Locked", true);
                    h.getLevel().getBlockEntity(BankClaim.target(lane)).setChanged();
                    check(lane, false, false, false);
                }
                flush();
                h.assertTrue(credit(0, claims.record(0).getUUID("Claim"))
                        && retire(1, claims.record(1).getUUID("Claim")), "First halves");
                flush();
                repair(0);
                repair(1);
                cut(86);
            }
            case "repair" -> {
                check(0, false, true, false);
                check(1, true, false, false);
                repair(0);
                flush();
                repair(1);
                cut(87);
            }
            case "resume" -> {
                check(0, true, true, false);
                check(1, true, false, false);
                repair(0);
                repair(1);
                flush();
                for (int lane = 0; lane < 2; lane++) {
                    var record = claims.record(lane);
                    record.putString("State", "spent");
                    record.putInt("Charge", 0);
                    claims.box().setChanged();
                    proof(lane).remove("Locked");
                    h.getLevel().getBlockEntity(BankClaim.target(lane)).setChanged();
                    h.assertTrue(bank(lane).extractEnergy(1000, false) == amount(lane), "Short withdrawal");
                }
            }
            case "verify" -> { }
            default -> throw new IllegalStateException("Unknown phase");
        }
        for (int lane = 0; lane < 2; lane++) {
            var token = claims.record(lane).getUUID("Claim");
            check(lane, true, true, true);
            h.assertTrue(!credit(lane, token) && !retire(lane, token) && !bank(lane).recover(token, amount(lane))
                    && bank(lane).extractEnergy(1, false) == 0, "Spent replay");
        }
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(BankClaim.STORE).inflate(26)).isEmpty(), "Spill");
        flush();
        LogUtils.getLogger().info("AF_GRID PASS 2 crash {} supplied=769 spent=769 remaining=0", phase);
        h.succeed();
    }

    void run() {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer && "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && "true".equals(System.getenv("GITHUB_ACTIONS")), "Hosted GameTest only");
        boolean seed = phase.equals("split");
        for (int lane = 0; lane < 2; lane++) {
            for (var pos : new BlockPos[]{BankClaim.source(lane), BankClaim.target(lane)}) {
                level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
                level.getChunkAt(pos);
                if (seed) h.assertTrue(level.isEmptyBlock(pos), "Occupied bank");
            }
            if (seed) level.setBlockAndUpdate(BankClaim.source(lane), WaterRig.state("createaddition:modular_accumulator"));
        }
        if (seed) {
            h.assertTrue(level.isEmptyBlock(BankClaim.STORE), "Occupied journal");
            level.setBlockAndUpdate(BankClaim.STORE, Blocks.BARREL.defaultBlockState());
            claims.box().setItem(2, new ItemStack(Items.GOLD_INGOT, 3));
            h.runAtTickTime(340, () -> {
                claims.remove(0, amount(0));
                claims.remove(1, amount(1));
                claims.start(0);
                claims.start(1);
            });
        }
        h.runAtTickTime(seed ? 390 : 100, this::step);
    }
}
