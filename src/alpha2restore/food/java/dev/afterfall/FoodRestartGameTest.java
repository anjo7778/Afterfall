package dev.afterfall;

import static dev.afterfall.ColdStorageExposure.Condition.*;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real inventory and signal, synthetic temperature observations. No spoilage or freshness edits. */
@GameTestHolder("afterfall_food")
public final class FoodRestartGameTest {
    private static final BlockPos STORE = new BlockPos(264, 72, 8);
    private static final BlockPos POWER = STORE.east();

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void foodHistory(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "Isolated server only");
        if ("true".equals(System.getenv("AF_FOOD_FRIDGE"))) {
            new FridgeGameCheck(h).run(System.getProperty("afterfall.foodBoot"));
            return;
        }
        if ("true".equals(System.getenv("AF_FOOD_TRANSIT"))) {
            new TransitFoodTransfer(h).run(System.getProperty("afterfall.foodBoot"));
            return;
        }
        if ("true".equals(System.getenv("AF_FOOD_PARTIAL"))) {
            PartialFoodTransfer.run(h, System.getProperty("afterfall.foodBoot"));
            return;
        }
        if ("true".equals(System.getenv("AF_FOOD_STACK"))) {
            FoodStackHistory.run(h, System.getProperty("afterfall.foodBoot"));
            return;
        }
        if ("true".equals(System.getenv("AF_FOOD_SPLIT"))) {
            FoodTransfer.run(h, System.getProperty("afterfall.foodBoot"));
            return;
        }
        level.setChunkForced(STORE.getX() >> 4, STORE.getZ() >> 4, true);
        level.getChunkAt(STORE);
        String phase = System.getProperty("afterfall.foodBoot");
        if ("outage".equals(phase)) {
            h.assertTrue(level.isEmptyBlock(STORE) && level.isEmptyBlock(POWER), "Dirty profile");
            level.setBlockAndUpdate(STORE, Blocks.BARREL.defaultBlockState());
            level.setBlockAndUpdate(POWER, Blocks.REDSTONE_BLOCK.defaultBlockState());
            var store = (BarrelBlockEntity) level.getBlockEntity(STORE);
            store.setItem(0, batch(7, "A"));
            store.setItem(26, batch(3, "B"));
            save(store, ColdStorageExposure.start(level.getGameTime()));
        }
        var store = (BarrelBlockEntity) level.getBlockEntity(STORE);
        h.assertTrue(store != null, "Missing food storage");
        long base = level.getGameTime();
        switch (phase) {
            case "outage" -> {
                h.runAtTickTime(20, () -> {
                    stock(h, store, true);
                    level.removeBlock(POWER, false);
                });
                h.runAtTickTime(40, () -> {
                    stock(h, store, false);
                    save(store, read(store).observe(base, level.getGameTime(), COLD));
                });
                h.runAtTickTime(80, () -> {
                    var x = read(store);
                    x = x.observe(x.throughTick(), level.getGameTime(), WARM);
                    h.assertTrue(x.coldTicks() > 20 && x.warmTicks() == 40 && x.unknownTicks() == 0, "Outage");
                    save(store, x);
                    finish(h, store, phase, false);
                });
            }
            case "return" -> {
                var prior = read(store);
                h.assertTrue(prior.warmTicks() == 40 && prior.unknownTicks() == 0 && prior.coldTicks() > 20,
                        "Forgot outage");
                // GameTestServer can restart its synthetic clock behind the saved observation.
                long catchUp = Math.max(0L, prior.throughTick() - base);
                LogUtils.getLogger().info("AF_FOOD restart base={} prior={} catchUp={}", base, prior, catchUp);
                h.assertTrue(catchUp < 180, "Unexpected server clock rollback");
                if (catchUp > 0) {
                    h.assertTrue(prior.equals(prior.observe(base, prior.throughTick(), WARM)), "Rollback replay");
                }
                h.runAtTickTime(catchUp + 20, () -> {
                    stock(h, store, false);
                    level.setBlockAndUpdate(POWER, Blocks.REDSTONE_BLOCK.defaultBlockState());
                    stock(h, store, true);
                    h.assertTrue(prior.equals(read(store)), "Power rewrote history");
                });
                h.runAtTickTime(catchUp + 60, () -> {
                    stock(h, store, true);
                    long now = level.getGameTime();
                    var x = read(store).observe(now - 40, now, WARM);
                    h.assertTrue(x.warmTicks() == 80 && x.coldTicks() == prior.coldTicks()
                            && x.unknownTicks() == now - 40 - prior.throughTick() && x.unknownTicks() >= 20,
                            "Unobserved interval or powered warm delay lost: " + x + " prior=" + prior);
                    save(store, x);
                });
                h.runAtTickTime(catchUp + 100, () -> {
                    var x = read(store);
                    x = x.observe(x.throughTick(), level.getGameTime(), COLD);
                    h.assertTrue(x.coldTicks() == prior.coldTicks() + 40 && x.warmTicks() == 80, "Recovery");
                    save(store, x);
                    finish(h, store, phase, true);
                });
            }
            case "verify" -> {
                var prior = read(store);
                h.assertTrue(prior.warmTicks() == 80 && prior.coldTicks() > 60 && prior.unknownTicks() >= 20,
                        "Recovery lost during save");
                h.runAtTickTime(80, () -> {
                    var x = read(store);
                    h.assertTrue(prior.equals(x) && x.equals(x.observe(x.startTick(), x.throughTick(), WARM))
                            && x.equals(x.observe(x.startTick(), x.throughTick(), COLD)), "Repeated aging");
                    finish(h, store, phase, true);
                });
            }
            default -> throw new IllegalArgumentException(phase);
        }
    }

    private static ItemStack batch(int count, String name) {
        var stack = new ItemStack(Items.BEEF, count);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    private static void stock(GameTestHelper h, BarrelBlockEntity store, boolean powered) {
        var level = h.getLevel();
        h.assertTrue(level.getBlockEntity(STORE) == store && level.hasNeighborSignal(STORE) == powered
                && level.getEntitiesOfClass(ItemEntity.class, new AABB(STORE).inflate(6)).isEmpty(), "Power or spill");
        for (int i = 0; i < store.getContainerSize(); i++) {
            var expected = i == 0 ? batch(7, "A") : i == 26 ? batch(3, "B") : ItemStack.EMPTY;
            h.assertTrue(ItemStack.matches(expected, store.getItem(i)), "Changed food at " + i);
        }
    }

    static void save(BarrelBlockEntity store, ColdStorageExposure x) {
        store.getPersistentData().putLongArray("Exposure", new long[]{x.startTick(), x.throughTick(),
                x.warmTicks(), x.unknownTicks()});
        store.setChanged();
    }

    static ColdStorageExposure read(BarrelBlockEntity store) {
        long[] data = store.getPersistentData().getLongArray("Exposure");
        if (data.length != 4) throw new IllegalStateException("Missing exposure");
        return new ColdStorageExposure(data[0], data[1], data[2], data[3]);
    }

    private static void finish(GameTestHelper h, BarrelBlockEntity store, String phase, boolean powered) {
        stock(h, store, powered);
        var level = h.getLevel();
        for (long ticket : level.getForcedChunks().toLongArray())
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        level.getServer().saveEverything(true, true, true);
        LogUtils.getLogger().info("AF_FOOD PASS {} power={} stock=7+3 drops=0 {}", phase, powered, read(store));
        h.succeed();
    }
}
