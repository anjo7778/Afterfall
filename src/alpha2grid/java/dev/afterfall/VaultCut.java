package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.event.level.BlockDropsEvent;

/** Isolated journal and controller share one chunk. The locked recipient occupies another. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class VaultCut {
    private static final String BANK = "createaddition:modular_accumulator";
    private static final BlockPos FIRST = new BlockPos(312, 72, 8);
    private final ServerLevel level;
    private final BlockPos source;
    private final BlockPos vault;
    private final BlockPos store;
    private final int amount;

    private VaultCut(ServerLevel world, BlockPos from) {
        level = world;
        source = from;
        vault = source.east(32);
        store = source.east(3);
        amount = source.equals(FIRST) ? 4093 : 4095;
    }

    private static void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("AF_VAULT " + why);
    }

    private BarrelBlockEntity box() { return (BarrelBlockEntity) level.getBlockEntity(store); }
    private CompoundTag order() { return box().getPersistentData(); }
    private ModularAccumulatorBlockEntity entity(BlockPos p) {
        return (ModularAccumulatorBlockEntity) level.getBlockEntity(p);
    }
    private AuditAccumulatorStorage energy(BlockPos p) { return (AuditAccumulatorStorage) entity(p).getEnergy(); }
    private CompoundTag data(BlockPos p) { return entity(p).getPersistentData(); }
    private IEnergyStorage port(BlockPos p, Direction side) {
        return level.getCapability(Capabilities.EnergyStorage.BLOCK, p, side);
    }

    private void open(boolean seed) {
        for (var pos : new BlockPos[]{source, vault}) {
            level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
            level.getChunkAt(pos);
        }
        if (!seed) return;
        for (var p : new BlockPos[]{source, source.above(), vault, store}) {
            require(level.isEmptyBlock(p), "occupied");
            level.setBlockAndUpdate(p, p.equals(store) ? Blocks.BARREL.defaultBlockState() : WaterRig.state(BANK));
        }
        box().setItem(0, new ItemStack(Items.GOLD_INGOT, 3));
    }

    private void prepare() {
        var upper = port(source.above(), Direction.NORTH);
        require(upper.getMaxEnergyStored() == 4000000 && upper.receiveEnergy(amount, false) == amount
                && energy(source).prepareSplit(entity(source.above())), "prepare");
        var id = UUID.randomUUID();
        order().putUUID("Id", id);
        order().putInt("Amount", amount);
        order().putLong("To", vault.asLong());
        order().putString("Stage", "reserved");
        box().setChanged();
        for (var p : new BlockPos[]{source, source.above(), vault}) {
            data(p).putUUID("Installed", id);
            data(p).putLong("HeldSplit", source.asLong());
            entity(p).setChanged();
        }
    }

    private boolean matches(BlockPos p, UUID token) {
        if (!level.hasChunkAt(p) || !(level.getBlockEntity(p) instanceof ModularAccumulatorBlockEntity)) return false;
        var d = data(p);
        return d.hasUUID("Installed") && token.equals(d.getUUID("Installed"))
                && d.contains("HeldSplit", 4) && d.getLong("HeldSplit") == source.asLong();
    }

    private boolean bound(UUID token) {
        return order().hasUUID("Id") && token.equals(order().getUUID("Id"))
                && order().getInt("Amount") == amount && order().getLong("To") == vault.asLong()
                && matches(source.above(), token) && matches(vault, token);
    }

    private boolean validCredit() {
        return data(vault).getInt("Applied") == amount && energy(vault).getEnergyStored() == amount;
    }

    private boolean credit(UUID token) {
        if (!bound(token) || !"removed".equals(order().getString("Stage")) || !level.isEmptyBlock(source)
                || energy(source.above()).getEnergyStored() != 0 || data(vault).contains("Applied")
                || energy(vault).getEnergyStored() != 0) return false;
        return energy(vault).recover(token, amount);
    }

    @SubscribeEvent
    public static void remove(BlockDropsEvent event) {
        var pos = event.getPos();
        if (!"true".equals(System.getenv("AF_VAULT_CUT")) || !(event.getLevel().getServer() instanceof GameTestServer)
                || !(pos.equals(FIRST) || pos.equals(FIRST.south(32)))) return;
        var lane = new VaultCut(event.getLevel(), pos);
        var id = lane.order().getUUID("Id");
        require(lane.bound(id) && lane.matches(pos, id) && lane.entity(pos) == event.getBlockEntity()
                && "reserved".equals(lane.order().getString("Stage")) && event.getDrops().size() == 1
                && ItemStack.matches(event.getDrops().getFirst().getItem(), new ItemStack(WaterRig.state(BANK).getBlock()))
                && lane.box().getItem(1).isEmpty(), "unexpected source or drop");
        if (!lane.validCredit()) require(lane.energy(lane.vault).recover(id, lane.amount), "first credit");
        require(lane.validCredit() && lane.energy(pos).retireHeld(id, lane.amount), "source debit");
        lane.box().setItem(1, event.getDrops().getFirst().getItem().copy());
        event.getDrops().clear();
        lane.order().putString("Stage", "removed");
        lane.box().setChanged();
    }

    private boolean retire(UUID id) {
        if (!bound(id) || !matches(source, id) || !"reserved".equals(order().getString("Stage"))
                || energy(source).getEnergyStored() != amount || !entity(source).isController()
                || energy(source) != energy(source.above()) || !(validCredit()
                || (!data(vault).contains("Applied") && energy(vault).getEnergyStored() == 0))) return false;
        var old = port(source, Direction.WEST);
        require(level.destroyBlock(source, true) && old.extractEnergy(amount, false) == 0
                && old.receiveEnergy(1, false) == 0, "detached access");
        return true;
    }

    private void startup() {
        // Treat absent ports as unavailable. Probe every exposed face even before the pair converges.
        for (var pos : new BlockPos[]{source, source.above(), vault}) {
            if (!level.hasChunkAt(pos) || level.isEmptyBlock(pos)) continue;
            for (int i = 0; i < 7; i++) {
                var handle = port(pos, i == 6 ? null : Direction.values()[i]);
                if (handle == null) continue;
                require(handle instanceof SectionPort && handle.extractEnergy(1, true) == 0
                        && handle.extractEnergy(1, false) == 0 && handle.receiveEnergy(1, false) == 0,
                        "startup access " + pos);
            }
        }
    }

    private void blocked(BlockPos p) {
        for (int i = 0; i < 7; i++) {
            var handle = port(p, i == 6 ? null : Direction.values()[i]);
            require(handle instanceof SectionPort && handle.extractEnergy(1, true) == 0
                    && handle.extractEnergy(1, false) == 0 && handle.receiveEnergy(1, false) == 0, "unlocked");
        }
    }

    private void check(boolean removed, boolean paid) {
        UUID id = order().getUUID("Id");
        require(bound(id) && (removed ? "removed" : "reserved").equals(order().getString("Stage"))
                && ItemStack.matches(box().getItem(0), new ItemStack(Items.GOLD_INGOT, 3))
                && ItemStack.matches(box().getItem(1), removed ? new ItemStack(WaterRig.state(BANK).getBlock()) : ItemStack.EMPTY)
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(source).inflate(5)).isEmpty(), "journal");
        if (!removed && !level.isEmptyBlock(source)) {
            LogUtils.getLogger().info("AF_VAULT live {} control={}/{} lower={} upper={} same={} lowerBound={} upperBound={} bank={} applied={}",
                    amount, entity(source).isController(), entity(source.above()).isController(),
                    energy(source).getEnergyStored(), energy(source.above()).getEnergyStored(),
                    energy(source) == energy(source.above()), matches(source, id), matches(source.above(), id),
                    energy(vault).getEnergyStored(), data(vault).getInt("Applied"));
        }
        require((removed ? level.isEmptyBlock(source) && port(source, Direction.NORTH) == null
                : matches(source, id) && entity(source).isController() && energy(source) == energy(source.above()))
                && energy(source.above()).getEnergyStored() == (removed ? 0 : amount)
                && (paid ? validCredit() : !data(vault).contains("Applied") && energy(vault).getEnergyStored() == 0),
                "image " + amount + " expected removed=" + removed + " paid=" + paid
                        + " source=" + energy(source.above()).getEnergyStored() + " bank=" + energy(vault).getEnergyStored());
        if (!removed) blocked(source);
        blocked(source.above());
        blocked(vault);
        var wrong = UUID.randomUUID();
        require(!retire(wrong) && !credit(wrong), "foreign claim");
    }

    private void resolve() {
        var id = order().getUUID("Id");
        if (level.isEmptyBlock(source)) {
            if (!validCredit()) require(credit(id), "missing credit");
        } else require(validCredit() && retire(id), "missing retirement");
        require(!credit(id) && !retire(id) && !energy(vault).recover(id, amount), "replay");
        check(true, true);
    }

    private void flush() {
        for (long t : level.getForcedChunks().toLongArray())
            level.setChunkForced(ChunkPos.getX(t), ChunkPos.getZ(t), false);
        require(level.getServer().saveEverything(true, true, true), "flush");
    }

    private static void cut(String phase, int code) {
        System.err.println("AF_BANK cut " + phase + " exit=" + code);
        System.err.flush();
        Runtime.getRuntime().halt(code);
    }

    static void run(GameTestHelper h) {
        var level = h.getLevel();
        require(level.getServer() instanceof GameTestServer && "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT"))
                && "true".equals(System.getenv("GITHUB_ACTIONS")), "hosted only");
        String phase = System.getenv("AF_BANK_PHASE");
        var a = new VaultCut(level, FIRST);
        var b = new VaultCut(level, FIRST.south(32));
        boolean seed = phase.equals("split");
        a.open(seed);
        b.open(seed);
        int[] probes = {0};
        if (!seed) {
            for (int tick = 1; tick < 340; tick++) {
                h.runAtTickTime(tick, () -> {
                    a.startup();
                    b.startup();
                    probes[0]++;
                });
            }
        }
        h.runAtTickTime(340, () -> {
            if (!seed) {
                require(probes[0] == 339, "missing startup probes");
                LogUtils.getLogger().info("AF_VAULT guarded {} ticks={}", phase, probes[0]);
            }
            switch (phase) {
                case "split" -> {
                    a.prepare();
                    b.prepare();
                    a.check(false, false);
                    b.check(false, false);
                    a.flush();
                    require(a.retire(a.order().getUUID("Id")) && b.retire(b.order().getUUID("Id")), "removal");
                    a.check(true, true);
                    b.check(true, true);
                    // Fault injection: omit one dirty chunk per lane from this save.
                    level.getChunkAt(a.vault).setUnsaved(false);
                    level.getChunkAt(b.source).setUnsaved(false);
                    a.flush();
                    cut(phase, 86);
                }
                case "repair" -> {
                    a.check(true, false);
                    b.check(false, true);
                    LogUtils.getLogger().info("AF_VAULT disk missing=4093 stale=4095");
                    a.resolve();
                    a.flush();
                    b.resolve();
                    cut(phase, 87);
                }
                case "resume" -> {
                    a.check(true, true);
                    b.check(false, true);
                    LogUtils.getLogger().info("AF_VAULT disk repaired=4093 stale=4095");
                }
                case "verify" -> {
                    a.check(true, true);
                    b.check(true, true);
                }
                default -> throw new IllegalStateException("unknown boot");
            }
            a.resolve();
            b.resolve();
            a.flush();
            LogUtils.getLogger().info("AF_GRID PASS 2 vault {} held=8188 drawn=0", phase);
            h.succeed();
        });
    }
}
