package dev.afterfall;

import java.util.EnumMap;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import static dev.afterfall.Backcountry.*;

final class RoadBed extends Block {
    static final IntegerProperty RISE=IntegerProperty.create("rise",1,8);
    static final EnumMap<Road,Supplier<RoadBed>> BEDS=new EnumMap<>(Road.class);
    private static final VoxelShape[] SHAPES=new VoxelShape[9];
    static { for (int i=1;i<=8;i++) SHAPES[i]=box(0,0,0,16,2*i,16); }
    final Road surface;
    RoadBed(Road surface) {
        super(Properties.ofFullCopy(surface==Road.DECK?Blocks.OAK_PLANKS:Blocks.DIRT).noOcclusion());
        this.surface=surface;
        registerDefaultState(defaultBlockState().setValue(RISE,8));
    }
    static void register(IEventBus bus,DeferredRegister.Items items) {
        var blocks=DeferredRegister.create(Registries.BLOCK,Afterfall.MOD_ID);
        for (var r:Road.values()) if (r!=Road.NONE) {
            String id="road_"+r.name().toLowerCase(java.util.Locale.ROOT);
            var block=blocks.register(id,()->new RoadBed(r));
            BEDS.put(r,block);
            items.register(id,()->new BlockItem(block.get(),new Item.Properties()));
        }
        blocks.register(bus);
        var generators=DeferredRegister.create(Registries.CHUNK_GENERATOR,Afterfall.MOD_ID);
        generators.register("backcountry",()->WildGenerator.WILD);
        generators.register(bus);
    }

    static BlockState state(Column col) {
        return BEDS.get(col.road()).get().defaultBlockState().setValue(RISE,col.eighths());
    }
    static boolean route(BlockState b) {
        return b.getBlock() instanceof RoadBed || b.is(Blocks.DIRT_PATH) || b.is(Blocks.GRAVEL)
                || b.is(Blocks.GRAY_CONCRETE) || b.is(Blocks.BLACK_CONCRETE);
    }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b) { b.add(RISE); }
    @Override protected VoxelShape getShape(BlockState state,BlockGetter world,BlockPos p,CollisionContext ctx) {
        return SHAPES[state.getValue(RISE)];
    }
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player p,BlockHitResult hit) {
        if (!p.getMainHandItem().isEmpty() || !p.mayBuild() || !level.mayInteract(p,pos)) return InteractionResult.PASS;
        int h=state.getValue(RISE);
        int next=h==8?1:h+1;
        var raised=state.setValue(RISE,next);
        if (!level.isClientSide && level.isUnobstructed(raised,pos,CollisionContext.empty()))
            level.setBlockAndUpdate(pos,raised);
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
