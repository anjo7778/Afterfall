package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class CivilianAlarmGameTest {
    private CivilianAlarmGameTest() {}

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void reflectedDamageDoesNotCloseTheClinic(GameTestHelper h) {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "isolated server required");
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var personnel = AfterfallConfig.PERSONNEL;
        var infection = AfterfallConfig.INFECTION;
        boolean o = outbreak.get(), p = personnel.get(), i = infection.get();
        var caller = h.spawnWithNoFreeWill(EntityType.VILLAGER, 3, 1, 4);
        var witness = h.spawnWithNoFreeWill(EntityType.VILLAGER, 2, 1, 4);
        var zombie = h.spawnWithNoFreeWill(EntityType.ZOMBIE, 3, 1, 5);
        var medic = Responder.Role.MEDIC.type.get().create(level);
        try {
            outbreak.set(true);
            personnel.set(true);
            infection.set(false);
            var post = new BlockPos(4, 1, 4);
            h.setBlock(post.below(), Blocks.STONE);
            h.setBlock(post, Blocks.BELL);
            medic.station(h.absolutePos(post));
            var site = h.absolutePos(post.east());
            medic.moveTo(site.getX() + 0.5, site.getY(), site.getZ() + 0.5, 0, 0);
            caller.setSilent(false);
            var memory = MemoryModuleType.HEARD_BELL_TIME;
            h.assertTrue(level.addFreshEntity(medic) && LocalResponders.available(medic)
                    && !CivilianAlerts.inDanger(witness), "clinic not ready before damage");
            var reflected = level.damageSources().thorns(zombie);
            float before = caller.getHealth();
            h.assertTrue(reflected.getDirectEntity() == zombie && caller.hurt(reflected, 2)
                    && caller.getHealth() < before, "no reflected damage");
            h.assertTrue(!witness.getBrain().hasMemoryValue(memory) && !medic.alerted()
                    && LocalResponders.available(medic), "reflection caused a false alarm");
            caller.invulnerableTime = 0;
            h.assertTrue(caller.hurt(level.damageSources().mobAttack(zombie), 3)
                    && witness.getBrain().hasMemoryValue(memory) && medic.alerted()
                    && !LocalResponders.available(medic), "reflection masked the real attack");
            h.assertTrue(!CivilianAlerts.ready(caller, level.getGameTime() + 199),
                    "the real distress call was not rate limited");
            LogUtils.getLogger().info("AF_DISTRESS PASS reflected=damageOnly direct=shelter medic=paused");
        } finally {
            caller.discard();
            witness.discard();
            zombie.discard();
            medic.discard();
            infection.set(i);
            personnel.set(p);
            outbreak.set(o);
        }
        h.succeed();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "empty")
    public static void closedClinicStillWarnsAsCivilian(GameTestHelper h) {
        var level = h.getLevel();
        var cleric = h.spawnWithNoFreeWill(EntityType.VILLAGER, 0, 1, 0);
        try {
            cleric.setVillagerData(cleric.getVillagerData().setProfession(VillagerProfession.CLERIC));
            var district = District.at(cleric.getBlockX(), cleric.getBlockZ());
            var neighbor = new District(district.x() + 1, district.z());
            long seed = level.getSeed();
            var data = new RegionalOutbreak();
            var station = Component.translatable("message.afterfall.warning.cleric", cleric.getDisplayName());
            var civilian = Component.translatable("message.afterfall.warning.adult", cleric.getDisplayName());
            for (int n = 0; n < District.MAX_AID; n++) h.assertTrue(data.useAid(seed, district), "initial aid");
            for (int n = 0; n < District.MAX_LOSSES; n++) data.recordLoss(neighbor);
            h.assertTrue(CivilianAlerts.clinicWarning(cleric, data, seed).equals(station),
                    "empty stock or losses across a border closed the clinic");
            for (int n = 0; n < District.MAX_LOSSES; n++) data.recordLoss(district);
            var saved = data.save(new CompoundTag(), level.registryAccess());
            var back = RegionalOutbreak.load(saved, level.registryAccess());
            h.assertTrue(back.readable() && back.report(seed, district).stage() == District.Stage.OFFLINE
                    && CivilianAlerts.clinicWarning(cleric, back, seed).equals(civilian)
                    && !back.isDirty(), "a closed post still claimed to be a station after reload");
            LogUtils.getLogger().info("AF_DISTRESS PASS empty=station neighborClosed=station localClosed=civilian");
        } finally {
            cleric.discard();
        }
        h.succeed();
    }
}
