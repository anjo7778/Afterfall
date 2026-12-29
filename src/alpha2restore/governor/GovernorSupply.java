package dev.afterfall;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;

/** One synchronous observation of all assigned shelter inlets in one dimension.
 * Supply the complete assignment list across settlements. Never persist or spend the result.
 */
public final class GovernorSupply {
    private GovernorSupply() {}

    public record Binding(String settlement, BlockPos pos, Direction face) {
        public Binding {
            if (settlement.isBlank() || (face != Direction.UP && face != Direction.DOWN))
                throw new IllegalArgumentException("Expected settlement and inlet fluid face");
            pos = pos.immutable();
        }
    }

    public enum Status { LIVE, UNKNOWN, UNLOADED, STALE }
    public record Reading(Status status, int pureMb) {}
    public record Sample(long tick, Map<BlockPos, Reading> stores) {
        public Sample {
            stores = Map.copyOf(stores);
        }
        public long observedMb() {
            return stores.values().stream().filter(r -> r.status() == Status.LIVE)
                    .mapToLong(Reading::pureMb).sum();
        }
        public boolean complete() {
            return stores.values().stream().allMatch(r -> r.status() == Status.LIVE);
        }
    }

    public static Sample scan(ServerLevel level, String settlement, List<Binding> assignments) {
        var server = level.getServer();
        if (!server.isSameThread()) throw new IllegalStateException("Server thread required");
        if (settlement.isBlank()) throw new IllegalArgumentException("Missing settlement");
        var mine = new HashSet<BlockPos>();
        var others = new HashSet<BlockPos>();
        for (var binding : assignments)
            (settlement.equals(binding.settlement()) ? mine : others).add(binding.pos());
        var readings = new HashMap<BlockPos, Reading>();
        for (var pos : mine) {
            readings.put(pos, others.contains(pos) ? new Reading(Status.UNKNOWN, 0)
                    : server.getLevel(level.dimension()) != level ? new Reading(Status.STALE, 0)
                    : observe(level, pos, inlet -> true));
        }
        return new Sample(level.getGameTime(), readings);
    }

    // Governor assignments must prove the current machine before consulting its capability.
    static Reading observe(ServerLevel level, BlockPos pos, Predicate<ShelterInlet> matches) {
        var unknown = new Reading(Status.UNKNOWN, 0);
        if (!AfterfallConfig.ALPHA2_UTILITIES.get() || level.isOutsideBuildHeight(pos)) return unknown;
        var chunks = level.getChunkSource();
        var chunk = chunks.getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return new Reading(Status.UNLOADED, 0);
        var state = chunk.getBlockState(pos);
        if (!state.is(ShelterInlet.BLOCK.get()) || ShelterInlet.pure(1).isEmpty()) return unknown;
        var owner = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        if (!(owner instanceof ShelterInlet) || owner.isRemoved() || owner.getLevel() != level) return unknown;
        var inlet = (ShelterInlet) owner;
        if (!matches.test(inlet)) return new Reading(Status.STALE, 0);
        // Both faces alias one tank. Resolve its output once, using the already loaded state and owner.
        var port = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, state, owner, Direction.DOWN);
        if (port == null || port.getTanks() != 1) return unknown;
        var water = port.getFluidInTank(0);
        int amount = water.getAmount();
        if (amount < 0 || amount > port.getTankCapacity(0)
                || (amount > 0 && !FluidStack.matches(water, ShelterInlet.pure(amount)))) return unknown;
        if (owner.isRemoved() || chunks.getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != chunk
                || chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) != owner || !matches.test(inlet))
            return new Reading(Status.STALE, 0);
        return new Reading(Status.LIVE, amount);
    }
}
