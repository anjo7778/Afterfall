package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.mechanicalArm.ArmBlockEntity;
import com.simibubi.create.content.kinetics.mechanicalArm.ArmInteractionPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/** A second distinct item is queued while a loaded arm is locked across restart. */
final class QueuedArm {
    private static final BlockPos ARM = new BlockPos(264, 72, 8);
    private static final BlockPos FROM = ARM.west(2);
    private static final BlockPos TO = ARM.north(2);
    private static final BlockPos STORE = ARM.west(4);
    private static final BlockPos DRIVE = ARM.east().below();
    private final GameTestHelper h;
    private final ItemStack payload = new ItemStack(Items.IRON_NUGGET);
    private final ItemStack blocker = new ItemStack(Items.STONE, 64);
    private static final BlockPos LOCK = ARM.west();
    private final ItemStack second = new ItemStack(Items.GOLD_NUGGET);
    private boolean obstructed;
    private boolean collected;

    QueuedArm(GameTestHelper helper) { h = helper; }

    void run(String phase) {
        boolean window = ArmWindow.ENABLED;
        if (window) h.assertTrue(ArmDrain.ENABLED, "Requires delayed unlock");
        switch (phase) {
            case "block" -> {
                install();
                for (int t = 1; t < 900; t++) h.runAtTickTime(t, this::intercept);
                h.runAtTickTime(850, () -> {
                    h.assertTrue(obstructed, "No outbound movement " + state().getString("Phase") + " rpm=" + arm().getSpeed());
                    audit(false);
                });
            }
            case "settle" -> {
                h.assertTrue(window, "Unexpected extra boot");
                h.runAtTickTime(50, () -> audit(false));
                h.runAtTickTime(160, () -> {
                    audit(false);
                    move(TO, STORE);
                });
                h.runAtTickTime(780, this::awaitCollection);
            }
            case "release" -> {
                if (window) {
                    awaitCollection();
                    h.runAtTickTime(50, this::awaitCollection);
                    h.runAtTickTime(160, () -> {
                        awaitCollection();
                        trace("reloaded");
                        collectFirst();
                    });
                    h.runAtTickTime(920, () -> audit(true));
                    break;
                }
                h.runAtTickTime(50, () -> audit(false));
                h.runAtTickTime(160, () -> {
                    audit(false);
                    move(TO, STORE);
                    trace("free");
                    if (!ArmDrain.ENABLED) unlock();
                });
                for (int t = 161; t < 910; t++) h.runAtTickTime(t, this::collectFirst);
                h.runAtTickTime(920, () -> audit(true));
            }
            case "verify" -> h.runAtTickTime(60, () -> audit(true));
            default -> throw new IllegalArgumentException(phase);
        }
        for (int t = 1; t < 940; t++) h.runAtTickTime(t, () -> {
            conserve();
            if (ArmWindow.mustStayLocked(phase, obstructed, collected))
                checkLock();
        });
        h.runAtTickTime(940, () -> {
            if (window) {
                if (phase.equals("settle")) awaitCollection();
                else audit(!phase.equals("block"));
                trace(phase);
                LogUtils.getLogger().info("AF_WINDOW PASS {} gold=1 iron=1 stone=64 drops=0", phase);
                DepotRestartGameTest.finish(h, phase);
                return;
            }
            boolean done = !phase.equals("block");
            audit(done);
            LogUtils.getLogger().info("AF_QUEUE PASS {} held={} delivered={} gold=1 iron=1 stone=64 drops=0", phase,
                    done ? 0 : 1, done ? 2 : 0);
            if (ArmDrain.ENABLED) LogUtils.getLogger().info("AF_DRAIN PASS {}", phase);
            DepotRestartGameTest.finish(h, phase);
        });
    }

    private ArmBlockEntity arm() { return (ArmBlockEntity) h.getLevel().getBlockEntity(ARM); }
    private CompoundTag state() { return arm().saveWithFullMetadata(h.getLevel().registryAccess()); }
    private ItemStack held(CompoundTag tag) {
        return ItemStack.parseOptional(h.getLevel().registryAccess(), tag.getCompound("HeldItem"));
    }

    private void install() {
        var level = h.getLevel();
        for (var pos : new BlockPos[]{FROM, TO}) level.setBlockAndUpdate(pos, WaterRig.state("create:depot"));
        level.setBlockAndUpdate(STORE, Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(ARM, WaterRig.state("create:mechanical_arm"));
        var points = new ListTag();
        for (var pos : new BlockPos[]{FROM, TO}) {
            var point = ArmInteractionPoint.create(level, pos, level.getBlockState(pos));
            h.assertTrue(point != null, "Unsupported depot");
            if (pos.equals(FROM)) point.cycleMode();
            points.add(point.serialize(ARM));
        }
        var tag = state();
        tag.put("InteractionPoints", points);
        arm().loadWithComponents(tag, level.registryAccess());
        arm().setChanged();
        level.setBlockAndUpdate(DRIVE, WaterRig.state("create:gearbox").setValue(BlockStateProperties.AXIS, Direction.Axis.X));
        level.setBlockAndUpdate(DRIVE.above(), WaterRig.state("create:cogwheel").setValue(BlockStateProperties.AXIS, Direction.Axis.Y));
        PressRestart.wheels(h, DRIVE);
        h.runAtTickTime(80, () -> level.setBlockAndUpdate(DRIVE.south(), WaterRig.state("create:shaft")
                .setValue(BlockStateProperties.AXIS, Direction.Axis.Z)));
        h.assertTrue(port(FROM).insertItem(0, payload.copy(), false).isEmpty()
                && port(STORE).insertItem(2, second.copy(), false).isEmpty()
                && port(STORE).insertItem(0, blocker.copy(), false).isEmpty(), "Setup stock rejected");
    }

    private IItemHandler port(BlockPos pos) {
        var p = h.getLevel().getCapability(Capabilities.ItemHandler.BLOCK, pos, Direction.UP);
        h.assertTrue(p != null, "Missing inventory " + pos);
        return p;
    }

    private void move(BlockPos from, BlockPos to) {
        var source = port(from);
        var target = port(to);
        var preview = source.extractItem(0, 64, true);
        h.assertTrue(ItemStack.matches(preview, blocker) && target.insertItem(0, preview, true).isEmpty(), "Cannot move stone");
        var actual = source.extractItem(0, 64, false);
        h.assertTrue(ItemStack.matches(actual, blocker) && target.insertItem(0, actual, false).isEmpty(), "Stone rejected");
    }

    private void intercept() {
        if (obstructed) return;
        var tag = state();
        if (!tag.getString("Phase").equals("MOVE_TO_OUTPUT") || !ItemStack.matches(held(tag), payload)) return;
        h.assertTrue(tag.getInt("TargetPointIndex") == 0 && tag.getFloat("MovementProgress") < 1, "Late interception");
        move(STORE, TO);
        h.getLevel().setBlockAndUpdate(LOCK, Blocks.REDSTONE_BLOCK.defaultBlockState());
        var gold = port(STORE).extractItem(2, 1, false);
        h.assertTrue(ItemStack.matches(gold, second) && port(FROM).insertItem(0, gold, false).isEmpty(), "Queue failed");
        obstructed = true;
        LogUtils.getLogger().info("AF_QUEUE intercepted rpm={} progress={}", arm().getSpeed(), tag.getFloat("MovementProgress"));
    }

    private void trace(String event) {
        var tag = state();
        LogUtils.getLogger().info("AF_QUEUE {} phase={} locked={} held={} input={} output={} saved={}",
                event, tag.getString("Phase"), tag.getBoolean("Powered"), held(tag), port(FROM).getStackInSlot(0),
                port(TO).getStackInSlot(0), port(STORE).getStackInSlot(1));
    }

    private void checkLock() {
        h.assertTrue(h.getLevel().getBlockState(LOCK).is(Blocks.REDSTONE_BLOCK)
                && state().getBoolean("Powered") && ItemStack.matches(port(FROM).getStackInSlot(0), second),
                "Early unlock or second pickup");
    }

    private void awaitCollection() {
        conserve();
        checkLock();
        var tag = state();
        h.assertTrue(ArmDrain.ready(payload, port(TO).getStackInSlot(0), held(tag), tag.getBoolean("Powered"))
                && ItemStack.matches(port(STORE).getStackInSlot(0), blocker)
                && port(STORE).getStackInSlot(1).isEmpty() && port(STORE).getStackInSlot(2).isEmpty(),
                "First delivery not waiting for collection");
    }

    private void unlock() {
        h.getLevel().setBlockAndUpdate(LOCK, Blocks.AIR.defaultBlockState());
        trace("unlock");
        h.assertTrue(!state().getBoolean("Powered"), "Unlock failed");
    }

    private void collectFirst() {
        if (collected || port(TO).getStackInSlot(0).isEmpty()) return;
        trace("first");
        if (ArmDrain.ENABLED) {
            var tag = state();
            h.assertTrue(ArmDrain.ready(payload, port(TO).getStackInSlot(0), held(tag), tag.getBoolean("Powered")),
                    "Missing proof of first delivery while locked");
        }
        var first = port(TO).extractItem(0, 1, true);
        h.assertTrue(ItemStack.matches(first, payload), "Iron must arrive first");
        var actual = port(TO).extractItem(0, 1, false);
        h.assertTrue(ItemStack.matches(actual, payload) && port(STORE).insertItem(1, actual, false).isEmpty(),
                "Cannot archive first delivery");
        collected = true;
        if (ArmDrain.ENABLED) {
            conserve();
            unlock();
        }
    }

    private void conserve() {
        int nuggets = 0, stones = 0, gold = 0;
        for (var stack : new ItemStack[]{held(state()), port(FROM).getStackInSlot(0), port(TO).getStackInSlot(0),
                port(STORE).getStackInSlot(0), port(STORE).getStackInSlot(1), port(STORE).getStackInSlot(2)}) {
            if (stack.isEmpty()) continue;
            if (ItemStack.matches(stack, payload)) nuggets++;
            else if (ItemStack.matches(stack, second)) gold++;
            else if (ItemStack.matches(stack, blocker)) stones++;
            else h.fail("Unexpected stock " + stack);
        }
        for (var pos : new BlockPos[]{FROM, TO, STORE}) {
            var p = port(pos);
            for (int i = pos.equals(STORE) ? 3 : 1; i < p.getSlots(); i++)
                h.assertTrue(p.getStackInSlot(i).isEmpty(), "Extra stock");
        }
        if (nuggets != 1 || stones != 1 || gold != 1) trace("mismatch");
        h.assertTrue(nuggets == 1 && stones == 1 && gold == 1 && h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(ARM).inflate(7)).isEmpty(), "Custody iron/stone/gold " + nuggets + "/" + stones + "/" + gold);
    }

    private void audit(boolean done) {
        conserve();
        trace(done ? "delivered" : "blocked");
        var tag = state();
        h.assertTrue(arm().getSpeed() != 0 && tag.getList("InteractionPoints", 10).size() == 2
                && tag.getBoolean("Powered") == !done
                && ItemStack.matches(port(FROM).getStackInSlot(0), done ? ItemStack.EMPTY : second)
                && ItemStack.matches(held(tag), done ? ItemStack.EMPTY : payload)
                && ItemStack.matches(port(TO).getStackInSlot(0), done ? second : blocker)
                && ItemStack.matches(port(STORE).getStackInSlot(0), done ? blocker : ItemStack.EMPTY)
                && ItemStack.matches(port(STORE).getStackInSlot(1), done ? payload : ItemStack.EMPTY)
                && port(STORE).getStackInSlot(2).isEmpty(), "Incorrect transfer " + tag.getString("Phase"));
    }
}