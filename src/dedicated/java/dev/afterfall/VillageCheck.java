package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Observe vanilla generation and meeting memories. No test villagers, placed blocks or time changes. */
@EventBusSubscriber(modid = Afterfall.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class VillageCheck {
    private static final List<ChunkPos> tickets = new ArrayList<>();
    private static final int PASS = Integer.getInteger("afterfall.restartPass", 0);
    private static final VillageCollapse history = new VillageCollapse();
    private static boolean staffed;
    private static int finished;
    private static BlockPos village;
    private static int ticks;

    private VillageCheck() {}

    @SubscribeEvent
    public static void observe(ServerTickEvent.Post event) throws IOException {
        if (PASS != 3 && PASS != 4) return;
        var level = event.getServer().overworld();
        if (++ticks == 1) {
            // Permit the scripted husk but keep random hostile spawns out of this deterministic route.
            event.getServer().getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            village = PASS == 4 ? history.open() : level.findNearestMapStructure(StructureTags.VILLAGE, level.getSharedSpawnPos(), 32, false);
            if (village == null) throw new IllegalStateException("AF_VILLAGE missing structure");
            var center = new ChunkPos(village);
            LogUtils.getLogger().info("AF_VILLAGE seed={} village={}", level.getSeed(), village);
            for (int x = center.x - 2; x <= center.x + 2; x++) {
                for (int z = center.z - 2; z <= center.z + 2; z++) {
                    if (level.setChunkForced(x, z, true)) tickets.add(new ChunkPos(x, z));
                }
            }
        }
        if (finished != 0) {
            if (level.players().isEmpty()) {
                release(level);
                event.getServer().halt(false);
            } else if (ticks - finished > 600) {
                throw new IllegalStateException("AF_ROUTE client did not disconnect");
            }
            return;
        }
        if (PASS == 4 || staffed) {
            if (PASS == 4) {
                if (ticks > 3600) throw new IllegalStateException("AF_REOPEN no returning client");
                if (level.players().isEmpty() || level.players().getFirst().tickCount < 100) return;
                history.verifyReload(level);
            } else if (!history.tick(level)) {
                return;
            }
            finished = ticks;
            level.players().getFirst().sendSystemMessage(Component.literal("AF_ROUTE verified " + PASS));
            return;
        }
        if (ticks % 20 != 0) return;
        var box = new AABB(village).inflate(64, 320, 64);
        var residents = level.getEntitiesOfClass(Villager.class, box, v -> v.isAlive() && !v.isBaby());
        var team = level.getEntitiesOfClass(Responder.class, box);
        int memories = 0;
        for (var resident : residents) {
            var meeting = resident.getBrain().getMemory(MemoryModuleType.MEETING_POINT).orElse(null);
            if (meeting == null || !level.dimension().equals(meeting.dimension())) continue;
            memories++;
            var bell = meeting.pos();
            var district = District.at(bell.getX(), bell.getZ());
            if (ticks % 200 == 0 && memories == 1 && level.hasChunkAt(bell)) {
                LogUtils.getLogger().info("AF_VILLAGE bell={} state={} villager={} distance={} slots={} posted={} flags={}",
                        bell, level.getBlockState(bell), resident.blockPosition(), resident.distanceToSqr(bell.getCenter()),
                        ResponseTeam.sites(level, bell, 4).size(), RegionalOutbreak.get(level).posted(district), Responder.enabled());
            }
            if (!level.hasChunkAt(bell) || !level.getBlockState(bell).is(Blocks.BELL)
                    || !RegionalOutbreak.get(level).posted(district)) continue;
            var posted = team.stream().filter(person -> person.assignedTo(bell)).toList();
            if (posted.size() != 4 || posted.stream().map(person -> person.role).distinct().count() != 4
                    || !posted.stream().allMatch(Responder::onDuty)) continue;
            if (RegionalOutbreak.get(level).day() != 1) throw new IllegalStateException("AF_VILLAGE wrong day");
            LogUtils.getLogger().info("AF_VILLAGE PASS day=1 ticks={} adults={} bell={} team=4", ticks, residents.size(), bell);
            history.start(level, bell, posted);
            staffed = true;
            return;
        }
        if (ticks % 200 == 0) LogUtils.getLogger().info("AF_VILLAGE ticks={} adults={} meeting={} team={}",
                ticks, residents.size(), memories, team.size());
        if (ticks >= 1200) {
            release(level);
            throw new IllegalStateException("AF_VILLAGE no complete staffed meeting point");
        }
    }

    private static void release(ServerLevel level) {
        for (var chunk : tickets) level.setChunkForced(chunk.x, chunk.z, false);
        tickets.clear();
    }
}
