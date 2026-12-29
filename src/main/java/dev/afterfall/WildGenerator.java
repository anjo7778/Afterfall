package dev.afterfall;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.*;
import net.minecraft.world.level.biome.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.*;
import net.minecraft.world.level.levelgen.*;
import net.minecraft.world.level.levelgen.blending.Blender;
import static dev.afterfall.Backcountry.*;

/** Only selected by the Afterfall Backcountry world preset. Never runs on chunk load. */
public final class WildGenerator extends NoiseBasedChunkGenerator {
    public static final MapCodec<WildGenerator> WILD=RecordCodecBuilder.mapCodec(b->b.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(WildGenerator::getBiomeSource),
            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(WildGenerator::generatorSettings)
    ).apply(b,WildGenerator::new));
    private static final ResourceLocation SALT=ResourceLocation.fromNamespaceAndPath("afterfall","backcountry");
    private final java.util.function.Supplier<List<Holder<Biome>>> palette;
    private final Plans plans=new Plans();
    private final java.util.function.Supplier<NoiseBasedChunkGenerator> underground;
    WildGenerator(BiomeSource source,Holder<NoiseGeneratorSettings> settings) {
        super(source,settings);
        // Only the lower strata feed the custom surface. Do not interpolate 240 discarded sky layers.
        underground=com.google.common.base.Suppliers.memoize(()->{
            var s=settings.value();
            var n=s.noiseSettings();
            if (n.minY()!=-64 || n.height()!=384) return new NoiseBasedChunkGenerator(source,settings);
            var range=NoiseSettings.create(-64,144,n.noiseSizeHorizontal(),n.noiseSizeVertical());
            return new NoiseBasedChunkGenerator(source,Holder.direct(new NoiseGeneratorSettings(range,
                    s.defaultBlock(),s.defaultFluid(),s.noiseRouter(),s.surfaceRule(),s.spawnTarget(),s.seaLevel(),
                    s.disableMobGeneration(),s.isAquifersEnabled(),s.oreVeinsEnabled(),s.useLegacyRandomSource())));
        });
        // Registry holders are still unbound while Minecraft decodes world presets.
        palette=com.google.common.base.Suppliers.memoize(()->List.of(Biomes.PLAINS,Biomes.FOREST,
                Biomes.BIRCH_FOREST,Biomes.STONY_PEAKS,Biomes.SWAMP,Biomes.MEADOW,Biomes.RIVER)
                .stream().map(k->source.possibleBiomes().stream().filter(h->h.is(k)).findFirst().orElseThrow()).toList());
    }
    @Override protected MapCodec<? extends ChunkGenerator> codec() { return WILD; }
    static Backcountry plan(RandomState state) {
        return new Backcountry(state.getOrCreateRandomFactory(SALT).at(0,0,0).nextLong());
    }

    @Override public CompletableFuture<ChunkAccess> fillFromNoise(Blender blender,RandomState random,
            StructureManager structures,ChunkAccess chunk) {
        return underground.get().fillFromNoise(blender,random,structures,chunk);
    }

    @Override public CompletableFuture<ChunkAccess> createBiomes(RandomState state,Blender blender,
            StructureManager structures,ChunkAccess chunk) {
        var map=plan(state);
        int x=chunk.getPos().getMinBlockX(),z=chunk.getPos().getMinBlockZ();
        var site=map.site(x,z);
        var biome=palette.get().get(site.land().ordinal());
        var river=palette.get().get(6);
        // Pick open vegetation for clearings before decoration instead of growing a forest and removing it.
        var meadow=palette.get().get(0);
        int[] mask=new int[16];
        for (int i=0;i<16;i++) {
            var col=map.sample(site,x+4*(i&3),z+4*(i>>2));
            mask[i]=col.ground()<63?1:col.plot() || col.verge()?2:0;
        }
        chunk.fillBiomesFromNoise((a,b,c,s)->switch(mask[(a&3)+4*(c&3)]) {
            case 1 -> river;
            case 2 -> meadow;
            default -> biome;
        },state.sampler());
        return CompletableFuture.completedFuture(chunk);
    }

    @Override public int getBaseHeight(int x,int z,Heightmap.Types type,LevelHeightAccessor level,RandomState random) {
        var map=plan(random);
        var column=map.sample(map.site(x,z),x,z);
        return 1+((type==Heightmap.Types.OCEAN_FLOOR_WG || type==Heightmap.Types.OCEAN_FLOOR)
                ?column.surface():column.top());
    }

    @Override public void buildSurface(WorldGenRegion level,StructureManager structures,RandomState random,ChunkAccess chunk) {
        super.buildSurface(level,structures,random,chunk);
        var map=plan(random);
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        var grid=plans.surface(map,x0,z0);
        var site=map.site(x0,z0);
        var p=new BlockPos.MutableBlockPos();
        for (int z=z0;z<z0+16;z++) for (int x=x0;x<x0+16;x++) {
            var col=grid.at(((z-z0)<<4)+(x-x0));
            int h=col.ground();
            int old=chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x,z);
            for (int y=old;y>h;y--) chunk.setBlockState(p.set(x,y,z),Blocks.AIR.defaultBlockState(),false);
            // Seal shallow holes while keeping deep vanilla noise caves.
            int base=Math.min(chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG,x,z),h-6);
            for (int y=Math.max(35,base);y<=h;y++) {
                Block block=y<h-3?Blocks.STONE:y<h?Blocks.DIRT:h<63?Blocks.GRAVEL:
                        col.farm() && (x&3)!=0?Blocks.COARSE_DIRT:
                        site.land()==Land.PEAK && h>95?Blocks.STONE:Blocks.GRASS_BLOCK;
                chunk.setBlockState(p.set(x,y,z),block.defaultBlockState(),false);
            }
            for (int y=h+1;y<=63;y++) chunk.setBlockState(p.set(x,y,z),Blocks.WATER.defaultBlockState(),false);
            if (col.road()!=Road.NONE) {
                if (col.road()==Road.DECK && ((x&7)==0 || (z&7)==0))
                    for (int y=h+1;y<col.surface();y++) chunk.setBlockState(p.set(x,y,z),Blocks.OAK_LOG.defaultBlockState(),false);
                chunk.setBlockState(p.set(x,col.surface(),z),RoadBed.state(col),false);
            }
        }
    }

    @Override public void applyCarvers(WorldGenRegion region,long seed,RandomState state,BiomeManager manager,
            StructureManager structures,ChunkAccess chunk,GenerationStep.Carving step) {
        // Noise caves remain. Skip the second ravine/carver pass in this preset.
    }

    @Override public void applyBiomeDecoration(WorldGenLevel world,ChunkAccess chunk,StructureManager structures) {
        super.applyBiomeDecoration(world,chunk,structures);
        var map=plan(world.getLevel().getChunkSource().randomState());
        int x0=chunk.getPos().getMinBlockX(),z0=chunk.getPos().getMinBlockZ();
        var grid=plans.decorate(map,x0,z0);
        if (!grid.needsWork()) return;
        var protectedAreas=structures.startsForStructure(chunk.getPos(),s->true).stream()
                .map(start->start.getBoundingBox()).filter(box->box.maxY()>=60).toList();
        var p=new BlockPos.MutableBlockPos();
        for (int word=0;word<4;word++) for (long mask=grid.mask(word);mask!=0;mask&=mask-1) {
            int index=(word<<6)+Long.numberOfTrailingZeros(mask);
            int x=x0+(index&15),z=z0+(index>>4);
            var c=grid.at(index);
            int y=c.top();
            boolean occupied=false;
            for (var box:protectedAreas) if (box.intersects(x,z,x,z)) { occupied=true; break; }
            if (occupied) continue;
            int height=Math.min(20,chunk.getHeight(Heightmap.Types.WORLD_SURFACE,x,z)-y);
            for (int dy=1;dy<=height;dy++) {
                p.set(x,y+dy,z);
                BlockState b=chunk.getBlockState(p);
                if (b.isAir()) continue;
                if (b.is(BlockTags.LEAVES) || b.is(BlockTags.LOGS) || b.is(Blocks.VINE)
                        || b.is(Blocks.SNOW) || b.is(Blocks.BROWN_MUSHROOM_BLOCK) || b.is(Blocks.RED_MUSHROOM_BLOCK)
                        || b.is(Blocks.MUSHROOM_STEM) || c.road()!=Road.NONE && b.canBeReplaced())
                    chunk.setBlockState(p,Blocks.AIR.defaultBlockState(),false);
            }
            if (c.road()!=Road.NONE && !(chunk.getBlockState(p.set(x,y,z)).getBlock() instanceof RoadBed)
                    && chunk.getBlockEntity(p)==null)
                chunk.setBlockState(p,RoadBed.state(c),false);
            if (c.farm() && (x&3)==0 && (z&3)==0 && chunk.getBlockState(p.set(x,y+1,z)).isAir())
                chunk.setBlockState(p,Blocks.HAY_BLOCK.defaultBlockState(),false);
        }
    }
}
