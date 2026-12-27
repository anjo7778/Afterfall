package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** An infected member of a finite team must survive a rejected replacement. */
@GameTestHolder(Afterfall.MOD_ID)
public final class ResponderConversionGameTest {
    private static int losses(ServerLevel level, RegionalOutbreak data, District district) {
        var rows = data.save(new CompoundTag(), level.registryAccess()).getList("Districts", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.getCompound(i);
            if (row.getInt("X") == district.x() && row.getInt("Z") == district.z()) return row.getInt("Losses");
        }
        throw new IllegalStateException("no deployment record");
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch", timeoutTicks = 3500)
    public static void rejectedMedicConversion(GameTestHelper h) {
        h.assertTrue(h.getLevel().getServer() instanceof GameTestServer, "disposable server required");
        // Keep this world's real district ledger out of the earlier service trials.
        h.runAfterDelay(3200, () -> conversion(h));
    }

    private static void conversion(GameTestHelper h) {
        var level = h.getLevel();
        var local = new BlockPos(4, 1, 4);
        var bell = h.absolutePos(local);
        var district = District.at(bell.getX(), bell.getZ());
        var area = new AABB(bell).inflate(4);
        var outbreak = AfterfallConfig.ALPHA1_OUTBREAK;
        var staff = AfterfallConfig.PERSONNEL;
        var infection = AfterfallConfig.INFECTION;
        boolean oldOutbreak = outbreak.get(), oldStaff = staff.get(), oldInfection = infection.get();
        try {
            outbreak.set(true);
            staff.set(true);
            infection.set(true);
            for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++) {
                h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
            h.setBlock(local, Blocks.BELL);
            var ledger = RegionalOutbreak.get(level);
            h.assertTrue(ResponseTeam.deploy(level, bell, ledger), "no initial deployment");
            int before = losses(level, ledger, district);
            h.assertTrue(before < District.MAX_LOSSES, "loss counter saturated");
            var medic = (Responder) LocalResponders.staff(level, bell, true);
            h.assertTrue(medic != null && Infection.expose(medic, Exposure.BITE, EquipmentSlot.HEAD, 0),
                    "missing or uninfected medic");
            for (int i = 1; i < Infection.ONSET; i++) Infection.second(medic);
            h.assertTrue(Infection.remaining(medic) == 1 && !medic.onDuty(), "expected last second off duty");

            medic.setCustomName(Component.literal("Clinic One"));
            medic.setCustomNameVisible(true);
            int[] vetoes = {0};
            Consumer<EntityJoinLevelEvent> veto = event -> {
                if (event.getLevel() == level && !event.loadedFromDisk()
                        && event.getEntity().getType() == EntityType.ZOMBIE && area.contains(event.getEntity().position())) {
                    vetoes[0]++;
                    if (vetoes[0] == 1) Infection.second(medic); // Reentry during the join callback.
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, veto);
            try {
                Infection.second(medic);
            } finally {
                NeoForge.EVENT_BUS.unregister(veto);
            }
            int rejected = losses(level, ledger, district) - before;
            LogUtils.getLogger().info("AF_TURN veto={} alive={} losses={}", vetoes[0], medic.isAlive(), rejected);
            h.assertTrue(vetoes[0] == 1 && level.getEntitiesOfClass(Zombie.class, area).isEmpty(), "veto missed");
            h.assertTrue(level.getEntity(medic.getUUID()) == medic && medic.isAlive() && rejected == 0
                    && Infection.remaining(medic) == 1 && !medic.onDuty(), "veto erased or charged the medic");

            var state = medic.saveWithoutId(new CompoundTag());
            medic.discard();
            var restored = Responder.Role.MEDIC.type.get().create(level);
            restored.load(state);
            h.assertTrue(level.addFreshEntity(restored) && restored.getUUID().equals(medic.getUUID())
                    && restored.assignedTo(bell) && Infection.remaining(restored) == 1 && !restored.onDuty(),
                    "vetoed medic failed to rejoin");
            Infection.second(restored);
            Infection.second(restored);
            var replacements = level.getEntitiesOfClass(Zombie.class, area);
            h.assertTrue(restored.isRemoved() && level.getEntity(restored.getUUID()) == null
                    && replacements.size() == 1 && replacements.getFirst().isAlive()
                    && replacements.getFirst().getType() == EntityType.ZOMBIE
                    && replacements.getFirst().getMainHandItem().isEmpty()
                    && replacements.getFirst().isPersistenceRequired() && replacements.getFirst().isCustomNameVisible()
                    && medic.getCustomName().equals(replacements.getFirst().getCustomName())
                    && level.getEntitiesOfClass(Responder.class, area).size() == 3, "bad successful replacement");
            var saved = ledger.save(new CompoundTag(), level.registryAccess());
            var reopened = RegionalOutbreak.load(saved, level.registryAccess());
            h.assertTrue(reopened.readable() && reopened.posted(district)
                    && losses(level, reopened, district) == before + 1 && !ResponseTeam.deploy(level, bell, reopened)
                    && LocalResponders.staff(level, bell, true) == null, "repeat loss or replacement medic");
            LogUtils.getLogger().info("AF_TURN PASS rejoined=1 converted=1 losses=1 survivors=3 redeployed=0");
            h.succeed();
        } finally {
            level.getEntitiesOfClass(Responder.class, area).forEach(Responder::discard);
            level.getEntitiesOfClass(Zombie.class, area).forEach(Zombie::discard);
            infection.set(oldInfection);
            staff.set(oldStaff);
            outbreak.set(oldOutbreak);
        }
    }
}
