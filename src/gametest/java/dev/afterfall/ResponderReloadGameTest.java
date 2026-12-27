package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.util.EnumMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static dev.afterfall.DistrictService.POLICE;
import static dev.afterfall.Responder.Role.MEDIC;
import static dev.afterfall.Responder.Role.SOLDIER;

/** Reopen an active team and its ledger together, without a player or a new deployment. */
@GameTestHolder(Afterfall.MOD_ID)
public final class ResponderReloadGameTest {
    private ResponderReloadGameTest() {}

    private static Responder reloadOfficer(GameTestHelper h, Responder guard) {
        var tag = guard.saveWithoutId(new CompoundTag());
        guard.discard();
        var restored = Responder.Role.POLICE.type.get().create(h.getLevel());
        restored.load(tag);
        h.assertTrue(restored.getUUID().equals(guard.getUUID()) && h.getLevel().addFreshEntity(restored),
                "unable to rejoin officer");
        return restored;
    }

    private static void dutyCheck(Responder guard) {
        guard.tickCount = 20 - Math.floorMod(guard.getId(), 20);
        guard.customServerAiStep();
    }

    @PrefixGameTestTemplate(false)
    @GameTest(template = "dispatch")
    public static void paidPatrolAndCasualties(GameTestHelper h) throws IOException {
        var level = h.getLevel();
        h.assertTrue(level.getServer() instanceof GameTestServer, "isolated GameTest server required");
        var preview = AfterfallConfig.ALPHA1_OUTBREAK;
        var staff = AfterfallConfig.PERSONNEL;
        var infection = AfterfallConfig.INFECTION;
        boolean p = preview.get(), s = staff.get(), i = infection.get();
        var local = new BlockPos(4, 1, 4);
        var bell = h.absolutePos(local);
        var area = new AABB(bell).inflate(4);
        var home = District.at(bell.getX(), bell.getZ());
        var registry = level.registryAccess();
        long seed = level.getSeed();
        var file = Files.createTempFile("afterfall-patrol-", ".dat");
        file.toFile().deleteOnExit();
        var threat = h.spawnWithNoFreeWill(EntityType.HUSK, 4, 1, 7);
        try {
            preview.set(true);
            staff.set(true);
            infection.set(true);
            for (int x = 1; x <= 7; x++) for (int z = 1; z <= 7; z++) {
                h.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
            }
            h.setBlock(local, Blocks.BELL);
            var data = new RegionalOutbreak();
            h.assertTrue(ResponseTeam.deploy(level, bell, data), "no team");
            var roster = new EnumMap<Responder.Role, Responder>(Responder.Role.class);
            var ids = new EnumMap<Responder.Role, UUID>(Responder.Role.class);
            for (var r : level.getEntitiesOfClass(Responder.class, area)) {
                h.assertTrue(r.assignedTo(bell) && roster.put(r.role, r) == null, "duplicate initial role");
                ids.put(r.role, r.getUUID());
            }
            h.assertTrue(roster.size() == 4, "initial roster incomplete");
            var officer = roster.get(Responder.Role.POLICE);
            var medic = roster.get(MEDIC);
            var soldier = roster.get(SOLDIER);
            var patrol = LocalResponders.patrol(level, bell);
            h.assertTrue(patrol != null && patrol.guard() == officer && patrol.target() == threat
                    && data.dispatch(seed, home, POLICE, patrol::intercept)
                    && LocalResponders.patrol(level, bell) == null && data.remaining(seed, home, POLICE) == 1,
                    "initial intercept was missing or repeatable");
            h.assertTrue(Infection.expose(medic, Exposure.BITE, EquipmentSlot.HEAD, 0)
                    && !medic.onDuty(), "infection did not suspend medic");
            soldier.kill();
            h.assertTrue(!soldier.isAlive() && !soldier.onDuty(), "dead soldier available");
            var snapshot = new CompoundTag();
            snapshot.put("District", data.save(new CompoundTag(), registry));
            for (var r : roster.values()) {
                if (r.isAlive()) snapshot.put(r.role.id, r.saveWithoutId(new CompoundTag()));
                r.discard();
            }
            NbtIo.writeCompressed(snapshot, file);
            var saved = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            var reopened = RegionalOutbreak.load(saved.getCompound("District"), registry);
            h.assertTrue(reopened.readable() && reopened.posted(home) && reopened.remaining(seed, home, POLICE) == 1,
                    "lost dispatch or posting history");
            for (var role : Responder.Role.values()) {
                if (!saved.contains(role.id)) continue;
                var r = role.type.get().create(level);
                r.load(saved.getCompound(role.id));
                h.assertTrue(ids.get(role).equals(r.getUUID()) && r.assignedTo(bell) && level.addFreshEntity(r),
                        "changed identity or assignment " + role);
            }
            var team = level.getEntitiesOfClass(Responder.class, area);
            h.assertTrue(ResponseTeam.sites(level, bell, 4).size() == 4 && !ResponseTeam.deploy(level, bell, reopened)
                    && team.size() == 3 && team.stream().map(r -> r.role).distinct().count() == 3
                    && level.getEntity(ids.get(SOLDIER)) == null && LocalResponders.staff(level, bell, false) == null,
                    "casualty replaced or second team posted");
            var sick = (Responder) level.getEntity(ids.get(MEDIC));
            h.assertTrue(Infection.remaining(sick) == Infection.ONSET && Infection.offDuty(sick)
                    && !sick.onDuty() && LocalResponders.staff(level, bell, true) == null,
                    "reload restored an infectious medic to duty");
            var guard = (Responder) level.getEntity(ids.get(Responder.Role.POLICE));
            h.assertTrue(guard.onDuty() && guard.canAttack(threat) && guard.hasLineOfSight(threat),
                    "patrol blocked by unrelated eligibility");
            var repeat = LocalResponders.patrol(level, bell);
            h.assertTrue(repeat == null && reopened.remaining(seed, home, POLICE) == 1,
                    "same officer and threat became dispatchable again after reload");
            h.assertTrue(guard.getTarget() == null, "menu issued a patrol order");
            // The target's chunk may not have joined when the first duty check runs.
            var savedThreat = threat.saveWithoutId(new CompoundTag());
            threat.discard();
            dutyCheck(guard);
            h.assertTrue(guard.getTarget() == null, "targeted an unloaded entity");
            // Re-save while the threat is absent, then let it join under the same identity.
            guard = reloadOfficer(h, guard);
            threat = EntityType.HUSK.create(level);
            threat.load(savedThreat);
            h.assertTrue(level.addFreshEntity(threat) && LocalResponders.patrol(level, bell) == null,
                    "second load lost the reservation");
            dutyCheck(guard);
            h.assertTrue(guard.getTarget() == threat && reopened.remaining(seed, home, POLICE) == 1,
                    "paid patrol did not resume once for free");

            // Reverse the order. The threat's chunk leaves before the officer is serialized.
            threat.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var parked = guard.saveWithoutId(new CompoundTag());
            h.assertTrue(!threat.isAlive() && parked.hasUUID("AfterfallPatrolTargetV1")
                    && threat.getUUID().equals(parked.getUUID("AfterfallPatrolTargetV1")),
                    "officer lost a paid target when its chunk unloaded first");
            guard = reloadOfficer(h, guard);
            // A different UUID at the old position is outside autonomous police range.
            var other = h.spawnWithNoFreeWill(EntityType.HUSK, 4, 1, 7);
            try {
                dutyCheck(guard);
                var offer = LocalResponders.patrol(level, bell);
                h.assertTrue(guard.getTarget() == null && offer != null && offer.target() == other
                        && offer.guard() == guard, "stale assignment blocked or redirected a new call");

                // The paid target rejoins, then dies before the officer's next duty check or save.
                threat = EntityType.HUSK.create(level);
                threat.load(savedThreat);
                h.assertTrue(level.addFreshEntity(threat) && guard.getTarget() == null
                        && LocalResponders.patrol(level, bell) == null
                        && !reopened.dispatch(seed, home, POLICE, offer::intercept)
                        && reopened.remaining(seed, home, POLICE) == 1, "late join allowed a second dispatch");
                threat.kill();
                h.assertTrue(!threat.isAlive() && level.getEntity(threat.getUUID()) == threat,
                        "expected a loaded corpse before saving the officer");
                h.assertTrue(!guard.saveWithoutId(new CompoundTag()).contains("AfterfallPatrolTargetV1"),
                        "pending officer saved a known dead target");
                h.assertTrue(LocalResponders.patrol(level, bell) != null && guard.getTarget() == null,
                        "pending corpse blocked the new call");
                guard = reloadOfficer(h, guard);
                var deadOrder = new LocalResponders.Patrol(guard, threat);
                h.assertTrue(!reopened.dispatch(seed, home, POLICE, deadOrder::intercept)
                        && guard.getTarget() == null && reopened.remaining(seed, home, POLICE) == 1,
                        "dead target consumed another call after rejoin");
                dutyCheck(guard);
                var next = LocalResponders.patrol(level, bell);
                h.assertTrue(next != null && next.guard() == guard && next.target() == other,
                        "rejoin lost the live replacement");
                h.assertTrue(Infection.expose(guard, Exposure.BITE, EquipmentSlot.HEAD, 0)
                        && LocalResponders.patrol(level, bell) == null
                        && !reopened.dispatch(seed, home, POLICE, next::intercept)
                        && guard.getTarget() == null && reopened.remaining(seed, home, POLICE) == 1,
                        "cached order sent an infected officer");
                h.assertTrue(Infection.suppress(guard) && reopened.dispatch(seed, home, POLICE, next::intercept)
                        && guard.getTarget() == other && reopened.remaining(seed, home, POLICE) == 0,
                        "new valid call failed to spend exactly once");
                guard = reloadOfficer(h, guard);
                h.assertTrue(LocalResponders.patrol(level, bell) == null, "replacement offered twice");
                dutyCheck(guard);
                h.assertTrue(guard.getTarget() == other && reopened.remaining(seed, home, POLICE) == 0,
                        "replacement did not resume on rejoin");
                other.kill();
                h.assertTrue(!guard.saveWithoutId(new CompoundTag()).contains("AfterfallPatrolTargetV1"),
                        "dead target retained a paid reservation");
            } finally {
                other.discard();
            }
            LogUtils.getLogger().info("AF_ROSTER PASS survivors=3 replacement=0 resumed=1 lateJoin=1 targetFirst=1 pendingDeath=1 repeat=0 infected=blocked newCall=1");
            h.succeed();
        } finally {
            if (!threat.isRemoved()) threat.discard();
            level.getEntitiesOfClass(Responder.class, area).forEach(Responder::discard);
            infection.set(i);
            staff.set(s);
            preview.set(p);
        }
    }
}
