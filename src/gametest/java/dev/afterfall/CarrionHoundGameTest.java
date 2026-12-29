package dev.afterfall;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.biome.MobSpawnSettings.SpawnerData;
import net.minecraft.util.random.WeightedRandomList;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static dev.afterfall.InfectedAnatomy.Part.*;

@GameTestHolder(Afterfall.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CarrionHoundGameTest {
    private static void fixture(GameTestHelper h,java.util.function.Consumer<CarrionHound> test) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer,"test world required");
        var outbreak=AfterfallConfig.ALPHA1_OUTBREAK;
        var rescue=AfterfallConfig.FIELD_RESCUE;
        var anatomy=AfterfallConfig.INFECTED_ANATOMY;
        boolean o=outbreak.get(),r=rescue.get(),a=anatomy.get();
        var p=h.spawnWithNoFreeWill(Population.HOUND.get(),3,1,3);
        try {
            outbreak.set(true); rescue.set(true); anatomy.set(true);
            p.setNoAi(false);
            test.accept(p);
        } finally {
            p.discard();
            outbreak.set(o); rescue.set(r); anatomy.set(a);
        }
        h.succeed();
    }

    @GameTest(template="empty")
    public static void uncommonPack(GameTestHelper h) {
        fixture(h,d->{
            var dog=AfterfallConfig.HOUND_ENCOUNTERS;
            var bear=AfterfallConfig.PALLBEARER_ENCOUNTERS;
            var knell=AfterfallConfig.KNELLBACK_ENCOUNTERS;
            var seconds=AfterfallConfig.CORPSE_SECONDS;
            boolean a=dog.get(),b=bear.get(),c=knell.get();
            int time=seconds.get();
            var pool=WeightedRandomList.create(new SpawnerData(EntityType.ZOMBIE,10,1,3));
            try {
                dog.set(true); bear.set(true); knell.set(true); seconds.set(60);
                var list=NeoForge.EVENT_BUS.post(new LevelEvent.PotentialSpawns(h.getLevel(),
                        MobCategory.MONSTER,d.blockPosition(),pool)).getSpawnerDataList();
                h.assertTrue(list.size()==4,"unexpected pool");
                var pack=list.stream().filter(e->e.type==Population.HOUND.get()).findFirst().orElseThrow();
                h.assertTrue(pack.getWeight().asInt()==6 && pack.minCount==2 && pack.maxCount==3,"uncommon pack");
                for (var type:java.util.List.of(Population.PALLBEARER.get(),Population.KNELLBACK.get(),Population.ZOMBIE.get())) {
                    var e=list.stream().filter(entry->entry.type==type).findFirst().orElseThrow();
                    h.assertTrue(e.getWeight().asInt()==(type==Population.ZOMBIE.get()?100:1),"weight "+type);
                }
                dog.set(false);
                var off=NeoForge.EVENT_BUS.post(new LevelEvent.PotentialSpawns(h.getLevel(),
                        MobCategory.MONSTER,d.blockPosition(),pool)).getSpawnerDataList();
                h.assertTrue(off.size()==3 && !off.contains(pack),"hound switch");
            } finally {
                dog.set(a); bear.set(b); knell.set(c); seconds.set(time);
            }
        });
    }

    @GameTest(template="empty")
    public static void hungerAndRisk(GameTestHelper h) {
        fixture(h,d->{
            var lone=h.spawnWithNoFreeWill(Population.HUMAN.get(),4,1,3);
            try {
                d.hunger(45); h.assertTrue(!d.prey(lone),"hunts too early");
                d.hunger(70); h.assertTrue(d.prey(lone),"ignored isolated survivor");
                var ally=h.spawnWithNoFreeWill(Population.HUMAN.get(),4,1,4);
                try {
                    h.assertTrue(!d.prey(lone),"ignored group protection");
                    d.hunger(95); h.assertTrue(d.prey(lone),"desperate pack");
                    d.setHealth(5); h.assertTrue(!d.prey(lone),"should retreat");
                } finally { ally.discard(); }
            } finally { lone.discard(); }
        });
    }

    @GameTest(template="empty")
    public static void houndClaims(GameTestHelper h) {
        fixture(h,d->{
            h.assertTrue(CarrionHound.raw(Items.BEEF.getDefaultInstance()) &&
                    !CarrionHound.raw(Items.ROTTEN_FLESH.getDefaultInstance()),"bait");
            var body=new Remains(Population.REMAINS.get(),h.getLevel());
            body.moveTo(d.position().add(.4,0,0)); body.tickCount=50;
            body.look().putString("player","tester");
            h.assertTrue(!body.take(d),"player stolen");
            body.look().remove("player");
            body.look().putString("strain","walker");
            h.assertTrue(body.take(d) && !body.take(d) && body.grip()==d.getId(),"exclusive grip");
            body.dropFrom(d);
            d.wounds(JAW.set(0,2));
            h.assertTrue(!d.canBite() && !body.take(d) && body.grip()==0,"jaw damage");
        });
    }

    @GameTest(template="empty")
    public static void houndDirection(GameTestHelper h) {
        fixture(h,d->{
            d.setYBodyRot(180);
            var arrow=EntityType.ARROW.create(h.getLevel());
            arrow.setPos(d.position().add(.42,.46,-2));
            arrow.setDeltaMovement(0,0,3);
            d.hurt(h.getLevel().damageSources().arrow(arrow,null),5);
            h.assertTrue(RIGHT_ARM.destroyed(d.wounds()) && !LEFT_ARM.hurt(d.wounds()),"wrong foreleg");
            d.setYBodyRot(0);
            h.assertTrue(CarrionHound.zone(d,d.position().add(.42,.46,-.6))==LEFT_LEG,"turned hind leg");
            h.assertTrue(CarrionHound.zone(d,d.position().add(0,.87,.57))==JAW,"jaw");
        });
    }

    @GameTest(template="empty")
    public static void houndPersistence(GameTestHelper h) {
        fixture(h,d->{
            d.coat(2); d.hunger(85); d.wounds(GUT.set(0,2));
            var tag=new CompoundTag(); d.addAdditionalSaveData(tag);
            var copy=Population.HOUND.get().create(h.getLevel());
            copy.readAdditionalSaveData(tag);
            h.assertTrue(copy.coat()==2 && copy.hunger()==85 && GUT.destroyed(copy.wounds()),"reload");
            tag.putInt("Hunger",-6); tag.putInt("Coat",8); copy.readAdditionalSaveData(tag);
            h.assertTrue(copy.coat()==2 && copy.hunger()==0,"save bounds");
        });
    }
}
