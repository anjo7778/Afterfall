package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Hosted two-JVM check. Only pass one creates a roster. Pass two never reconstructs entities. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class PatrolRestart {
    private static final int PASS = Integer.getInteger("afterfall.patrolPass", 0);
    private static final BlockPos BELL = new BlockPos(168, 80, 168);
    private static final BlockPos LANE = BELL.south(13);
    private static final District HOME = District.at(BELL.getX(), BELL.getZ());
    private static final AABB AREA = new AABB(BELL).inflate(24);
    private static final Path CHECKPOINT = Path.of("patrol.expected");
    private static final Properties expected = new Properties();
    private static final Set<UUID> disk = new HashSet<>();
    private static UUID loadedOrder;
    private static int ticks;
    private static boolean finished;

    private PatrolRestart() {}

    @SubscribeEvent
    public static void ready(ServerStartedEvent event) throws IOException {
        var server = event.getServer();
        require(server.isDedicatedServer() && (PASS == 1 || PASS == 2), "wrong server");
        if (PASS == 2) {
            try (var input = Files.newInputStream(CHECKPOINT)) {
                expected.load(input);
            }
        }
        AfterfallConfig.ALPHA1_OUTBREAK.set(true);
        AfterfallConfig.PERSONNEL.set(true);
        AfterfallConfig.INFECTION.set(true);
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        var level = server.overworld();
        require(level.getSeed() == 7211 && Responder.enabled() && Infection.enabled(), "world or flags");
        for (var pos : new BlockPos[]{BELL, LANE}) {
            var chunk = new ChunkPos(pos);
            level.setChunkForced(chunk.x, chunk.z, true);
        }
    }

    @SubscribeEvent
    public static void joined(EntityJoinLevelEvent event) {
        if (PASS != 2 || !(event.getLevel() instanceof ServerLevel)) return;
        var entity = event.getEntity();
        if ((entity instanceof Responder || entity instanceof Husk) && AREA.contains(entity.position())) {
            require(event.loadedFromDisk() && disk.add(entity.getUUID()), "fresh or repeated entity on reopen");
            if (entity instanceof Responder r && r.role == Responder.Role.POLICE) {
                var state = r.saveWithoutId(new CompoundTag());
                if (state.hasUUID("AfterfallPatrolTargetV1")) loadedOrder = state.getUUID("AfterfallPatrolTargetV1");
                LogUtils.getLogger().info("AF_ORDER READ stored={}", loadedOrder != null);
            }
        }
    }

    @SubscribeEvent
    public static void leaving(EntityLeaveLevelEvent event) {
        if (PASS != 1 || !finished) return;
        var entity = event.getEntity();
        if (entity instanceof Responder r && r.role == Responder.Role.POLICE) {
            var target = r.getTarget();
            LogUtils.getLogger().info("AF_ORDER LEAVE officer={} threat={} alive={}", r.getRemovalReason(),
                    target == null ? "missing" : target.getRemovalReason(), target != null && target.isAlive());
        }
    }

    @SubscribeEvent
    public static void observe(ServerTickEvent.Post event) throws IOException {
        if (finished) return;
        var level = event.getServer().overworld();
        require(level.players().isEmpty() && ++ticks <= 240, "unexpected player or timeout");
        if (PASS == 1) {
            if (ticks == 20) post(level);
            if (ticks == 60) dispatch(level);
        } else if (ticks >= 20) {
            reopen(level);
        }
        if (finished) event.getServer().halt(false);
    }

    private static void post(ServerLevel level) {
        var data = RegionalOutbreak.get(level);
        require(!Files.exists(CHECKPOINT) && !data.posted(HOME) && data.day() == 1, "expected a fresh district");
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 15; z++) {
            level.setBlockAndUpdate(BELL.offset(x, -1, z), Blocks.STONE.defaultBlockState());
        }
        level.setBlockAndUpdate(BELL, Blocks.BELL.defaultBlockState());
        require(ResponseTeam.deploy(level, BELL, data), "initial deployment failed");
        for (var person : level.getEntitiesOfClass(Responder.class, AREA)) {
            require(person.assignedTo(BELL) && person.onDuty()
                    && expected.put(person.role.id, person.getStringUUID()) == null, "invalid initial team");
        }
        require(expected.size() == 4, "expected all four roles");
        var medic = member(level, Responder.Role.MEDIC);
        require(Infection.expose(medic, Exposure.BITE, EquipmentSlot.HEAD, 0) && !medic.onDuty(), "medic still on duty");
        member(level, Responder.Role.SOLDIER).kill();
    }

    private static void dispatch(ServerLevel level) throws IOException {
        var data = RegionalOutbreak.get(level);
        require(level.getEntity(id(Responder.Role.SOLDIER.id)) == null
                && level.getEntitiesOfClass(Responder.class, AREA).size() == 3, "soldier still present");
        var threat = EntityType.HUSK.create(level);
        require(threat != null, "no threat");
        threat.moveTo(LANE.getX() + 0.5, LANE.getY(), LANE.getZ() + 0.5, 0, 0);
        threat.setNoAi(true);
        threat.setPersistenceRequired();
        require(level.addFreshEntity(threat), "threat admission");
        var officer = member(level, Responder.Role.POLICE);
        var patrol = LocalResponders.patrol(level, BELL);
        require(patrol != null && patrol.guard() == officer && patrol.target() == threat
                && officer.distanceToSqr(threat) > 100 && remaining(level) == 2
                && data.dispatch(level.getSeed(), HOME, DistrictService.POLICE, patrol::intercept)
                && officer.getTarget() == threat && remaining(level) == 1, "paid intercept");
        expected.setProperty("threat", threat.getStringUUID());
        expected.setProperty("time", Long.toString(level.getGameTime()));
        expected.setProperty("infection", Integer.toString(Infection.remaining(member(level, Responder.Role.MEDIC))));
        try (var output = Files.newOutputStream(CHECKPOINT, StandardOpenOption.CREATE_NEW)) {
            expected.store(output, "Verification only");
        }
        LogUtils.getLogger().info("AF_PATROL SAVED survivors=3 policeLeft=1");
        finished = true;
    }

    private static void reopen(ServerLevel level) {
        var data = RegionalOutbreak.get(level);
        require(level.getGameTime() >= Long.parseLong(expected.getProperty("time"))
                && level.getBlockState(BELL).is(Blocks.BELL) && data.readable() && data.posted(HOME)
                && data.day() == 1 && remaining(level) == 1, "world or district changed");
        if (disk.size() < 4) return;
        var medic = member(level, Responder.Role.MEDIC);
        var officer = member(level, Responder.Role.POLICE);
        var rescue = member(level, Responder.Role.RESCUE);
        var threat = level.getEntity(id("threat"));
        require(threat instanceof Husk && threat.isAlive() && disk.contains(threat.getUUID())
                && disk.size() == 4 && rescue.onDuty() && officer.onDuty(), "missing original staff or threat");
        require(level.getEntity(id(Responder.Role.SOLDIER.id)) == null
                && level.getEntitiesOfClass(Responder.class, AREA).size() == 3
                && LocalResponders.staff(level, BELL, false) == null, "soldier replaced");
        int elapsed = Integer.parseInt(expected.getProperty("infection")) - Infection.remaining(medic);
        require(Infection.offDuty(medic) && !medic.onDuty() && elapsed >= 0 && elapsed <= ticks / 20 + 1
                && LocalResponders.staff(level, BELL, true) == null, "infection or screening lost");
        require(threat.getUUID().equals(loadedOrder), "missing paid order on entity load");
        require(LocalResponders.patrol(level, BELL) == null, "same police call offered twice");
        if (officer.getTarget() == null) return;
        require(officer.getTarget() == threat && officer.distanceToSqr(threat) > 16,
                "wrong target or inside autonomous police range");
        require(ResponseTeam.sites(level, BELL, 4).size() == 4 && !ResponseTeam.deploy(level, BELL, data)
                && remaining(level) == 1, "deployment or dispatch repeated");
        LogUtils.getLogger().info("AF_PATROL REOPEN disk=4 survivors=3 missing=1 infected=1 resumed=1 policeLeft=1");
        finished = true;
    }

    private static int remaining(ServerLevel level) {
        return RegionalOutbreak.get(level).remaining(level.getSeed(), HOME, DistrictService.POLICE);
    }

    private static UUID id(String key) {
        return UUID.fromString(expected.getProperty(key));
    }

    private static Responder member(ServerLevel level, Responder.Role role) {
        var key = id(role.id);
        var entity = level.getEntity(key);
        require(entity instanceof Responder r && r.role == role && r.assignedTo(BELL) && r.isAlive()
                && (PASS == 1 || disk.contains(key)), "missing original " + role);
        return (Responder) entity;
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("Patrol restart failed: " + reason);
    }
}
