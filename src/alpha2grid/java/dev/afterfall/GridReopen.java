package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Near-capacity transfers in separate chunks. Only the disposable two-boot launcher sets gridPass. */
@GameTestHolder("afterfall_grid")
public final class GridReopen {
    private static final int PASS = Integer.getInteger("afterfall.gridPass", 0);
    private static final int[] FE = {60, 256, 257};
    private static int ticks;
    private static boolean done;

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private static BlockPos source(int i) {
        return new BlockPos(i < 3 ? 271 : 239, -56, (i % 3 - 1) * 16 + 8);
    }

    private static IEnergyStorage port(ServerLevel level, BlockPos p) {
        var handle = level.getCapability(Capabilities.EnergyStorage.BLOCK, p, Direction.NORTH);
        check(handle != null, "missing bank " + p);
        return handle;
    }

    private static boolean dirty(ServerLevel world, BlockPos p) {
        return world.getChunkAt(p).isUnsaved();
    }

    private static void log(ServerLevel level, String phase, int i) {
        var p = source(i);
        var q = p.east(3);
        LogUtils.getLogger().info("AF_GRID pass={} phase={} row={} tick={} grid={} sink={} dirty={}/{}",
                PASS, phase, i, level.getGameTime(), port(level,p).getEnergyStored(),
                port(level,q).getEnergyStored(), dirty(level,p), dirty(level,q));
    }

    private static void setup(ServerLevel level) {
        for (int i = 0; i < 6; i++) {
            var p = source(i);
            for (var pos : new BlockPos[]{p, p.east(3)}) {
                var cp = new ChunkPos(pos);
                // Tickets are confined to this newly generated trial world and its audit copy.
                if (PASS == 1) level.setChunkForced(cp.x, cp.z, true);
                level.getChunk(cp.x, cp.z);
            }
            if (PASS == 1) {
                check(level.isEmptyBlock(p) && level.isEmptyBlock(p.east(3)), "nonempty test site");
                level.setBlockAndUpdate(p, WaterRig.state("createaddition:modular_accumulator"));
                level.setBlockAndUpdate(p.east(3), WaterRig.state("createaddition:modular_accumulator"));
            }
        }
    }

    private static final int CAP = 2_000_000;
    private static final int OFFER = 5000;

    private static void first(ServerLevel level) {
        if (ticks==10) {
            for (int i=0;i<6;i++) {
                var p=source(i);
                var src=port(level,p);
                var dest=port(level,p.east(3));
                check(dest.getMaxEnergyStored()==CAP && src.receiveEnergy(OFFER,false)==OFFER,"fixture limits");
                // Seed via the public FE port, outside the observed transfer interval.
                int rem=CAP-FE[i%3];
                while(rem>0) {
                    int part=Math.min(rem,OFFER);
                    check(dest.receiveEnergy(part,false)==part,"seed failed");
                    rem-=part;
                }
            }
        }
        if (ticks==40) {
            level.getChunkSource().save(true);
            for (int i=0;i<6;i++) log(level,"checkpoint",i);
        }
        if (ticks==50) {
            for (int i=0;i<6;i++) {
                var p=source(i);
                var q=p.east(3);
                var a=(AuditAccumulatorStorage)port(level,p);
                var b=(AuditAccumulatorStorage)port(level,q);
                int n=FE[i%3], marks=b.creditNotifications;
                check(!dirty(level,p) && !dirty(level,q) && a.getEnergyStored()==OFFER
                        && b.getEnergyStored()==CAP-n && b.creditedFe==CAP-n, "initial "+i);
                for (int j=0;j<2;j++) {
                    check(b.receiveEnergy(Integer.MAX_VALUE,true)==n && b.receiveEnergy(0,false)==0
                            && b.receiveEnergy(OFFER,true)==n && a.extractEnergy(n,true)==n
                            && a.getEnergyStored()==OFFER && b.getEnergyStored()==CAP-n
                            && !dirty(level,p) && !dirty(level,q) && b.creditNotifications==marks,
                            "partial preview "+i);
                }
                // The donor retains the unquoted remainder. Offer the original upper bound.
                int quote=b.receiveEnergy(OFFER,true);
                int paid=a.extractEnergy(quote,false);
                int accepted=b.receiveEnergy(OFFER,false);
                LogUtils.getLogger().info("AF_GRID transfer row={} quote={} paid={} accepted={}",i,quote,paid,accepted);
                check(accepted==paid && paid==n && a.notifiedFe==n && b.creditedFe==CAP
                        && b.creditNotifications==marks+1 && dirty(level,p) && dirty(level,q),
                        "partial execution "+i);
                check(b.receiveEnergy(Integer.MAX_VALUE,false)==0 && b.creditNotifications==marks+1
                        && dirty(level,q) && b.getEnergyStored()==CAP && a.getEnergyStored()==OFFER-n,
                        "full retry cleared mark "+i);
                log(level,"beforeControl",i);
                if(i>=3) level.getBlockEntity(q).setChanged();
            }
        }
        if(ticks==100) {
            for(int i=0;i<6;i++) log(level,"live",i);
            level.getChunkSource().save(true);
            for(int i=0;i<6;i++) {
                var q=source(i).east(3);
                var b=(AuditAccumulatorStorage)port(level,q);
                int marks=b.creditNotifications;
                check(!dirty(level,q) && b.receiveEnergy(OFFER,true)==0 && b.receiveEnergy(OFFER,false)==0
                        && !dirty(level,q) && b.getEnergyStored()==CAP && b.creditNotifications==marks,
                        "full retry after flush "+i);
            }
            done=true;
        }
    }

    private static void reopen(ServerLevel level) {
        boolean ok=true;
        for(int i=0;i<6;i++) {
            var p=source(i);
            var a=(AuditAccumulatorStorage)port(level,p);
            var b=(AuditAccumulatorStorage)port(level,p.east(3));
            int n=FE[i%3], donor=a.getEnergyStored(), dest=b.getEnergyStored();
            log(level,"reopen",i);
            int preview=b.extractEnergy(n,true);
            check(b.getEnergyStored()==dest && b.notifiedFe==0 && b.creditNotifications==0,"reload preview");
            int drawn=b.extractEnergy(n,false);
            LogUtils.getLogger().info("AF_GRID probe row={} drawn={} remaining={}",i,drawn,b.getEnergyStored());
            ok &= donor==OFFER-n && dest==CAP && preview==n && drawn==n
                    && b.getEnergyStored()==CAP-n && b.notifiedFe==n;
        }
        check(ok,"near-full drift");
        done=true;
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 450)
    public static void nearCapacity(GameTestHelper h) {
        var level = h.getLevel();
        check(PASS == 1 || PASS == 2, "missing pass");
        if ("true".equals(System.getenv("AF_VAULT_CUT"))) {
            VaultCut.run(h);
            return;
        }
        if ("true".equals(System.getenv("AF_CHARGED"))) {
            ChargedSections.run(h, PASS);
            return;
        }
        if ("true".equals(System.getenv("AF_SECTIONS"))) {
            BankSections.run(h, PASS);
            return;
        }
        if ("true".equals(System.getenv("AF_BANK_CLAIM"))) {
            new BankClaim(h).run(PASS);
            return;
        }
        if ("true".equals(System.getenv("AF_BANK_REMOVAL"))) {
            new BankRemoval(h).run(PASS);
            return;
        }
        if ("true".equals(System.getenv("AF_HYDRO_RESTART"))) {
            new HydroRestart(h, PASS).run(PASS);
            return;
        }
        if ("true".equals(System.getenv("AF_GRID_REPLACE"))) {
            new GridReplacement(h).run(PASS);
            return;
        }
        setup(level);
        if (PASS == 1) {
            for (int tick : new int[]{10, 40, 50, 100}) {
                h.runAtTickTime(tick, () -> {
                    ticks = tick;
                    first(level);
                });
            }
        } else {
            reopen(level);
        }
        h.runAtTickTime(PASS == 1 ? 101 : 1, () -> {
            check(done, "missing transfer");
            // This single-test world has only fixture and runner tickets. Flush the same
            // cleanup as GameTestRunner before it can seed the next JVM with stale margins.
            for (long ticket : level.getForcedChunks().toLongArray()) {
                level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
            }
            level.getServer().saveEverything(true, true, true);
            LogUtils.getLogger().info("AF_GRID PASS {}", PASS);
            h.succeed();
        });
    }
}
