package dev.afterfall;

import static dev.afterfall.FoodStackHistory.lot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Two isolated single-transfer lanes. Access is fenced during reconciliation. */
@GameTestHolder("afterfall_crash")
public final class FoodCrashGameTest {
    private static final ColdStorageExposure A = new ColdStorageExposure(100, 240, 120, 0);
    private static final ColdStorageExposure B = new ColdStorageExposure(100, 240, 60, 20);
    private static final BlockPos FIRST = new BlockPos(264, 72, 8);
    private static final BlockPos SECOND = FIRST.south(1024);

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty", timeoutTicks = 300)
    public static void crashRecovery(GameTestHelper h) {
        var level = h.getLevel();
        var root = Path.of(System.getenv("RUNNER_TEMP"), "food-crash").toAbsolutePath().normalize();
        h.assertTrue(level.getServer() instanceof GameTestServer && "true".equals(System.getenv("GITHUB_ACTIONS"))
                && "hosted".equals(System.getenv("AF_CRASH_PROFILE"))
                && Path.of("").toAbsolutePath().normalize().equals(root), "Requires isolated hosted GameTest JVM");
        String phase = System.getProperty("afterfall.crashBoot");
        if ("true".equals(System.getenv("AF_INVENTORY"))) {
            h.runAtTickTime(20, () -> InletInventory.run(h, phase, root));
            return;
        }
        if ("true".equals(System.getenv("AF_DRAW"))) {
            h.runAtTickTime(20, () -> InletDraw.run(h, phase, root));
            return;
        }
        if ("true".equals(System.getenv("AF_CONSUMPTION"))) {
            h.runAtTickTime(20, () -> InletConsumption.run(h, phase, root));
            return;
        }
        if ("true".equals(System.getenv("AF_INLET_SPLIT"))) {
            h.runAtTickTime(20, () -> InletSplit.run(h, phase, root));
            return;
        }
        if ("true".equals(System.getenv("AF_BOUNDED"))) {
            var trial = new BoundedCustody(h, phase.equals("split"));
            h.runAtTickTime(20, () -> trial.run(phase, root));
            return;
        }
        if ("true".equals(System.getenv("AF_CUSTODY"))) {
            HeldCustody.run(h, phase, root);
            return;
        }
        if ("true".equals(System.getenv("AF_CHANGED_TARGET"))) {
            ChangedDestination.run(h, phase, root);
            return;
        }
        var first = new Lane(h, FIRST);
        var second = new Lane(h, SECOND);
        first.open(phase.equals("split"));
        second.open(phase.equals("split"));
        h.runAtTickTime(20, () -> {
            switch (phase) {
                case "split" -> {
                    first.check(true, false);
                    second.check(true, false);
                    flush(h); // Both intents and the staged items are durable.
                    first.release();
                    second.receive();
                    first.check(false, false);
                    second.check(true, true);
                    flush(h); // Persist opposite halves in separate chunks.
                    first.receive();
                    second.release();
                    first.check(false, true);
                    second.check(false, true);
                    cut(root, phase, 86);
                }
                case "repair" -> {
                    // The unsaved changes must actually be missing from the reopened world.
                    first.check(false, false);
                    second.check(true, true);
                    System.out.println("AF_CRASH disk sourceFirst=130 destinationFirst=140");
                    first.recover();
                    first.check(false, true);
                    flush(h);
                    second.recover();
                    second.check(false, true);
                    cut(root, phase, 87);
                }
                case "resume" -> {
                    first.check(false, true);
                    second.check(true, true);
                    System.out.println("AF_CRASH disk repaired=135 pendingDuplicate=140");
                    complete(h, phase, first, second);
                }
                case "verify" -> {
                    first.check(false, true);
                    second.check(false, true);
                    complete(h, phase, first, second);
                }
                default -> throw new IllegalArgumentException(phase);
            }
        });
    }

    private static void complete(GameTestHelper h, String phase, Lane... lanes) {
        for (var lane : lanes) {
            lane.recover();
            lane.recover();
            lane.check(false, true);
        }
        flush(h);
        com.mojang.logging.LogUtils.getLogger().info("AF_CRASH PASS {} each A=68 B=67 drops=0", phase);
        h.succeed();
    }

    static void flush(GameTestHelper h) {
        var level = h.getLevel();
        for (long ticket : level.getForcedChunks().toLongArray())
            level.setChunkForced(ChunkPos.getX(ticket), ChunkPos.getZ(ticket), false);
        level.getServer().saveEverything(true, true, true);
    }

    static void cut(Path root, String phase, int code) {
        try {
            Files.writeString(root.resolve("cut-" + phase), phase, StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        // Deliberately bypass shutdown hooks in this disposable test JVM only.
        Runtime.getRuntime().halt(code);
    }

    private static final class Lane {
        private final GameTestHelper h;
        private final BlockPos pos;
        private BarrelBlockEntity sender;
        private BarrelBlockEntity receiver;

        Lane(GameTestHelper h, BlockPos pos) {
            this.h = h;
            this.pos = pos;
        }

        private BarrelBlockEntity openBarrel(BlockPos at, boolean seed) {
            var level = h.getLevel();
            level.setChunkForced(at.getX() >> 4, at.getZ() >> 4, true);
            level.getChunkAt(at);
            if (seed) {
                h.assertTrue(level.isEmptyBlock(at), "Dirty profile");
                level.setBlockAndUpdate(at, Blocks.BARREL.defaultBlockState());
            }
            h.assertTrue(level.getBlockEntity(at) instanceof BarrelBlockEntity, "Missing barrel " + at);
            return (BarrelBlockEntity) level.getBlockEntity(at);
        }

        void open(boolean seed) {
            sender = openBarrel(pos, seed);
            receiver = openBarrel(pos.east(1024), seed);
            if (!seed) return;
            sender.setItem(0, lot(4, A));
            sender.setItem(1, lot(3, B));
            sender.setItem(2, lot(3, A));
            sender.setItem(3, lot(2, B));
            receiver.setItem(0, lot(61, A));
            receiver.setItem(1, lot(62, B));
            var intent = sender.getPersistentData();
            var target = receiver.getPersistentData();
            UUID installation = UUID.randomUUID();
            intent.putUUID("Destination", installation);
            intent.putUUID("Transfer", UUID.randomUUID());
            intent.putString("State", "pending");
            for (int i = 0; i < 2; i++)
                intent.put("Cargo" + i, sender.getItem(2 + i).save(h.getLevel().registryAccess()));
            target.putUUID("Installation", installation);
            target.putString("State", "unused");
            sender.setChanged();
            receiver.setChanged();
        }

        private ItemStack cargo(int i) {
            return ItemStack.parseOptional(h.getLevel().registryAccess(),
                    sender.getPersistentData().getCompound("Cargo" + i));
        }

        void release() {
            sender.setItem(2, ItemStack.EMPTY);
            sender.setItem(3, ItemStack.EMPTY);
            sender.getPersistentData().putString("State", "released");
            sender.setChanged();
        }

        void receive() {
            var target = receiver.getPersistentData();
            h.assertTrue(target.getString("State").equals("unused") && !target.contains("Receipt"), "No free receipt");
            for (int i = 0; i < 2; i++) {
                var existing = receiver.getItem(i);
                var incoming = cargo(i);
                h.assertTrue(ItemStack.isSameItemSameComponents(existing, incoming)
                        && existing.getCount() + incoming.getCount() <= existing.getMaxStackSize(), "Unsafe merge");
            }
            for (int i = 0; i < 2; i++) receiver.getItem(i).grow(cargo(i).getCount());
            target.putUUID("Receipt", sender.getPersistentData().getUUID("Transfer"));
            target.putString("State", "received");
            receiver.setChanged();
        }

        void recover() {
            boolean pending = sender.getPersistentData().getString("State").equals("pending");
            boolean received = receiver.getPersistentData().getString("State").equals("received");
            check(pending, received);
            if (!received) receive();
            if (pending) release();
        }

        void check(boolean pending, boolean received) {
            var intent = sender.getPersistentData();
            var target = receiver.getPersistentData();
            h.assertTrue(intent.getUUID("Destination").equals(target.getUUID("Installation"))
                    && intent.hasUUID("Transfer") && intent.getString("State").equals(pending ? "pending" : "released")
                    && target.getString("State").equals(received ? "received" : "unused")
                    && (received ? intent.getUUID("Transfer").equals(target.getUUID("Receipt")) : !target.contains("Receipt"))
                    && ItemStack.matches(cargo(0), lot(3, A)) && ItemStack.matches(cargo(1), lot(2, B)), "Invalid journal");
            inventory(sender, lot(4, A), lot(3, B), pending ? lot(3, A) : ItemStack.EMPTY,
                    pending ? lot(2, B) : ItemStack.EMPTY);
            inventory(receiver, lot(received ? 64 : 61, A), lot(received ? 64 : 62, B));
        }

        private void inventory(BarrelBlockEntity barrel, ItemStack... expected) {
            var at = barrel.getBlockPos();
            h.assertTrue(h.getLevel().getBlockEntity(at) == barrel && barrel.getContainerSize() == 27
                    && h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(at).inflate(5)).isEmpty(), "Spill or unload");
            for (int i = 0; i < 27; i++)
                h.assertTrue(ItemStack.matches(i < expected.length ? expected[i] : ItemStack.EMPTY, barrel.getItem(i)),
                        "Unexpected saved stock at " + at + " slot " + i);
        }
    }
}
