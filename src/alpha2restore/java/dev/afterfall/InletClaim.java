package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;

/** Single-chunk fault fixture. A packed item is only used as a negative control and to seed private custody. */
final class InletClaim {
    private static final BlockPos SOURCE = new BlockPos(264, 72, 8);
    private static final BlockPos RECORD = SOURCE.west(3);
    private static final BlockPos OCCUPIED = SOURCE.east(3);
    private static final BlockPos TARGET = SOURCE.north(3);
    private static final BlockPos OTHER = SOURCE.south(3);
    private static final String KEY = "TrialInletClaim";
    private final GameTestHelper h;

    InletClaim(GameTestHelper helper) { h = helper; }

    private Container inventory(BlockPos pos) { return (Container) h.getLevel().getBlockEntity(pos); }
    private ShelterInlet inlet(BlockPos pos) { return (ShelterInlet) h.getLevel().getBlockEntity(pos); }
    private CompoundTag record() { return h.getLevel().getBlockEntity(RECORD).getPersistentData(); }
    private void state(String value) {
        record().putString("State", value);
        h.getLevel().getBlockEntity(RECORD).setChanged();
    }
    private boolean is(String value) { return value.equals(record().getString("State")); }

    private List<ItemEntity> drops() {
        return h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(SOURCE).inflate(7));
    }

    private ItemStack ticket() {
        var id = new CompoundTag();
        id.putUUID(KEY, record().getUUID(KEY));
        var slip = new ItemStack(Items.PAPER);
        slip.set(DataComponents.CUSTOM_DATA, CustomData.of(id));
        return slip;
    }

    private void checkVisibility(String phase) {
        var level = h.getLevel();
        int before = drops().size();
        var probe = SOURCE.above(2);
        level.setBlockAndUpdate(probe, Blocks.DIRT.defaultBlockState());
        h.assertTrue(level.destroyBlock(probe, true) && drops().size() == before + 1,
                "No vanilla drop on " + phase);
        drops().stream().filter(e -> e.getItem().is(Items.DIRT)).findFirst().orElseThrow().discard();
        h.assertTrue(drops().size() == before, "Probe still visible");
        LogUtils.getLogger().info("AF_CLAIM {} visible before probe={}", phase, before);
    }

    private void pack(MunicipalWater ledger, District district) {
        var level = h.getLevel();
        level.setBlockAndUpdate(RECORD, Blocks.BARREL.defaultBlockState());
        level.setBlockAndUpdate(OCCUPIED, Blocks.BARREL.defaultBlockState());
        inventory(OCCUPIED).setItem(0, new ItemStack(Items.GOLD_INGOT, 3));
        inventory(OCCUPIED).setChanged();
        level.setBlockAndUpdate(SOURCE.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(SOURCE, ShelterInlet.BLOCK.get().defaultBlockState());
        var old = inlet(SOURCE);
        h.assertTrue(old.receiveEnergy(625, false) == 625 && ledger.transfer(district, District.Stage.OPEN, old) == 625
                && old.receiveEnergy(125, false) == 125, "Seed debit");
        InletRestorationGameTest.stock(h, old, 125, 625);
        h.assertTrue(level.destroyBlock(SOURCE, true), "Removal failed");
        h.assertTrue(drops().size() == 1, "Expected one visible drop, got " + drops().size());
        h.assertTrue(!level.destroyBlock(SOURCE, true) && drops().size() == 1, "Repeated removal");
        h.assertTrue(old.isRemoved(), "Stale machine active");
        var entity = drops().get(0);
        var packed = entity.getItem();
        h.assertTrue(packed.getCount() == 1 && packed.has(DataComponents.BLOCK_ENTITY_DATA), "No packed data");
        // Two isolated copies model replay after interruption. Never publish either to an inventory.
        for (var pos : List.of(TARGET, OTHER)) {
            level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
            h.assertTrue(BlockItem.updateCustomBlockEntityTag(level, null, pos, packed.copy()), "Replay control");
            InletRestorationGameTest.stock(h, inlet(pos), 125, 625);
        }
        LogUtils.getLogger().warn("AF_CLAIM copied packed data restored twice in control");
        for (var pos : List.of(TARGET, OTHER)) level.removeBlock(pos, false);
        record().putUUID(KEY, entity.getUUID());
        record().put("Stock", packed.get(DataComponents.BLOCK_ENTITY_DATA).copyTag());
        entity.setItem(ticket());
        entity.setNoGravity(true);
        entity.setDeltaMovement(0, 0, 0);
        state("loose");
    }

    private boolean pickup(ItemEntity entity) {
        if (!is("loose") || entity.isRemoved() || !entity.getUUID().equals(record().getUUID(KEY))
                || !ItemStack.matches(ticket(), entity.getItem()) || !inventory(RECORD).isEmpty()) return false;
        inventory(RECORD).setItem(0, entity.getItem().copy());
        state("copied");
        return true; // Interruption before entity acknowledgement.
    }

    private boolean acknowledgePickup(ItemEntity entity) {
        if (!is("copied") || entity.isRemoved() || !entity.getUUID().equals(record().getUUID(KEY))
                || !ItemStack.matches(ticket(), entity.getItem())
                || !ItemStack.matches(ticket(), inventory(RECORD).getItem(0))) return false;
        entity.discard();
        state("ready");
        return true;
    }

    private boolean place(ItemStack slip, BlockPos pos) {
        var level = h.getLevel();
        if (!is("ready") || !ItemStack.matches(slip, ticket()) || !ItemStack.matches(slip, inventory(RECORD).getItem(0))
                || !level.hasChunkAt(pos) || !level.isEmptyBlock(pos)) return false;
        var data = record().getCompound("Stock");
        if (data.getInt("PureMb") != 625 || data.getInt("Charge") != 125) return false;
        record().putLong("Target", pos.asLong());
        state("pending");
        if (!level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState())) return false;
        var machine = inlet(pos);
        machine.loadWithComponents(data.copy(), level.registryAccess());
        machine.getPersistentData().putUUID(KEY, record().getUUID(KEY));
        machine.setChanged();
        return true; // Interruption before receipt retirement.
    }

    private boolean finish(BlockPos pos) {
        if (!is("pending") || pos.asLong() != record().getLong("Target")
                || !ItemStack.matches(ticket(), inventory(RECORD).getItem(0))
                || !(h.getLevel().getBlockEntity(pos) instanceof ShelterInlet machine)) return false;
        var proof = machine.getPersistentData();
        if (!proof.hasUUID(KEY) || !proof.getUUID(KEY).equals(record().getUUID(KEY))) return false;
        InletRestorationGameTest.stock(h, machine, 125, 625);
        state("spent");
        inventory(RECORD).removeItem(0, 1);
        record().remove("Stock");
        return true;
    }

    void run(String phase) {
        var level = h.getLevel();
        var ledger = MunicipalWater.get(level.getDataStorage());
        var district = District.at(SOURCE.getX(), SOURCE.getZ());
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        if (!phase.equals("fill") && !phase.equals("retired")) h.assertTrue(ledger.remaining(district) == 7375, "Unexpected prior debit");
        checkVisibility(phase);
        switch (phase) {
            case "fill" -> pack(ledger, district);
            case "absent" -> {
                h.assertTrue(drops().size() == 1, "Loose receipt lost");
                var entity = drops().get(0);
                h.assertTrue(pickup(entity) && !pickup(entity) && !place(ticket(), OTHER), "Pickup replay");
            }
            case "restore" -> {
                h.assertTrue(drops().size() == 1, "Missing interrupted pickup");
                var entity = drops().get(0);
                h.assertTrue(!pickup(entity) && acknowledgePickup(entity) && !acknowledgePickup(entity), "Pickup ack");
                var duplicate = ticket();
                h.assertTrue(!place(duplicate, OCCUPIED) && !place(new ItemStack(Items.PAPER), TARGET)
                        && place(duplicate, TARGET) && !place(duplicate, OTHER), "Placement replay");
                InletRestorationGameTest.stock(h, inlet(TARGET), 125, 625);
            }
            case "empty" -> {
                var stale = ticket();
                h.assertTrue(!place(stale, OTHER) && !finish(OCCUPIED), "Incorrect receipt accepted");
                var proof = inlet(TARGET).getPersistentData();
                var id = proof.getUUID(KEY);
                proof.putUUID(KEY, java.util.UUID.randomUUID());
                h.assertTrue(!finish(TARGET) && is("pending"), "Replacement identity accepted");
                proof.putUUID(KEY, id);
                h.assertTrue(finish(TARGET) && !finish(TARGET) && !place(stale, OTHER)
                        && inventory(RECORD).isEmpty() && !record().contains("Stock"), "Repeated claim");
                var out = level.getCapability(Capabilities.FluidHandler.BLOCK, TARGET, Direction.DOWN);
                InletRestorationGameTest.pure(h, out.drain(1000, EXECUTE), 625);
                h.assertTrue(out.drain(1, EXECUTE).isEmpty() && ledger.transfer(district, District.Stage.OPEN, inlet(TARGET)) == 125
                        && ledger.transfer(district, District.Stage.OPEN, inlet(TARGET)) == 0, "Repeated FE spend");
                InletRestorationGameTest.pure(h, out.drain(1000, EXECUTE), 125);
                h.assertTrue(out.drain(1, EXECUTE).isEmpty(), "Repeated withdrawal");
                InletRestorationGameTest.stock(h, inlet(TARGET), 0, 0);
            }
            case "retired" -> {
                h.assertTrue(is("spent") && inventory(RECORD).isEmpty() && !record().contains("Stock")
                        && !place(ticket(), OTHER) && !finish(TARGET), "Retired claim replay");
                InletRestorationGameTest.stock(h, inlet(TARGET), 0, 0);
                h.assertTrue(ledger.transfer(district, District.Stage.OPEN, inlet(TARGET)) == 0
                        && level.getCapability(Capabilities.FluidHandler.BLOCK, TARGET, Direction.DOWN)
                                .drain(1, EXECUTE).isEmpty(), "Restored spent balances");
            }
            default -> throw new IllegalArgumentException(phase);
        }
        int remaining = phase.equals("empty") || phase.equals("retired") ? 7250 : 7375;
        h.assertTrue(ledger.remaining(district) == remaining && level.isEmptyBlock(SOURCE) && level.isEmptyBlock(OTHER)
                && ItemStack.matches(inventory(OCCUPIED).getItem(0), new ItemStack(Items.GOLD_INGOT, 3))
                && drops().size() == (phase.equals("fill") || phase.equals("absent") ? 1 : 0), "Balance changed");
        if (phase.equals("restore") && "pending".equals(System.getenv("AF_CLAIM_CRASH"))) {
            h.assertTrue(is("pending") && "true".equals(System.getenv("GITHUB_ACTIONS"))
                    && "github-hosted".equals(System.getenv("RUNNER_ENVIRONMENT")), "Wrong crash scope");
            h.assertTrue(level.getServer().saveEverything(true, true, true), "Cannot flush pending placement");
            // Stop only this disposable GameTest JVM, before any retirement or graceful shutdown.
            System.err.println("AF_CLAIM_FLUSHED " + record().getString("State") + " 625 125 " + ledger.remaining(district));
            System.err.flush();
            Runtime.getRuntime().halt(87);
        }
        LogUtils.getLogger().info("AF_RESTORE PASS {} claim={} reserve={}", phase, record().getString("State"), remaining);
    }
}