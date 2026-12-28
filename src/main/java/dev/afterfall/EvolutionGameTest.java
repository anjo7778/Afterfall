package dev.afterfall;

import java.util.EnumSet;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class EvolutionGameTest {
    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void gatesAndPersistence(GameTestHelper helper) {
        var random = RandomSource.create(2841L);
        var seen = EnumSet.noneOf(Strain.class);
        for (int day = 1; day <= 65; day++) {
            for (int i = 0; i < 256; i++) {
                boolean night = i % 2 == 0;
                var type = Strain.choose(day, night, false, false, random);
                helper.assertTrue(type.day <= day && (night || type != Strain.NIGHT_HUNTER), "premature spawn");
                seen.add(type);
            }
        }
        helper.assertTrue(seen.size() == 16, "unreachable infected " + EnumSet.complementOf(seen));
        for (var type : seen) {
            var original = Population.ZOMBIE.get().create(helper.getLevel());
            original.configure(type);
            original.strikeHead(10, false, false, true);
            var tag = new CompoundTag();
            original.addAdditionalSaveData(tag);
            var loaded = Population.ZOMBIE.get().create(helper.getLevel());
            loaded.readAdditionalSaveData(tag);
            helper.assertTrue(loaded.strain() == type && loaded.shell() == original.shell()
                    && loaded.plate() == original.plate(), "lost " + type);
            if (type == Strain.CRAWLER) helper.assertTrue(loaded.getBbHeight() < 1, "crawler too tall");
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    @PrefixGameTestTemplate(false)
    public static void armorAndShotLocation(GameTestHelper helper) {
        var infected = Population.ZOMBIE.get().create(helper.getLevel());
        infected.configure(Strain.THICKSKULL);
        var arrow = EntityType.ARROW.create(helper.getLevel());
        arrow.setPos(0, 1.7, -1);
        arrow.setDeltaMovement(0, 0, 2);
        helper.assertTrue(infected.headHit(arrow), "headshot missed");
        arrow.setPos(0, .8, -1);
        helper.assertTrue(!infected.headHit(arrow), "body hit counted as headshot");
        helper.assertTrue(infected.strikeHead(20, false, false, true) < 4, "shell failed");
        helper.assertTrue(infected.shell() > 0 && infected.shell() < Strain.THICKSKULL.shell, "no wear");
        infected.strikeHead(20, false, false, true);
        helper.assertTrue(infected.shell() == 0 && infected.strikeHead(20, false, false, true) == 20, "broken shell");
        infected.configure(Strain.SCREAMER);
        infected.moveTo(helper.absolutePos(net.minecraft.core.BlockPos.ZERO).getCenter());
        infected.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
        helper.assertTrue(infected.strikeHead(16, false, false, true) < 4, "cross-type helmet ignored");
        infected.strikeHead(60, false, false, true);
        helper.assertTrue(infected.getItemBySlot(EquipmentSlot.HEAD).isEmpty(), "helmet stayed attached");
        helper.assertTrue(Protection.hit(10, 24, 24, true, false).damage()
                > Protection.hit(10, 24, 24, false, false).damage(), "piercing ignored");
        helper.assertTrue(Protection.hit(10, 24, 24, false, true).remaining()
                < Protection.hit(10, 24, 24, false, false).remaining(), "impact force ignored");
        helper.succeed();
    }
}
