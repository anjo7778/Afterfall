package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.mrh0.createaddition.blocks.modular_accumulator.ModularAccumulatorBlockEntity;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import net.neoforged.neoforge.event.level.BlockDropsEvent;

/** Disposable single-block battery custody. No charge or placement NBT on the carrier. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class BankClaim {
    static final BlockPos STORE = new BlockPos(264, 72, 8);
    private static final String BANK = "createaddition:modular_accumulator";
    private final GameTestHelper h;

    BankClaim(GameTestHelper helper) { h = helper; }

    static BlockPos source(int lane) { return STORE.south(5).east(lane * 16); }
    static BlockPos target(int lane) { return STORE.north("true".equals(System.getenv("AF_BANK_CRASH")) ? 21 : 5).east(lane * 16); }
    private static ItemStack ticket(UUID id) {
        var item = new ItemStack(WaterRig.state(BANK).getBlock());
        var tag = new CompoundTag();
        tag.putUUID("Claim", id);
        item.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return item;
    }

    @SubscribeEvent
    public static void onDrop(BlockDropsEvent event) {
        if (!"true".equals(System.getenv("AF_BANK_CLAIM"))
                || !(event.getLevel().getServer() instanceof GameTestServer)) return;
        int lane = source(0).equals(event.getPos()) ? 0 : source(1).equals(event.getPos()) ? 1 : -1;
        if (lane < 0 || !(event.getBlockEntity() instanceof ModularAccumulatorBlockEntity bank)) return;
        var box = (BarrelBlockEntity) event.getLevel().getBlockEntity(STORE);
        var data = box.getPersistentData();
        var original = new ItemStack(WaterRig.state(BANK).getBlock());
        if (data.contains("Lane" + lane) || event.getDrops().size() != 1
                || !ItemStack.matches(original, event.getDrops().getFirst().getItem()))
            throw new IllegalStateException("Unrecognized bank removal");
        var record = new CompoundTag();
        UUID id = UUID.randomUUID();
        record.putUUID("Claim", id);
        record.putLong("Source", source(lane).asLong());
        record.putLong("Target", target(lane).asLong());
        record.putInt("Charge", bank.getEnergy().getEnergyStored());
        record.putString("State", "held");
        data.put("Lane" + lane, record);
        box.setChanged();
        event.getDrops().getFirst().setItem(ticket(id));
    }

    BarrelBlockEntity box() { return (BarrelBlockEntity) h.getLevel().getBlockEntity(STORE); }
    CompoundTag record(int lane) { return box().getPersistentData().getCompound("Lane" + lane); }
    ItemStack slip(int lane) { return ticket(record(lane).getUUID("Claim")); }
    IEnergyStorage port(BlockPos pos) {
        return h.getLevel().getCapability(Capabilities.EnergyStorage.BLOCK, pos, Direction.NORTH);
    }

    boolean claim(int lane, ItemStack presented, BlockPos pos) {
        var level = h.getLevel();
        var r = record(lane);
        if (!"held".equals(r.getString("State")) || !r.hasUUID("Claim")
                || !ItemStack.matches(slip(lane), presented) || !ItemStack.matches(presented, box().getItem(lane))
                || r.getLong("Target") != pos.asLong() || !target(lane).equals(pos)
                || r.getLong("Source") != source(lane).asLong() || !level.hasChunkAt(source(lane))
                || !level.isEmptyBlock(source(lane)) || !level.hasChunkAt(pos) || !level.isEmptyBlock(pos)
                || r.getInt("Charge") <= 0 || r.getInt("Charge") > 5000) return false;
        r.putString("State", "pending");
        box().removeItem(lane, 1);
        box().setChanged();
        if (!level.setBlockAndUpdate(pos, WaterRig.state(BANK))) return false;
        var entity = level.getBlockEntity(pos);
        entity.getPersistentData().putUUID("Installed", r.getUUID("Claim"));
        entity.setChanged();
        return true;
    }

    private boolean restore(int lane) {
        var pos = target(lane);
        var r = record(lane);
        if (!"pending".equals(r.getString("State")) || !box().getItem(lane).isEmpty()
                || !h.getLevel().hasChunkAt(pos) || !h.getLevel().isEmptyBlock(source(lane))
                || !(h.getLevel().getBlockEntity(pos) instanceof ModularAccumulatorBlockEntity bank)
                || !bank.getPersistentData().hasUUID("Installed")
                || !r.getUUID("Claim").equals(bank.getPersistentData().getUUID("Installed"))) return false;
        var handle = port(pos);
        int amount = r.getInt("Charge");
        if (handle == null || amount <= 0 || amount > 5000 || handle.getEnergyStored() != 0
                || handle.receiveEnergy(amount, true) != amount) return false;
        r.putString("State", "applying");
        box().setChanged();
        h.assertTrue(handle.receiveEnergy(amount, false) == amount, "Short recovery");
        r.putInt("Charge", 0);
        r.putString("State", "spent");
        box().setChanged();
        return true;
    }

    void remove(int lane, int amount) {
        var level = h.getLevel();
        var pos = source(lane);
        var stale = port(pos);
        h.assertTrue(stale.receiveEnergy(amount, false) == amount && level.destroyBlock(pos, true)
                && !level.destroyBlock(pos, true) && port(pos) == null, "Removal");
        var items = level.getEntitiesOfClass(ItemEntity.class, new AABB(pos).inflate(3));
        h.assertTrue(items.size() == 1 && ItemStack.matches(slip(lane), items.getFirst().getItem())
                && record(lane).getInt("Charge") == amount, "Carrier mismatch " + record(lane).getInt("Charge"));
        box().setItem(lane, items.getFirst().getItem().copy());
        items.getFirst().discard();
        box().setChanged();
        h.assertTrue(stale.extractEnergy(amount, true) == 0 && stale.extractEnergy(amount, false) == 0
                && stale.receiveEnergy(10, false) == 0, "Orphan power");
    }

    void start(int lane) {
        var copy = slip(lane);
        h.assertTrue(!claim(lane, slip(1 - lane), target(lane)) && !claim(lane, copy, STORE)
                && claim(lane, copy, target(lane)) && !claim(lane, copy, target(lane))
                && !claim(lane, copy, source(lane)), "Wrong carrier or replay");
    }

    private void finish(int pass) {
        var level = h.getLevel();
        h.assertTrue(ItemStack.matches(box().getItem(2), new ItemStack(Items.GOLD_INGOT, 3))
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(STORE).inflate(23)).isEmpty(), "Spill or inventory");
        for (int lane = 0; lane < 2; lane++) {
            h.assertTrue(level.isEmptyBlock(source(lane)) && port(source(lane)) == null, "Old port reappeared");
            if (pass == 1 && lane == 1) {
                h.assertTrue(record(1).getInt("Charge") == 257 && ItemStack.matches(slip(1), box().getItem(1))
                        && level.isEmptyBlock(target(1)), "Pending stock");
                continue;
            }
            int amount = lane == 0 ? 512 : 257;
            var bank = port(target(lane));
            h.assertTrue("spent".equals(record(lane).getString("State")) && record(lane).getInt("Charge") == 0
                    && box().getItem(lane).isEmpty() && !restore(lane) && !claim(lane, slip(lane), target(lane))
                    && bank.getEnergyStored() == amount, "Duplicate credit");
            if (pass == 2) h.assertTrue(bank.extractEnergy(1000, false) == amount && bank.extractEnergy(1, false) == 0
                    && !restore(lane) && bank.getEnergyStored() == 0, "Repeated withdrawal");
        }
        for (long ticket : level.getForcedChunks().toLongArray())
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        level.getServer().saveEverything(true, true, true);
        LogUtils.getLogger().info("AF_GRID PASS {} custody supplied=769 held={} drawn={}", pass,
                pass == 1 ? 257 : 0, pass == 1 ? 0 : 769);
        h.succeed();
    }

    void run(int pass) {
        if ("true".equals(System.getenv("AF_BANK_CRASH"))) {
            new BankCrash(h, this).run();
            return;
        }
        var level = h.getLevel();
        for (int lane = 0; lane < 2; lane++) {
            var pos = source(lane);
            level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
            level.getChunkAt(pos);
            if (pass == 1) {
                h.assertTrue(level.isEmptyBlock(pos), "Dirty site");
                level.setBlockAndUpdate(pos, WaterRig.state(BANK));
            }
        }
        if (pass == 1) {
            h.assertTrue(level.isEmptyBlock(STORE), "Occupied store");
            level.setBlockAndUpdate(STORE, Blocks.BARREL.defaultBlockState());
            box().setItem(2, new ItemStack(Items.GOLD_INGOT, 3));
            h.runAtTickTime(340, () -> {
                remove(0, 512);
                remove(1, 257);
                start(0);
            });
        } else h.runAtTickTime(80, () -> {
            h.assertTrue(!claim(0, slip(0), target(0)) && !restore(0)
                    && port(source(0)) == null && port(source(1)) == null, "Cold replay");
            start(1);
        });
        h.runAtTickTime(pass == 1 ? 390 : 130, () -> {
            h.assertTrue(restore(pass - 1), "Recovery refused");
            finish(pass);
        });
    }
}
