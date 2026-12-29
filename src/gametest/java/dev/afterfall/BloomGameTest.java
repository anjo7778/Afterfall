package dev.afterfall;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.random.WeightedRandomList;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.biome.MobSpawnSettings.SpawnerData;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.gametest.*;
import net.neoforged.neoforge.registries.RegisterEvent;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
@EventBusSubscriber(modid=Afterfall.MOD_ID)
public final class BloomGameTest {
    private static ResourceLocation id(String name) { return ResourceLocation.fromNamespaceAndPath("afnorth",name); }
    // Disposable test items exercise North's slot and filter format when North itself isn't installed.
    @SubscribeEvent public static void fixtures(RegisterEvent e) {
        if (ModList.get().isLoaded("afnorth")) return;
        for(String name:new String[]{"gas_mask","sealed_hood","dust_mask","filter"})
            e.register(Registries.ITEM,id(name),()->new Item(name.equals("filter")?
                    new Item.Properties().durability(180):new Item.Properties().stacksTo(1)));
    }
    private static ItemStack north(String name) {
        return new ItemStack(BuiltInRegistries.ITEM.get(id(name)));
    }
    @GameTest(template="empty")
    public static void rareBloom(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"isolated world");
        var outbreak=AfterfallConfig.ALPHA1_OUTBREAK;
        var blooms=AfterfallConfig.BLOOM_ENCOUNTERS;
        var dogs=AfterfallConfig.HOUND_ENCOUNTERS;
        boolean a=outbreak.get(),b=blooms.get(),c=dogs.get();
        try {
            outbreak.set(true); blooms.set(true); dogs.set(true);
            var pool=WeightedRandomList.create(new SpawnerData(EntityType.ZOMBIE,10,1,3));
            var list=NeoForge.EVENT_BUS.post(new LevelEvent.PotentialSpawns(h.getLevel(),
                    MobCategory.MONSTER,h.absolutePos(net.minecraft.core.BlockPos.ZERO),pool)).getSpawnerDataList();
            var plant=list.stream().filter(e->e.type==Population.BLOOM.get()).findFirst().orElseThrow();
            var pack=list.stream().filter(e->e.type==Population.HOUND.get()).findFirst().orElseThrow();
            h.assertTrue(plant.getWeight().asInt()==1 && plant.maxCount==1 && pack.getWeight().asInt()==6,"rarity");
        } finally { outbreak.set(a); blooms.set(b); dogs.set(c); }
        h.succeed();
    }
    @GameTest(template="empty")
    public static void solidCover(GameTestHelper h) {
        var b=h.spawnWithNoFreeWill(Population.BLOOM.get(),2,1,3);
        var s=h.spawnWithNoFreeWill(Population.HUMAN.get(),5,1,3);
        h.assertTrue(b.reaches(s,5),"open path");
        h.setBlock(4,1,3,Blocks.STONE); h.setBlock(4,2,3,Blocks.STONE);
        h.assertTrue(!b.reaches(s,5),"spores through stone");
        b.pulse();
        h.assertTrue(s.getHealth()==s.getMaxHealth() && !s.hasEffect(MobEffects.WEAKNESS),"covered target");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void sporeRange(GameTestHelper h) {
        var b=h.spawnWithNoFreeWill(Population.BLOOM.get(),3,1,3);
        var p=h.makeMockPlayer(GameType.SURVIVAL);
        p.moveTo(b.position().add(0,0,5.2));
        h.assertTrue(!b.reaches(p,5) && b.reaches(p,6),"warning outside range");
        var safe=h.makeMockPlayer(GameType.CREATIVE);
        safe.moveTo(b.position().add(1,0,0));
        h.assertTrue(!b.reaches(safe,5),"creative player");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void maskConsumption(GameTestHelper h) {
        var s=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
        var mask=new ItemStack(Afterfall.GAS_MASK.get());
        mask.setDamageValue(GasMask.CAPACITY-1);
        s.setItemSlot(EquipmentSlot.MAINHAND,mask);
        s.setItemSlot(EquipmentSlot.HEAD,new ItemStack(Items.IRON_HELMET));
        h.assertTrue(GasMask.filter(s)<0 && mask.getDamageValue()==179,"helmet or held mask counted");
        s.setItemSlot(EquipmentSlot.MAINHAND,ItemStack.EMPTY);
        s.setItemSlot(EquipmentSlot.HEAD,mask);
        h.assertTrue(GasMask.filter(s)==0 && GasMask.filter(s)<0 && !mask.isEmpty(),"last charge");
        var p=h.makeMockPlayer(GameType.SURVIVAL);
        p.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND,mask.copy());
        p.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND,new ItemStack(Items.CHARCOAL,2));
        p.setShiftKeyDown(true);
        Afterfall.GAS_MASK.get().use(h.getLevel(),p,net.minecraft.world.InteractionHand.MAIN_HAND);
        h.assertTrue(p.getOffhandItem().getCount()==1 && p.getMainHandItem().getDamageValue()==0,"refill");
        h.succeed();
    }
    @GameTest(template="empty")
    public static void noDoubleDose(GameTestHelper h) {
        var a=h.spawnWithNoFreeWill(Population.BLOOM.get(),2,1,3);
        var b=h.spawnWithNoFreeWill(Population.BLOOM.get(),4,1,3);
        var s=h.spawnWithNoFreeWill(Population.HUMAN.get(),3,1,3);
        var mask=new ItemStack(Afterfall.GAS_MASK.get());
        s.setItemSlot(EquipmentSlot.HEAD,mask);
        a.pulse(); b.pulse();
        h.assertTrue(mask.getDamageValue()==1 && !s.hasEffect(MobEffects.WEAKNESS)
                && s.getHealth()==s.getMaxHealth(),"overlapping clouds");
        h.succeed();
    }
    @SuppressWarnings("removal")
    @GameTest(template="empty")
    public static void northGearSockets(GameTestHelper h) {
        var p=h.makeMockServerPlayerInLevel();
        try {
            var gear=new CompoundTag();
            var persisted=new CompoundTag();
            persisted.put("AfterfallV3",gear);
            p.getPersistentData().put("PlayerPersisted",persisted);
            var face=north("gas_mask");
            gear.put("i92",face.save(p.registryAccess()));
            h.assertTrue(GasMask.filter(p)<0,"missing cartridge");
            var cartridge=north("filter");
            cartridge.setDamageValue(179);
            CustomData.update(DataComponents.CUSTOM_DATA,face,t->t.put("afnorth_filter",cartridge.save(p.registryAccess())));
            gear.put("i92",face.save(p.registryAccess()));
            h.assertTrue(GasMask.filter(p)==0 && GasMask.filter(p)<0,"face slot consumption and exhaustion");
            cartridge.setDamageValue(0);
            var dust=north("dust_mask");
            CustomData.update(DataComponents.CUSTOM_DATA,dust,t->t.put("afnorth_filter",cartridge.save(p.registryAccess())));
            gear.put("i92",dust.save(p.registryAccess()));
            h.assertTrue(GasMask.filter(p)<0,"dust mask counted");
            var hood=north("sealed_hood");
            CustomData.update(DataComponents.CUSTOM_DATA,hood,t->t.put("afnorth_filter",cartridge.save(p.registryAccess())));
            p.setItemSlot(EquipmentSlot.HEAD,hood);
            h.assertTrue(GasMask.filter(p)==179 && GasMask.filter(p)==178,"hood consumption");
        } finally {
            // A mock player left at the world spawn can despawn distant monsters in adjacent tests.
            p.discard();
        }
        h.succeed();
    }
}
