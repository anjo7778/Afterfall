package dev.afterfall;

import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE;
import static net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE;

import com.mojang.logging.LogUtils;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;

@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class InletRemoval {
    private static final BlockPos TEST = new BlockPos(264, 72, 8);
    private static final BlockPos RAW = TEST.east(4);
    private static final BlockPos STORE = TEST.west(2);
    private static final BlockPos NEW = TEST.north(3);
    private final GameTestHelper h;

    InletRemoval(GameTestHelper helper) { h = helper; }

    @SubscribeEvent
    public static void preserve(net.neoforged.neoforge.event.level.BlockDropsEvent event) {
        if ("true".equals(System.getenv("AF_INLET_REMOVAL")) && event.getPos().distSqr(TEST) < 50)
            LogUtils.getLogger().info("AF_REMOVAL event pos={} inlet={} drops={}", event.getPos(),
                    event.getBlockEntity() instanceof ShelterInlet, event.getDrops().size());
        if (!"true".equals(System.getenv("AF_INLET_REMOVAL"))
                || !(event.getLevel().getServer() instanceof GameTestServer) || !TEST.equals(event.getPos())
                || !(event.getBlockEntity() instanceof ShelterInlet inlet)) return;
        if (!event.getDrops().isEmpty()) throw new IllegalStateException("Unexpected existing loot");
        var item = new ItemStack(ShelterInlet.BLOCK.get());
        inlet.saveToItem(item, event.getLevel().registryAccess());
        event.getDrops().add(new ItemEntity(event.getLevel(), TEST.getX() + .5, TEST.getY() + .5,
                TEST.getZ() + .5, item));
    }

    private ShelterInlet inlet(BlockPos p) { return (ShelterInlet) h.getLevel().getBlockEntity(p); }
    private Container store() { return (Container) h.getLevel().getBlockEntity(STORE); }
    private List<ItemEntity> drops() {
        return h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(TEST).inflate(7));
    }

    private void packed(ItemStack stack) {
        h.assertTrue(stack.is(ShelterInlet.BLOCK.get().asItem()) && stack.getCount() == 1
                && stack.has(DataComponents.BLOCK_ENTITY_DATA), "Missing packed inlet");
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA).copyTag();
        h.assertTrue(data.getInt("Charge") == 125 && data.getInt("PureMb") == 625, "Lost packed stock");
    }

    private void remove(BlockPos pos, MunicipalWater ledger, District district) {
        var level = h.getLevel();
        var old = inlet(pos);
        InletRestorationGameTest.stock(h, old, 125, 625);
        var stale = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, Direction.DOWN);
        h.assertTrue(level.destroyBlock(pos, true) && old.isRemoved() && !level.destroyBlock(pos, true),
                "Removal did not occur once");
        h.assertTrue(old.receiveEnergy(1, false) == 0 && stale.drain(625, EXECUTE).isEmpty()
                && ledger.transfer(district, District.Stage.OPEN, old) == 0, "Stale port replay");
    }

    void run(String phase) {
        var level = h.getLevel();
        var district = District.at(TEST.getX(), TEST.getZ());
        var ledger = MunicipalWater.get(level.getDataStorage());
        h.assertTrue(district.equals(District.at(RAW.getX(), RAW.getZ())), "Unexpected district boundary");
        AfterfallConfig.ALPHA2_UTILITIES.set(true);
        if (!phase.equals("fill")) h.assertTrue(ledger.remaining(district) == 6750, "Replayed debit");
        switch (phase) {
            case "fill" -> {
                h.assertTrue(ledger.remaining(district) == 8000, "Nonempty district ledger");
                level.setBlockAndUpdate(STORE, Blocks.BARREL.defaultBlockState());
                for (var pos : List.of(RAW, TEST)) {
                    level.setBlockAndUpdate(pos, ShelterInlet.BLOCK.get().defaultBlockState());
                    var inlet = inlet(pos);
                    h.assertTrue(inlet.receiveEnergy(625, false) == 625
                            && ledger.transfer(district, District.Stage.OPEN, inlet) == 625
                            && inlet.receiveEnergy(125, false) == 125, "Initial debit");
                    InletRestorationGameTest.stock(h, inlet, 125, 625);
                }
            }
            case "absent" -> {
                var control = TEST.south(3);
                level.setBlockAndUpdate(control, Blocks.DIRT.defaultBlockState());
                h.assertTrue(level.destroyBlock(control, true) && drops().size() == 1
                        && drops().get(0).getItem().is(Blocks.DIRT.asItem()), "Vanilla drop control failed");
                drops().get(0).discard();
                h.assertTrue(drops().isEmpty(), "Control item persisted");
                remove(RAW, ledger, district);
                h.assertTrue(drops().isEmpty(), "Review baseline drop");
                LogUtils.getLogger().warn("AF_REMOVAL unguarded lost=625mB charge=125 drops=0");
                remove(TEST, ledger, district);
                h.assertTrue(drops().size() == 1, "Expected one guarded drop, got " + drops().size());
                var entity = drops().get(0);
                packed(entity.getItem());
                h.assertTrue(store().isEmpty(), "Store occupied");
                store().setItem(0, entity.getItem().copy());
                entity.discard();
                store().setChanged();
                packed(store().getItem(0));
            }
            case "restore" -> {
                h.assertTrue(level.isEmptyBlock(TEST) && level.isEmptyBlock(RAW) && level.isEmptyBlock(NEW), "Restored source");
                packed(store().getItem(0));
                var item = store().removeItem(0, 1);
                h.assertTrue(store().isEmpty() && store().removeItem(0, 1).isEmpty(), "Duplicate stored inlet");
                level.setBlockAndUpdate(NEW, ShelterInlet.BLOCK.get().defaultBlockState());
                h.assertTrue(BlockItem.updateCustomBlockEntityTag(level, null, NEW, item), "Cannot restore packed stock");
                item.shrink(1);
                store().setChanged();
                InletRestorationGameTest.stock(h, inlet(NEW), 125, 625);
                var out = level.getCapability(Capabilities.FluidHandler.BLOCK, NEW, Direction.DOWN);
                InletRestorationGameTest.pure(h, out.drain(1000, SIMULATE), 625);
                InletRestorationGameTest.pure(h, out.drain(1000, EXECUTE), 625);
                h.assertTrue(out.drain(1, EXECUTE).isEmpty() && item.isEmpty(), "Repeated draw");
                InletRestorationGameTest.stock(h, inlet(NEW), 125, 0);
            }
            case "empty" -> {
                h.assertTrue(store().isEmpty() && level.isEmptyBlock(TEST) && level.isEmptyBlock(RAW), "Source replay");
                InletRestorationGameTest.stock(h, inlet(NEW), 125, 0);
                var out = level.getCapability(Capabilities.FluidHandler.BLOCK, NEW, Direction.DOWN);
                h.assertTrue(out.drain(1, EXECUTE).isEmpty(), "Replayed withdrawal");
            }
            default -> throw new IllegalArgumentException(phase);
        }
        h.assertTrue(ledger.remaining(district) == 6750 && drops().isEmpty(), "Ledger drift or loose drop");
        LogUtils.getLogger().info("AF_RESTORE PASS {} removal reserve=6750 heldFE=125 guardedMb=625", phase);
    }
}