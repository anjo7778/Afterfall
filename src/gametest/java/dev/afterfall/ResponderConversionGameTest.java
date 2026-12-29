package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingConversionEvent;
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

    private static boolean hasMarker(Responder medic) {
        return medic.getOffhandItem().is(Items.PAPER) && medic.getOffhandItem().getCount() == 7;
    }

    private static Responder rejoin(GameTestHelper h, Responder source, Entity.RemovalReason reason) {
        var state = source.saveWithoutId(new CompoundTag());
        source.remove(reason);
        var medic = Responder.Role.MEDIC.type.get().create(h.getLevel());
        medic.load(state);
        h.assertTrue(h.getLevel().addFreshEntity(medic) && medic.getUUID().equals(source.getUUID())
                && Infection.remaining(medic) == 1 && hasMarker(medic), "lost patient or marker on " + reason);
        return medic;
    }

    private static Villager patient(GameTestHelper h) {
        var villager = h.spawnWithNoFreeWill(EntityType.VILLAGER, 4, 2, 4);
        villager.setVillagerData(villager.getVillagerData().setProfession(VillagerProfession.CLERIC));
        villager.setVillagerXp(7);
        villager.setCustomName(Component.literal("East Clinic"));
        villager.getInventory().setItem(0, new ItemStack(Items.BREAD, 3));
        villager.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.PAPER, 11));
        villager.setDropChance(EquipmentSlot.OFFHAND, 0.75F);
        h.assertTrue(Infection.expose(villager, Exposure.BITE, EquipmentSlot.HEAD, 0), "civilian infection missing");
        for (int i = 1; i < Infection.ONSET; i++) Infection.second(villager);
        return villager;
    }

    private static void checkPatient(GameTestHelper h, Villager villager) {
        var food = villager.getInventory().getItem(0);
        h.assertTrue(villager.isAlive() && h.getLevel().getEntity(villager.getUUID()) == villager
                && Infection.remaining(villager) == 1 && villager.getVillagerXp() == 7
                && villager.getVillagerData().getProfession() == VillagerProfession.CLERIC
                && food.is(Items.BREAD) && food.getCount() == 3
                && villager.getOffhandItem().is(Items.PAPER) && villager.getOffhandItem().getCount() == 11,
                "rejected or rolled-back replacement lost a civilian or inventory");
    }

    private static Villager checkPre(GameTestHelper h, Responder medic, Villager patient) {
        var level = h.getLevel();
        var id = patient.getUUID();
        int[] counts = new int[3];
        Consumer<LivingConversionEvent.Pre> pre = event -> {
            if (event.getEntity() == medic) {
                h.assertTrue(event.getOutcome() == EntityType.ZOMBIE && ++counts[0] == 1, "nested medic Pre");
                Infection.second(medic);
                event.setCanceled(true);
            } else if (id.equals(event.getEntity().getUUID())) {
                h.assertTrue(event.getOutcome() == EntityType.ZOMBIE_VILLAGER, "wrong civilian outcome");
                if (++counts[1] == 1) {
                    event.setConversionTimer(41); // Retry in three loaded seconds, including across restore.
                    event.setCanceled(true);
                } else {
                    h.assertTrue(Infection.suppress(event.getEntity()), "treatment during Pre rejected");
                }
            }
        };
        Consumer<EntityJoinLevelEvent> join = event -> {
            if (event.getLevel() == level && event.getEntity() instanceof Zombie) counts[2]++;
        };
        NeoForge.EVENT_BUS.addListener(LivingConversionEvent.Pre.class, pre);
        NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, join);
        try {
            Infection.second(medic);
            Infection.second(patient);
            h.assertTrue(counts[0] == 1 && counts[1] == 1 && medic.isAlive() && hasMarker(medic)
                    && Infection.remaining(medic) == 1 && !medic.onDuty() && patient.isAlive()
                    && Infection.remaining(patient) == 3, "veto or timer ignored");
            var saved = patient.saveWithoutId(new CompoundTag());
            patient.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var back = EntityType.VILLAGER.create(level);
            back.load(saved);
            h.assertTrue(level.addFreshEntity(back) && back.getUUID().equals(id) && Infection.remaining(back) == 3,
                    "lost conversion delay on restore");
            Infection.second(back);
            Infection.second(back);
            checkPatient(h, back);
            h.assertTrue(counts[1] == 1 && Infection.reserve(back) == 0, "early retry");
            Infection.second(back);
            checkPatient(h, back);
            h.assertTrue(counts[1] == 2 && counts[2] == 0 && Infection.reserve(back) == Infection.DOSE,
                    "unexpected admission or lost treatment during Pre");
            for (int i = 0; i < Infection.DOSE; i++) Infection.second(back);
            checkPatient(h, back);
            return back;
        } finally {
            NeoForge.EVENT_BUS.unregister(join);
            NeoForge.EVENT_BUS.unregister(pre);
        }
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
        var order = new StringBuilder();
        var posts = new ArrayList<LivingConversionEvent.Post>();
        var civilianPosts = new ArrayList<LivingConversionEvent.Post>();
        Consumer<EntityLeaveLevelEvent> leave = event -> {
            if (event.getEntity() instanceof Responder r && r.assignedTo(bell) && r.role == Responder.Role.MEDIC) {
                order.append(r.getRemovalReason() == Entity.RemovalReason.UNLOADED_TO_CHUNK ? 'U' : 'D');
            }
        };
        Consumer<LivingConversionEvent.Post> post = event -> {
            if (event.getEntity() instanceof Villager v && v.level() == level && area.contains(v.position())) {
                civilianPosts.add(event);
            }
            if (event.getEntity() instanceof Responder r && r.assignedTo(bell)) {
                posts.add(event);
                order.append('P');
                h.assertTrue(r.getRemovalReason() == Entity.RemovalReason.DISCARDED && hasMarker(r)
                        && level.getEntity(event.getOutcome().getUUID()) == event.getOutcome(),
                        "conversion notification did not identify the committed pair");
            }
        };
        NeoForge.EVENT_BUS.addListener(EntityLeaveLevelEvent.class, leave);
        NeoForge.EVENT_BUS.addListener(LivingConversionEvent.Post.class, post);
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
            medic.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.PAPER, 7));
            var civilian = checkPre(h, medic, patient(h));
            h.assertTrue(posts.isEmpty() && civilianPosts.isEmpty() && losses(level, ledger, district) == before,
                    "conversion denied before admission notified or charged");
            LogUtils.getLogger().info("AF_TURN PRE medicVeto=1 civilianVeto=1 timerTicks=41 restoredSeconds=3 treated=1 joins=0 posts=0 losses=0");
            int[] vetoes = {0, 0};
            Consumer<EntityJoinLevelEvent> veto = event -> {
                if (event.getLevel() == level && !event.loadedFromDisk()
                        && event.getEntity().getType() == EntityType.ZOMBIE && area.contains(event.getEntity().position())) {
                    vetoes[0]++;
                    if (vetoes[0] == 1) Infection.second(medic); // Reentry during the join callback.
                    event.setCanceled(true);
                } else if (event.getLevel() == level && event.getEntity() instanceof ZombieVillager
                        && event.getEntity().position().equals(civilian.position())) {
                    if (++vetoes[1] == 1) Infection.second(civilian);
                    event.setCanceled(true);
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, veto);
            try {
                Infection.second(medic);
                Infection.second(civilian);
                LogUtils.getLogger().info("AF_CIVILIAN veto={} alive={} held={} losses={}", vetoes[1],
                        civilian.isAlive(), civilian.getOffhandItem().getCount(), losses(level, ledger, district) - before);
                checkPatient(h, civilian);
                h.assertTrue(vetoes[1] == 1 && civilianPosts.isEmpty(), "civilian veto reentered or notified");
            } finally {
                NeoForge.EVENT_BUS.unregister(veto);
            }
            int rejected = losses(level, ledger, district) - before;
            LogUtils.getLogger().info("AF_TURN veto={} alive={} losses={}", vetoes[0], medic.isAlive(), rejected);
            h.assertTrue(vetoes[0] == 1 && level.getEntitiesOfClass(Zombie.class, area).isEmpty(), "veto missed");
            h.assertTrue(level.getEntity(medic.getUUID()) == medic && medic.isAlive() && rejected == 0
                    && Infection.remaining(medic) == 1 && !medic.onDuty(), "veto erased or charged the medic");

            // Unrelated same-tick removal after a veto must not be mistaken for a conversion.
            var returned = rejoin(h, medic, Entity.RemovalReason.DISCARDED);
            h.assertTrue(returned.assignedTo(bell) && !returned.onDuty() && posts.isEmpty(), "false turn on rejoin");

            // Even an accepted join can roll back when a listener treats the source before commit.
            Consumer<EntityJoinLevelEvent> treat = event -> {
                if (event.getLevel() == level && event.getEntity().getType() == EntityType.ZOMBIE
                        && area.contains(event.getEntity().position())) {
                    h.assertTrue(Infection.suppress(returned), "late treatment failed");
                } else if (event.getLevel() == level && event.getEntity() instanceof ZombieVillager
                        && event.getEntity().position().equals(civilian.position())) {
                    h.assertTrue(Infection.suppress(civilian), "late civilian treatment failed");
                }
            };
            NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, treat);
            try {
                Infection.second(returned);
                Infection.second(civilian);
                checkPatient(h, civilian);
                h.assertTrue(Infection.reserve(civilian) == Infection.DOSE && civilianPosts.isEmpty(),
                        "civilian suppression lost or rollback notified");
            } finally {
                NeoForge.EVENT_BUS.unregister(treat);
            }
            h.assertTrue(returned.isAlive() && hasMarker(returned) && posts.isEmpty()
                    && level.getEntitiesOfClass(Zombie.class, area).isEmpty()
                    && losses(level, ledger, district) == before, "rolled-back join notified or charged");
            var restored = rejoin(h, returned, Entity.RemovalReason.UNLOADED_TO_CHUNK);
            h.assertTrue(restored.assignedTo(bell) && restored.onDuty() && Infection.reserve(restored) == Infection.DOSE
                    && posts.isEmpty(), "lost treatment or false turn on unload");
            for (int i = 0; i < Infection.DOSE; i++) Infection.second(restored);
            h.assertTrue(!restored.onDuty() && Infection.remaining(restored) == 1, "dose advanced infection");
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
            var result = replacements.getFirst();
            h.assertTrue(result.getOffhandItem().isEmpty() && posts.size() == 1
                    && posts.getFirst().getEntity() == restored && posts.getFirst().getOutcome() == result
                    && order.toString().equals("DUDP"), "expected two unrelated removals then one committed post " + order);
            var snapshot = result.saveWithoutId(new CompoundTag());
            result.discard();
            var reopenedZombie = EntityType.ZOMBIE.create(level);
            reopenedZombie.load(snapshot);
            h.assertTrue(level.addFreshEntity(reopenedZombie) && reopenedZombie.getUUID().equals(result.getUUID())
                    && reopenedZombie.getOffhandItem().isEmpty() && posts.size() == 1,
                    "reloading outcome repeated notification or cloned marker");
            var saved = ledger.save(new CompoundTag(), level.registryAccess());
            var reopened = RegionalOutbreak.load(saved, level.registryAccess());
            h.assertTrue(reopened.readable() && reopened.posted(district)
                    && losses(level, reopened, district) == before + 1 && !ResponseTeam.deploy(level, bell, reopened)
                    && LocalResponders.staff(level, bell, true) == null, "repeat loss or replacement medic");
            LogUtils.getLogger().info("AF_TURN PASS vetoPost=0 rollbackPost=0 order={} post=1 losses=1 survivors=3 redeployed=0", order);
            for (int i = 0; i < Infection.DOSE; i++) Infection.second(civilian);
            Infection.second(civilian);
            var patients = level.getEntitiesOfClass(ZombieVillager.class, area);
            h.assertTrue(civilian.isRemoved() && civilian.getOffhandItem().isEmpty()
                    && patients.size() == 1 && losses(level, ledger, district) == before + 2, "bad civilian retry");
            var patient = patients.getFirst();
            h.assertTrue(civilianPosts.size() == 1 && civilianPosts.getFirst().getEntity() == civilian
                    && civilianPosts.getFirst().getOutcome() == patient, "wrong civilian conversion pair");
            h.assertTrue(patient.getOffhandItem().is(Items.PAPER) && patient.getOffhandItem().getCount() == 11
                    && patient.saveWithoutId(new CompoundTag()).getList("HandDropChances", Tag.TAG_FLOAT).getFloat(1) == 0.75F
                    && patient.getVillagerData().getProfession() == VillagerProfession.CLERIC
                    && patient.getVillagerXp() == 7 && civilian.getCustomName().equals(patient.getCustomName()),
                    "civilian identity or equipment lost after successful retry");
            LogUtils.getLogger().info("AF_CIVILIAN PASS veto=1 rollback=1 retry=1 held=11 newLoss=1");
            h.succeed();
        } finally {
            NeoForge.EVENT_BUS.unregister(post);
            NeoForge.EVENT_BUS.unregister(leave);
            level.getEntitiesOfClass(Responder.class, area).forEach(Responder::discard);
            level.getEntitiesOfClass(Zombie.class, area).forEach(Zombie::discard);
            infection.set(oldInfection);
            staff.set(oldStaff);
            outbreak.set(oldOutbreak);
        }
    }
}
