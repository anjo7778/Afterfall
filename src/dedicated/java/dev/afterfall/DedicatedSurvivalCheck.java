package dev.afterfall;

import com.mojang.logging.LogUtils;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Only compiled for the disposable two-process restart check. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class DedicatedSurvivalCheck {
    private static final int PASS = Integer.getInteger("afterfall.restartPass", 0);
    private static final String STAFF = "afterfall:test_medic";
    private static final String BELL = "afterfall:test_bell";
    private static boolean connected;
    private static Vec3 camera;
    private static int waitingForOrder;
    private static int ticks;
    private static boolean verified;
    private static Husk intruder;
    private static boolean intercepted;
    private static boolean warned;

    private DedicatedSurvivalCheck() {}

    // Only the disposable loopback profile has this command. Loading the world, first frame and
    // optional remote drink must finish before the timed medical and camera sequence starts.
    @SubscribeEvent
    public static void commands(RegisterCommandsEvent event) {
        if (PASS != 1 && PASS != 2) return;
        event.getDispatcher().register(Commands.literal("afterfall_fixture_ready")
                .requires(source -> source.getEntity() instanceof ServerPlayer)
                .executes(context -> {
                    connected = true;
                    LogUtils.getLogger().info("AF_DEDICATED client ready pass={} playerTick={}", PASS,
                            context.getSource().getPlayerOrException().tickCount);
                    return 1;
                }));
    }

    static int elapsed() {
        return ticks;
    }

    @SubscribeEvent
    public static void ready(ServerStartedEvent event) {
        if (PASS != 1 && PASS != 2) return;
        require(event.getServer().isDedicatedServer() && Infection.enabled() && Responder.enabled(), "server flags");
        event.getServer().getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
        LogUtils.getLogger().info("AF_DEDICATED ready pass={}", PASS);
    }

    @SubscribeEvent
    public static void server(ServerTickEvent.Post event) {
        if (PASS != 1 && PASS != 2) return;
        var server = event.getServer();
        var players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            if (verified) server.halt(false);
            return;
        }
        var player = players.getFirst();
        if (PASS == 1 && player.tickCount == 20) inhabitedBell(player);
        if (!connected) {
            require(player.tickCount < 600, "client did not become ready");
            return;
        }
        // Pause the script, not the game, while the remote client reads the click action.
        if (PASS == 1 && ticks == 84 && !collectBandage(player)) return;
        ticks++;
        if (PASS == 1 && ticks == 100) seed(player);
        if (PASS == 2 && ticks > 140 && !verified) checkAlarm(player);
        if (ticks != 140) return;

        var level = player.serverLevel();
        var data = RegionalOutbreak.get(level);
        var tag = player.getPersistentData();
        require(tag.hasUUID(STAFF) && tag.contains(BELL), "no saved player");
        var bell = BlockPos.of(tag.getLong(BELL));
        var district = District.at(bell.getX(), bell.getZ());
        require(level.getBlockState(bell).is(Blocks.BELL)
                && level.getEntity(tag.getUUID(STAFF)) instanceof Responder staff
                && staff.role == Responder.Role.MEDIC && staff.assignedTo(bell), "lost clinic");
        var team = level.getEntitiesOfClass(Responder.class, new AABB(bell).inflate(12));
        require(team.size() == 4 && data.posted(district) && !ResponseTeam.deploy(level, bell, data), "team count");
        for (var member : team) {
            require(member.assignedTo(bell) && member.onDuty() && !member.getMainHandItem().isEmpty()
                    && tag.getUUID("staff_" + member.role.id).equals(member.getUUID()), "lost " + member.role.id);
        }
        require(data.readable() && data.day() == 2, "district");
        var stage = data.report(level.getSeed(), district).stage();
        require(data.remaining(level.getSeed(), district, DistrictService.HOSPITAL)
                == DistrictService.HOSPITAL.remaining(stage, 1), "hospital stock");
        require(player.isAlive() && Wounds.remaining(player) > 0 && Infection.reserve(player) > 0
                && Infection.remaining(player) == Infection.ONSET, "patient or disease clock");
        require(player.getMainHandItem().is(Afterfall.BANDAGE.get())
                && player.getMainHandItem().getCount() == 1, "missing bandage");
        verified = PASS == 1;
        LogUtils.getLogger().info("AF_DEDICATED server PASS {} player={} day={} team=4 medic={} bleeding={} pause={} water={}",
                PASS, player.getUUID(), data.day(), tag.getUUID(STAFF), Wounds.remaining(player),
                Infection.reserve(player), Hydration.read(player));
    }

    // Introduce a stationary threat only after verifying the unmodified second roster.
    private static void checkAlarm(ServerPlayer player) {
        var level = player.serverLevel();
        var bell = BlockPos.of(player.getPersistentData().getLong(BELL));
        var area = new AABB(bell).inflate(16);
        if (intruder == null) {
            intruder = EntityType.HUSK.create(level);
            intruder.setNoAi(true);
            intruder.moveTo(bell.getX() + 3.5, bell.getY(), bell.getZ() + 4.5);
            require(level.addFreshEntity(intruder), "alarm target");
        }
        var team = level.getEntitiesOfClass(Responder.class, area);
        intercepted |= team.stream().anyMatch(r -> r.role == Responder.Role.SOLDIER && r.getTarget() == intruder);
        warned |= team.stream().anyMatch(r -> r.role == Responder.Role.MEDIC && r.alerted())
                && level.getEntitiesOfClass(Villager.class, area).stream()
                        .anyMatch(v -> v.getBrain().hasMemoryValue(MemoryModuleType.HEARD_BELL_TIME));
        if (intercepted && warned) {
            require(LocalResponders.staff(level, bell, true) == null, "medic ignored alarm");
            intruder.discard();
            verified = true;
            LogUtils.getLogger().info("AF_DEDICATED alarm PASS soldier intercepted, civilian warned, clinic suspended");
        } else if (ticks >= 184) {
            throw new IllegalStateException("AF_DEDICATED alarm target=" + intruder.isAlive()
                    + " intercepted=" + intercepted + " warned=" + warned);
        }
    }

    private static void inhabitedBell(ServerPlayer player) {
        var level = player.serverLevel();
        var bell = player.blockPosition().offset(0, 0, 6);
        level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
        player.getPersistentData().putLong(BELL, bell.asLong());
        // Supply an adult's meeting memory, then leave discovery and staffing to the live handler.
        var local = EntityType.VILLAGER.create(level);
        local.setNoAi(true);
        local.moveTo(player.getX() + 8, player.getY(), player.getZ());
        local.getBrain().setMemory(MemoryModuleType.MEETING_POINT, GlobalPos.of(level.dimension(), bell));
        require(level.addFreshEntity(local), "resident");
    }

    private static boolean collectBandage(ServerPlayer player) {
        var bell = BlockPos.of(player.getPersistentData().getLong(BELL));
        if (camera == null) {
            require(player.getMainHandItem().isEmpty(), "expected empty hand before dispatch");
            camera = player.position();
            // Move the test camera into reach. The client must use the normal non-operator commands.
            player.connection.teleport(bell.getX() + 0.5, bell.getY(), bell.getZ() - 2.5, 0, 20);
            return false;
        }
        require(++waitingForOrder < 400, "no remote order");
        if (!player.getMainHandItem().is(Afterfall.BANDAGE.get())) return false;
        require(player.getMainHandItem().getCount() == 1, "duplicate supply");
        player.connection.teleport(camera.x, camera.y, camera.z, 0, 7);
        return true;
    }

    private static void seed(ServerPlayer player) {
        var level = player.serverLevel();
        var data = RegionalOutbreak.get(level);
        require(data.day() == 1 && !player.getPersistentData().contains(STAFF), "expected fresh save");
        var bell = BlockPos.of(player.getPersistentData().getLong(BELL));
        var team = level.getEntitiesOfClass(Responder.class, new AABB(bell).inflate(12));
        require(team.size() == 4 && team.stream().map(s -> s.role).distinct().count() == 4, "team discovery");
        for (var member : team) {
            player.getPersistentData().putUUID("staff_" + member.role.id, member.getUUID());
            if (member.role == Responder.Role.MEDIC) player.getPersistentData().putUUID(STAFF, member.getUUID());
        }
        var district = District.at(bell.getX(), bell.getZ());
        require(data.remaining(level.getSeed(), district, DistrictService.HOSPITAL) == 1,
                "remote order did not cost exactly one hospital call");
        var zombie = EntityType.ZOMBIE.create(level);
        zombie.setNoAi(true);
        zombie.moveTo(player.getX(), player.getY(), player.getZ() + 1);
        require(level.addFreshEntity(zombie), "zombie");
        Infection.grab(player, zombie, level.getGameTime());
        player.hurt(level.damageSources().mobAttack(zombie), 4);
        zombie.discard();
        require(Infection.suppress(player), "suppression");
        level.setDayTime(24100L);
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("AF_DEDICATED " + reason + " on pass " + PASS);
    }
}
