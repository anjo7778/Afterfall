package dev.afterfall;

import static dev.afterfall.ReclamationTanks.Stage.RESIDUAL;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import java.util.UUID;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.fluids.FluidStack;

/** Dedicated, inaccessible-to-other-consumers fixture. Each pair has one 1 mB transfer. */
final class ResidualSplit {
    static final String KEY = "TrialResidualJob", DONE = "TrialApplied";
    private final GameTestHelper h;
    private final LaundryReturn tanks;
    private final BlockPos source, target;

    private ResidualSplit(GameTestHelper h, int z) {
        this.h = h;
        tanks = new LaundryReturn(h);
        source = new BlockPos(264, 72, z);
        target = source.east(16);
        for (var p : new BlockPos[]{source, target}) {
            var chunk = new ChunkPos(p);
            h.getLevel().setChunkForced(chunk.x, chunk.z, true);
            h.getLevel().getChunkAt(p);
        }
    }

    private void seed() {
        var job = UUID.randomUUID();
        for (var p : new BlockPos[]{source, target}) {
            h.getLevel().setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
            var entity = h.getLevel().getBlockEntity(p);
            var tag = entity.getPersistentData();
            tag.putUUID(KEY, job);
            tag.putLong("TrialFrom", source.asLong());
            tag.putLong("TrialTo", target.asLong());
            tag.putBoolean(DONE, false);
            entity.setChanged();
        }
    }

    private boolean exact(BlockPos p, int amount) {
        var water = tanks.tank(p).getFluidInTank(0);
        return water.getAmount() == amount && FluidStack.isSameFluidSameComponents(water,
                ReclamationTanks.marked(RESIDUAL, amount));
    }

    private boolean applied(BlockPos p) {
        return h.getLevel().getBlockEntity(p).getPersistentData().getBoolean(DONE);
    }

    private boolean consistent() {
        var level = h.getLevel();
        if (!level.hasChunkAt(source) || !level.hasChunkAt(target)) return false;
        UUID id = null;
        for (var p : new BlockPos[]{source, target}) {
            var entity = level.getBlockEntity(p);
            if (entity == null) return false;
            var tag = entity.getPersistentData();
            if (!tag.hasUUID(KEY) || !tag.contains(DONE, 1) || (tag.getByte(DONE) != 0 && tag.getByte(DONE) != 1)
                    || tag.getLong("TrialFrom") != source.asLong() || tag.getLong("TrialTo") != target.asLong()
                    || (id != null && !id.equals(tag.getUUID(KEY)))) return false;
            id = tag.getUUID(KEY);
        }
        return exact(source, applied(source) ? 7972 : 7973) && exact(target, applied(target) ? 28 : 27);
    }

    private void audit(boolean debit, boolean credit) {
        h.assertTrue(consistent() && applied(source) == debit && applied(target) == credit, "Split receipt or stock mismatch");
    }

    private void apply(BlockPos p) {
        h.assertTrue(consistent() && !applied(p), "Missing proof or repeated step");
        var water = ReclamationTanks.marked(RESIDUAL, 1);
        if (p.equals(source)) {
            var moved = tanks.tank(source).drain(water, EXECUTE);
            h.assertTrue(moved.getAmount() == 1 && FluidStack.isSameFluidSameComponents(moved, water), "Short debit");
        } else {
            h.assertTrue(p.equals(target) && tanks.tank(target).fill(water, EXECUTE) == 1, "Short credit");
        }
        var entity = h.getLevel().getBlockEntity(p);
        entity.getPersistentData().putBoolean(DONE, true);
        entity.setChanged();
    }

    private boolean reconcile() {
        if (!consistent() || applied(source) == applied(target)) return false;
        if (ResidualAck.ENABLED && !ResidualAck.matches(h, target, "pending")) return false;
        apply(applied(source) ? target : source);
        return true;
    }

    private void held(boolean debit) {
        ResidualReplacement.check(h, source, target, debit);
        h.assertTrue(!consistent() && !reconcile(), "Stale job changed replacement");
        ResidualReplacement.check(h, source, target, debit);
    }

    private void copied(boolean debit) {
        ResidualReplacement.check(h, source, target, debit);
        audit(debit, !debit);
        h.assertTrue(ResidualAck.matches(h, target, "revoked") && !reconcile(), "Copied receipt accepted");
        ResidualReplacement.check(h, source, target, debit);
    }

    private void fault(boolean debit, boolean missing, boolean inject) {
        audit(debit, !debit);
        if (inject) ResidualFault.inject(h, target, missing);
        ResidualFault.check(h, target, missing);
        h.assertTrue(!reconcile(), "Faulty authorization allowed settlement");
        audit(debit, !debit);
        ResidualFault.check(h, target, missing);
    }

    private void confirm(String state) {
        audit(true, true);
        h.assertTrue(ResidualAck.matches(h, target, state) && !reconcile(), "Duplicate reconciliation");
        audit(true, true);
    }

    static void run(GameTestHelper h, String phase) {
        var debit = new ResidualSplit(h, 3);
        var credit = new ResidualSplit(h, 19);
        var left = ResidualAck.ENABLED ? new ResidualSplit(h, 35) : null;
        var right = ResidualAck.ENABLED ? new ResidualSplit(h, 51) : null;
        var pairs = ResidualAck.ENABLED ? new ResidualSplit[]{debit, credit, left, right} : new ResidualSplit[]{debit, credit};
        if (phase.equals("block")) for (var pair : pairs) pair.seed();
        h.runAtTickTime(100, () -> {
            switch (phase) {
                case "block" -> {
                    for (var pair : pairs) {
                        pair.tanks.put(pair.source, ReclamationTanks.marked(RESIDUAL, 7973));
                        pair.tanks.put(pair.target, ReclamationTanks.marked(RESIDUAL, 27));
                        if (ResidualAck.ENABLED) ResidualAck.issue(h, pair.target);
                        pair.audit(false, false);
                        h.assertTrue(!pair.reconcile(), "Unstarted transfer replayed");
                    }
                }
                case "settle" -> {
                    for (var pair : pairs) pair.audit(false, false);
                    debit.apply(debit.source);
                    credit.apply(credit.target);
                    debit.audit(true, false);
                    credit.audit(false, true);
                    if (ResidualAck.ENABLED) {
                        left.apply(left.source);
                        right.apply(right.target);
                    }
                    ResidualCut.checkpoint(h);
                    if (ResidualAck.ENABLED) {
                        left.apply(left.target);
                        right.apply(right.source);
                    }
                    debit.apply(debit.target);
                    credit.apply(credit.source);
                    for (var pair : pairs) pair.audit(true, true);
                    ResidualCut.stopSplit(h);
                }
                case "release" -> {
                    debit.audit(true, false);
                    credit.audit(false, true);
                    LogUtils.getLogger().info("AF_SPLIT restored debit=7972+27 credit=7973+28");
                    if (ResidualAck.ENABLED) {
                        left.audit(true, false);
                        right.audit(false, true);
                        if (ResidualFault.ENABLED) {
                            debit.fault(true, true, true);
                            credit.fault(false, true, true);
                            left.fault(true, false, true);
                            right.fault(false, false, true);
                            ResidualCut.checkpointAck(h);
                            break;
                        }
                        ResidualAck.mark(h, left.target, "revoked");
                        ResidualAck.mark(h, right.target, "revoked");
                        LaundryCut.flush(h);
                        ResidualAck.copy(h, left.target, 27);
                        ResidualAck.copy(h, right.target, 28);
                        left.copied(true);
                        right.copied(false);
                        h.assertTrue(debit.reconcile() && credit.reconcile(), "Missing legitimate step");
                        debit.confirm("pending");
                        credit.confirm("pending");
                        ResidualCut.checkpointAck(h);
                        break;
                    }
                    if (ResidualReplacement.ENABLED) {
                        ResidualReplacement.swap(h, debit.target, 27);
                        ResidualReplacement.swap(h, credit.target, 28);
                        debit.held(true);
                        credit.held(false);
                        break;
                    }
                    for (var pair : pairs) {
                        h.assertTrue(pair.reconcile(), "Missing step refused");
                        pair.audit(true, true);
                        h.assertTrue(!pair.reconcile(), "Repeated settlement");
                    }
                }
                case "acknowledge", "verify" -> {
                    if (ResidualFault.ENABLED) {
                        debit.fault(true, true, false);
                        credit.fault(false, true, false);
                        left.fault(true, false, false);
                        right.fault(false, false, false);
                        break;
                    }
                    if (ResidualAck.ENABLED) {
                        left.copied(true);
                        right.copied(false);
                        if (ResidualAck.DURABLE && phase.equals("verify")) {
                            debit.confirm("ack");
                            credit.confirm("ack");
                            for (var pair : pairs)
                                h.assertTrue(!ResidualAck.matches(h, pair.target, "pending"), "Reopened authorization");
                            LogUtils.getLogger().info("AF_DURABLE restored acknowledged=2 revoked=2 pending=0");
                            break;
                        }
                        debit.confirm("pending");
                        credit.confirm("pending");
                        ResidualAck.mark(h, debit.target, "ack");
                        ResidualAck.mark(h, credit.target, "ack");
                        if (ResidualAck.DURABLE) {
                            debit.confirm("ack");
                            credit.confirm("ack");
                            ResidualCut.afterAck(h);
                        }
                        break;
                    }
                    if (ResidualReplacement.ENABLED) {
                        debit.held(true);
                        credit.held(false);
                        break;
                    }
                    for (var pair : pairs) pair.audit(true, true);
                }
                default -> throw new IllegalArgumentException(phase);
            }
        });
        h.runAtTickTime(940, () -> {
            boolean done = !phase.equals("block");
            if (ResidualAck.ENABLED) {
                if (done && ResidualFault.ENABLED) {
                    debit.fault(true, true, false);
                    credit.fault(false, true, false);
                    left.fault(true, false, false);
                    right.fault(false, false, false);
                    LogUtils.getLogger().info("AF_FAULT PASS missing=2 corrupt=2 held=4 debit=7972+27 credit=7973+28 replays=0");
                } else if (done) {
                    left.copied(true);
                    right.copied(false);
                    debit.confirm("ack");
                    credit.confirm("ack");
                    LogUtils.getLogger().info("AF_ACK PASS verify held=2 settled=2 each=8000 replays=0");
                } else {
                    for (var pair : pairs) pair.audit(false, false);
                    LogUtils.getLogger().info("AF_ACK PASS block pairs=4 each=8000");
                }
                DepotRestartGameTest.finish(h, phase);
                return;
            }
            if (done && ResidualReplacement.ENABLED) {
                debit.held(true);
                credit.held(false);
                LogUtils.getLogger().info("AF_REPLACE PASS {} held=2 replacement=27+28 stale=0 drops=0", phase);
                DepotRestartGameTest.finish(h, phase);
                return;
            }
            for (var pair : pairs) {
                h.assertTrue(!pair.reconcile(), "Unexpected replay");
                pair.audit(done, done);
            }
            LogUtils.getLogger().info("AF_SPLIT PASS {} pairs=2 each=8000 target={} replays=0", phase, done ? 28 : 27);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
