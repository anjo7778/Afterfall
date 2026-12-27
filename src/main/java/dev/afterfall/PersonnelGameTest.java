package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(Afterfall.MOD_ID)
public final class PersonnelGameTest {
    private PersonnelGameTest() {}

    private static void rejectedRecruits(GameTestHelper helper, BlockPos bell, RegionalOutbreak data) {
        var level = helper.getLevel();
        var district = District.at(bell.getX(), bell.getZ());
        var neighbor = helper.spawn(Responder.Role.RESCUE.type.get(), 7, 1, 7);
        neighbor.station(bell.offset(3, 0, 3));
        var before = data.report(level.getSeed(), district);
        int calls = data.remaining(level.getSeed(), district, DistrictService.HOSPITAL);
        try {
            for (var veto : Responder.Role.values()) {
                var seen = new ArrayList<Responder>();
                Consumer<EntityJoinLevelEvent> reject = event -> {
                    if (event.getLevel() != level || event.loadedFromDisk()
                            || !(event.getEntity() instanceof Responder person) || !person.assignedTo(bell)) return;
                    seen.add(person);
                    // Exercise the in-memory reentry guard without querying chunks during a join.
                    data.postTeam(district, () -> true);
                    if (person.role == veto) event.setCanceled(true);
                };
                NeoForge.EVENT_BUS.addListener(EntityJoinLevelEvent.class, reject);
                try {
                    helper.assertTrue(!ResponseTeam.deploy(level, bell, data), "posted without " + veto);
                } finally {
                    NeoForge.EVENT_BUS.unregister(reject);
                }
                helper.assertTrue(seen.size() == veto.ordinal() + 1 && seen.getLast().role == veto
                        && seen.stream().noneMatch(person -> level.getEntity(person.getUUID()) == person)
                        && !data.isDirty() && !data.posted(district), "incomplete team persisted for " + veto);
                helper.assertTrue(level.getEntity(neighbor.getUUID()) == neighbor && neighbor.isAlive()
                        && before.equals(data.report(level.getSeed(), district))
                        && calls == data.remaining(level.getSeed(), district, DistrictService.HOSPITAL),
                        "rollback changed a neighbor or supplies");
            }
        } finally {
            neighbor.discard();
        }
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void finiteRespondersAtBell(GameTestHelper helper) {
        var level = helper.getLevel();
        helper.assertTrue(level.getServer() instanceof GameTestServer, "disposable server only");
        var preview = AfterfallConfig.ALPHA1_OUTBREAK;
        var personnel = AfterfallConfig.PERSONNEL;
        var infection = AfterfallConfig.INFECTION;
        boolean oldPreview = preview.get(), oldPersonnel = personnel.get(), oldInfection = infection.get();
        var local = new BlockPos(4, 1, 4);
        var bell = helper.absolutePos(local);
        var district = District.at(bell.getX(), bell.getZ());
        var data = new RegionalOutbreak();
        var area = new AABB(bell).inflate(4);
        var visitor = helper.makeMockPlayer(GameType.SURVIVAL);
        try {
            preview.set(true);
            personnel.set(false);
            infection.set(true);
            for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++) helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            helper.setBlock(local, Blocks.BELL);
            helper.assertTrue(!ResponseTeam.deploy(level, bell, data) && !data.isDirty(), "switch off");
            personnel.set(true);
            // No two-block clearance. Trying again once the square opens must still work.
            for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++)
                helper.setBlock(new BlockPos(x, 2, z), Blocks.STONE);
            helper.assertTrue(!ResponseTeam.deploy(level, bell, data) && !data.isDirty()
                    && level.getEntitiesOfClass(Responder.class, area).isEmpty(), "blocked site reserved a roster");
            for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++)
                helper.setBlock(new BlockPos(x, 2, z), Blocks.AIR);
            for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++) {
                if (x != 4 || z != 4) helper.setBlock(new BlockPos(x, 0, z), Blocks.DIRT_PATH);
            }
            rejectedRecruits(helper, bell, data);
            helper.assertTrue(ResponseTeam.deploy(level, bell, data), "no team on village path");
            var team = level.getEntitiesOfClass(Responder.class, area);
            helper.assertTrue(team.size() == 4 && team.stream().map(r -> r.role).distinct().count() == 4,
                    "one of each role");
            for (var staff : team) {
                var copy = staff.role.type.get().create(level);
                copy.load(staff.saveWithoutId(new CompoundTag()));
                helper.assertTrue(copy.assignedTo(bell) && !copy.getMainHandItem().isEmpty()
                        && copy.getUUID().equals(staff.getUUID()), "lost staff post or equipment");
            }
            LogUtils.getLogger().info("AF_POST PASS vetoes=4 retry=4");
            var medic = team.stream().filter(s -> s.role == Responder.Role.MEDIC).findFirst().orElseThrow();
            helper.assertTrue(LocalResponders.staff(level, bell, true) == medic, "wrong medic");
            helper.assertTrue(EmergencyDispatch.request(visitor, level, bell, data, DistrictService.MILITARY)
                    .equals("military") && visitor.getInventory().countItem(Items.COOKED_BEEF) == 1, "ration");
            helper.assertTrue(Infection.expose(medic, Exposure.BITE, EquipmentSlot.HEAD, 0)
                    && LocalResponders.staff(level, bell, true) == null, "infected medic stayed on duty");
            helper.assertTrue(Infection.suppress(medic) && EmergencyDispatch.request(visitor, level, bell, data,
                    DistrictService.HOSPITAL).equals("hospital"), "treated medic failed to return");
            medic.alert(level.getGameTime() + CivilianAlerts.SHELTER_TICKS);
            var interrupted = Responder.Role.MEDIC.type.get().create(level);
            interrupted.load(medic.saveWithoutId(new CompoundTag()));
            helper.assertTrue(interrupted.onDuty() && interrupted.alerted() && !LocalResponders.available(interrupted)
                    && !EmergencyDispatch.request(visitor, level, bell, data, DistrictService.HOSPITAL).equals("hospital"),
                    "reload bypassed the medic's safety hold");
            medic.discard();
            var substitute = helper.spawnWithNoFreeWill(EntityType.VILLAGER, 3, 1, 3);
            substitute.setVillagerData(substitute.getVillagerData().setProfession(VillagerProfession.CLERIC));
            helper.assertTrue(LocalResponders.staff(level, bell, true) == null, "cleric replaced medic");
            helper.assertTrue(CivilianAlerts.warning(substitute).getContents() instanceof TranslatableContents civilian
                    && civilian.getKey().equals("message.afterfall.warning.adult"), "civilian claimed a clinic");
            personnel.set(false);
            helper.assertTrue(CivilianAlerts.warning(substitute).getContents() instanceof TranslatableContents provider
                    && provider.getKey().equals("message.afterfall.warning.cleric"), "fallback cleric lost clinic call");
            personnel.set(true);
            substitute.discard();
            var zombie = helper.spawnWithNoFreeWill(EntityType.ZOMBIE, 4, 1, 7);
            var patrol = LocalResponders.patrol(level, bell);
            helper.assertTrue(patrol != null && patrol.guard() instanceof Responder officer
                    && officer.role == Responder.Role.POLICE && officer.getTarget() == null, "preview issued orders");
            helper.assertTrue(EmergencyDispatch.request(visitor, level, bell, data, DistrictService.POLICE)
                    .equals("police") && patrol.guard().getTarget() == zombie, "police did not intercept");
            zombie.discard();
            var restored = RegionalOutbreak.load(data.save(new CompoundTag(), level.registryAccess()), level.registryAccess());
            helper.assertTrue(restored.readable() && restored.posted(district)
                    && !ResponseTeam.deploy(level, bell, restored)
                    && restored.remaining(level.getSeed(), district, DistrictService.HOSPITAL) == 1,
                    "district reset personnel or supplies");
            var closed = new RegionalOutbreak();
            closed.advance(9);
            helper.assertTrue(!ResponseTeam.deploy(level, bell, closed), "fresh team after collapse");
            LogUtils.getLogger().info("AF_PERSONNEL four roles, medic suspended and restored, police intercept, ration, no replacement");
        } finally {
            level.getEntitiesOfClass(Responder.class, area).forEach(Responder::discard);
            infection.set(oldInfection);
            personnel.set(oldPersonnel);
            preview.set(oldPreview);
        }
        helper.succeed();
    }
}
