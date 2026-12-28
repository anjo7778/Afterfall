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

/** Occupy the destination after pickup, then reopen the world with the arm holding the only nugget. */
final class ArmTransfer {
    private static final BlockPos ARM = new BlockPos(264, 72, 8);
    private static final BlockPos FROM = ARM.west(2);
    private static final BlockPos TO = ARM.north(2);
    private static final BlockPos STORE = ARM.west(4);
    private static final BlockPos DRIVE = ARM.east().below();
    private final GameTestHelper h;
    private final ItemStack payload = new ItemStack(Items.IRON_NUGGET);
    private final ItemStack blocker = new ItemStack(Items.STONE, 64);
    private boolean obstructed;

    ArmTransfer(GameTestHelper helper) { h = helper; }

    void run(String phase) {
        switch (phase) {
            case "block" -> {
                install();
                for (int t = 1; t < 900; t++) h.runAtTickTime(t, this::intercept);
                h.runAtTickTime(850, () -> {
                    h.assertTrue(obstructed, "No outbound movement " + state().getString("Phase") + " rpm=" + arm().getSpeed());
                    audit(false);
                });
            }
            case "release" -> {
                h.runAtTickTime(50, () -> audit(false));
                h.runAtTickTime(160, () -> {
                    audit(false);
                    move(TO, STORE);
                });
                h.runAtTickTime(780, () -> audit(true));
            }
            case "verify" -> h.runAtTickTime(60, () -> audit(true));
            default -> throw new IllegalArgumentException(phase);
        }
        for (int t = 1; t < 940; t++) h.runAtTickTime(t, this::conserve);
        h.runAtTickTime(940, () -> {
            boolean done = !phase.equals("block");
            audit(done);
            LogUtils.getLogger().info("AF_ARM PASS {} held={} delivered={} stone=64 drops=0", phase,
                    done ? 0 : 1, done ? 1 : 0);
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
        obstructed = true;
        LogUtils.getLogger().info("AF_ARM intercepted rpm={} progress={}", arm().getSpeed(), tag.getFloat("MovementProgress"));
    }

    private void conserve() {
        int nuggets = 0, stones = 0;
        for (var stack : new ItemStack[]{held(state()), port(FROM).getStackInSlot(0), port(TO).getStackInSlot(0),
                port(STORE).getStackInSlot(0)}) {
            if (stack.isEmpty()) continue;
            if (ItemStack.matches(stack, payload)) nuggets++;
            else if (ItemStack.matches(stack, blocker)) stones++;
            else h.fail("Unexpected stock " + stack);
        }
        for (var pos : new BlockPos[]{FROM, TO, STORE}) {
            var p = port(pos);
            for (int i = 1; i < p.getSlots(); i++) h.assertTrue(p.getStackInSlot(i).isEmpty(), "Extra stock");
        }
        h.assertTrue(nuggets == 1 && stones == 1 && h.getLevel().getEntitiesOfClass(ItemEntity.class,
                new AABB(ARM).inflate(7)).isEmpty(), "Custody mismatch " + nuggets + "/" + stones);
    }

    private void audit(boolean done) {
        conserve();
        var tag = state();
        h.assertTrue(arm().getSpeed() != 0 && tag.getList("InteractionPoints", 10).size() == 2
                && port(FROM).getStackInSlot(0).isEmpty()
                && ItemStack.matches(held(tag), done ? ItemStack.EMPTY : payload)
                && ItemStack.matches(port(TO).getStackInSlot(0), done ? payload : blocker)
                && ItemStack.matches(port(STORE).getStackInSlot(0), done ? blocker : ItemStack.EMPTY),
                "Incorrect transfer " + tag.getString("Phase"));
    }
}