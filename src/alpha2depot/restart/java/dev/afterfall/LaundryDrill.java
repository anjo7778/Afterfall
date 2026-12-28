package dev.afterfall;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.kinetics.base.KineticBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.BlockEvent;

/** Native stationary drill with player hooks active. Only the two later boots add the trial tag. */
@EventBusSubscriber(modid = Afterfall.MOD_ID)
public final class LaundryDrill {
    static final boolean ENABLED = "true".equals(System.getenv("AF_WASH_DRILL"));
    private static final BlockPos NATIVE = LaundryMining.CONTROL;
    private static final BlockPos OTHER = LaundryPort.RETURN.north(5);
    private static final BlockPos STONE = NATIVE.east(16);
    private static int playerEvents;

    @SubscribeEvent
    public static void count(BlockEvent.BreakEvent event) {
        if (ENABLED && event.getPos().equals(NATIVE)) playerEvents++;
    }

    private static void drill(GameTestHelper h, BlockPos target) {
        var level = h.getLevel();
        level.setBlockAndUpdate(target.east(), WaterRig.state("create:mechanical_drill")
                .setValue(BlockStateProperties.FACING, Direction.WEST));
        level.setBlockAndUpdate(target.east(2), WaterRig.state("create:creative_motor")
                .setValue(BlockStateProperties.FACING, Direction.WEST));
    }

    private static void spinning(GameTestHelper h, BlockPos target) {
        h.assertTrue(h.getLevel().getBlockEntity(target.east()) instanceof KineticBlockEntity drill
                && Math.abs(drill.getSpeed()) > 0, "Drill stopped " + target);
    }

    static void run(GameTestHelper h, String phase) {
        var level = h.getLevel();
        var rig = new LaundryCut(h, 0);
        boolean seed = phase.equals("block");
        rig.open(seed);
        if (seed) {
            for (var p : new BlockPos[]{rig.feed, rig.outlet, NATIVE, OTHER}) {
                level.setBlockAndUpdate(p.below(), Blocks.BARREL.defaultBlockState());
                level.setBlockAndUpdate(p, WaterRig.state("create:fluid_tank"));
                level.setBlockAndUpdate(p.above(), WaterRig.state("create:fluid_tank"));
            }
            level.setBlockAndUpdate(LaundryMining.WITNESS, Blocks.BARREL.defaultBlockState());
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
                level.setBlockAndUpdate(NATIVE.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        }
        h.runAtTickTime(100, () -> {
            var tag = TagKey.create(Registries.BLOCK, ResourceLocation.parse("create:non_breakable"));
            h.assertTrue(level.getBlockState(OTHER).is(tag) == !seed, "Unexpected drill tag");
            if (seed) {
                for (var p : new BlockPos[]{rig.feed, rig.outlet})
                    LaundryPort.mark(level, p, new ItemStack(Items.LIME_DYE));
                rig.reserve();
                rig.fill(rig.feed.above(), ShelterInlet.pure(8000));
                for (var p : new BlockPos[]{rig.feed, rig.outlet}) LaundryPort.mark(level, p, rig.order(false));
                rig.fill(NATIVE, ShelterInlet.pure(8500));
                rig.fill(OTHER, ShelterInlet.pure(8500));
                h.assertTrue(rig.stock(NATIVE.above(), ShelterInlet.pure(8500)), "Native tower");
                drill(h, NATIVE);
                drill(h, STONE);
            } else if (phase.equals("release")) {
                drill(h, OTHER);
                drill(h, rig.feed);
                drill(h, rig.outlet.above());
            }
            level.setBlockAndUpdate(STONE, Blocks.STONE.defaultBlockState());
            LaundryMining.audit(h, rig);
        });
        h.runAtTickTime(940, () -> {
            spinning(h, STONE);
            h.assertTrue(level.isEmptyBlock(STONE), "Positive control did not drill");
            if (seed) {
                spinning(h, NATIVE);
                h.assertTrue(level.isEmptyBlock(NATIVE) && playerEvents == 0, "Player safeguard intercepted drill");
                var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(NATIVE).inflate(1.5));
                h.assertTrue(drops.size() == 1, "Drill salvage count " + drops.size());
                var witness = (BarrelBlockEntity) level.getBlockEntity(LaundryMining.WITNESS);
                witness.setItem(0, drops.getFirst().getItem().copy());
                witness.setChanged();
                drops.getFirst().discard();
            } else {
                for (var p : new BlockPos[]{OTHER, rig.feed, rig.outlet.above()}) spinning(h, p);
            }
            LaundryMining.control(h, rig, phase);
            LaundryMining.audit(h, rig);
            for (var p : new BlockPos[]{OTHER, OTHER.above()})
                h.assertTrue(rig.stock(p, ShelterInlet.pure(8500)) && rig.tank(p).getTankCapacity(0) == 16000,
                        "Protected tower changed");
            h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(OTHER).inflate(2)).isEmpty(), "Extra salvage");
            LogUtils.getLogger().info("AF_DRILL PASS {} tag={} control=broken other=8500 held=1", phase, !seed);
            DepotRestartGameTest.finish(h, phase);
        });
    }
}
