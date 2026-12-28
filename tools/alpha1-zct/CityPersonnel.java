package dev.afterfall;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Observe the real ResponseTeam listener. No NPC creation, memory injection or post placement. */
final class CityPersonnel {
    private static final BlockPos REFERENCE = new BlockPos(52, 75, 34);
    private static final List<ChunkPos> tickets = new ArrayList<>();
    private static final int END = 600;
    private static Site city;
    private static Site rural;

    static boolean observe(ServerLevel level, BlockPos shop, int tick) {
        var data = RegionalOutbreak.get(level);
        require(Responder.enabled() && data.readable() && data.day() == 1, "unexpected personnel settings");
        if (tick == 1) {
            city = new Site("Calvale", shop);
            rural = new Site("reference", REFERENCE);
            // The reference is a naturally staffed village in vanilla seed 3770. Check what ZCT generated.
            var center = new ChunkPos(REFERENCE);
            for (int x = center.x - 2; x <= center.x + 2; x++) {
                for (int z = center.z - 2; z <= center.z + 2; z++) {
                    if (level.setChunkForced(x, z, true)) tickets.add(new ChunkPos(x, z));
                }
            }
        }
        if (tick % 20 == 0) {
            city.sample(level, data);
            rural.sample(level, data);
        }
        if (tick < END) return false;
        try {
            city.report(level, data);
            rural.report(level, data);
            LogUtils.getLogger().info("AF_CITY REFERENCE bell={} state={} tickets={}",
                    level.getBlockState(REFERENCE).is(Blocks.BELL), level.getBlockState(REFERENCE), tickets.size());
            city.verify(level, data);
            rural.verify(level, data);
        } finally {
            for (var pos : tickets) require(level.setChunkForced(pos.x, pos.z, false), "ticket release");
        }
        LogUtils.getLogger().info("AF_CITY PERSONNEL ticks={} released={} personnel=true", tick, tickets.size());
        return true;
    }

    private static final class Site {
        final String name;
        final ChunkPos center;
        final AABB area;
        final District district;
        final Set<BlockPos> bells = new HashSet<>();
        final Set<UUID> adults = new HashSet<>();
        final Set<UUID> eligible = new HashSet<>();
        final Set<UUID> responders = new HashSet<>();
        final Set<Responder.Role> roles = new HashSet<>();
        int fullSamples;
        int readySamples;
        int readyStreak;
        int longestWait;
        int maxAge;
        int staffedSamples;

        Site(String name, BlockPos anchor) {
            this.name = name;
            center = new ChunkPos(anchor);
            area = new AABB(center.getMinBlockX() - 32, -64, center.getMinBlockZ() - 32,
                    center.getMaxBlockX() + 33, 320, center.getMaxBlockZ() + 33);
            district = District.at(anchor.getX(), anchor.getZ());
        }

        void sample(ServerLevel level, RegionalOutbreak data) {
            var found = new HashSet<BlockPos>();
            for (int x = center.x - 2; x <= center.x + 2; x++) {
                for (int z = center.z - 2; z <= center.z + 2; z++) {
                    var chunk = level.getChunkSource().getChunkNow(x, z);
                    if (chunk == null) {
                        readyStreak = 0;
                        return;
                    }
                    if (fullSamples == 0) {
                        for (var pos : chunk.getBlockEntitiesPos()) {
                            if (chunk.getBlockState(pos).is(Blocks.BELL)) found.add(pos.immutable());
                        }
                    }
                }
            }
            bells.addAll(found);
            fullSamples++;
            boolean ready = false;
            for (var v : level.getEntitiesOfClass(Villager.class, area, v -> v.isAlive() && !v.isBaby())) {
                adults.add(v.getUUID());
                maxAge = Math.max(maxAge, v.tickCount);
                var meeting = v.getBrain().getMemory(MemoryModuleType.MEETING_POINT).orElse(null);
                if (meeting == null || !meeting.dimension().equals(level.dimension())) continue;
                var bell = meeting.pos();
                if (!bells.contains(bell) || !bell.closerToCenterThan(v.position(), 48)
                        || !district.equals(District.at(bell.getX(), bell.getZ()))) continue;
                eligible.add(v.getUUID());
                if (!data.posted(district) && ResponseTeam.sites(level, bell, 4).size() == 4) ready = true;
            }
            if (ready) readySamples++;
            readyStreak = ready ? readyStreak + 1 : 0;
            longestWait = Math.max(longestWait, readyStreak);
            var staff = level.getEntitiesOfClass(Responder.class, area,
                    r -> r.isAlive() && district.equals(r.district()));
            for (var member : staff) {
                responders.add(member.getUUID());
                roles.add(member.role);
            }
            if (staff.size() == 4 && staff.stream().allMatch(Responder::onDuty)
                    && bells.stream().anyMatch(bell -> staff.stream().allMatch(r -> r.assignedTo(bell)))) {
                staffedSamples++;
            }
        }

        void report(ServerLevel level, RegionalOutbreak data) {
            LogUtils.getLogger().info("AF_CITY CENSUS {} samples={} bells={} adults={} maxAge={} eligible={} ready={} "
                            + "responders={} roles={} staffed={} posted={} stage={}",
                    name, fullSamples, bells.size(), adults.size(), maxAge, eligible.size(), readySamples,
                    responders.size(), roles.size(), staffedSamples, data.posted(district),
                    data.report(level.getSeed(), district).stage());
        }

        void verify(ServerLevel level, RegionalOutbreak data) {
            require(fullSamples >= 21 && data.report(level.getSeed(), district).stage() == District.Stage.OPEN,
                    name + " insufficient loaded observations or closed services");
            if (data.posted(district) || !responders.isEmpty()) {
                require(data.posted(district) && responders.size() == 4 && roles.size() == 4 && staffedSamples > 0,
                        name + " missing, duplicate or unassigned team");
            } else {
                require(longestWait < 11, name + " repeated eligible sites without a team");
            }
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("AF_CITY " + message);
    }
}
