package dev.afterfall;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;

/** Disconnected review unit. No command, ledger access, writes or default evidence provider. */
final class InletObservation {
    private InletObservation() {}

    // The server must first verify the complete assignment set and founder authority.
    // This value is a comparison key, never an authorization token from a client.
    record Binding(UUID world, long position, UUID site, UUID founder, UUID placement, UUID link, long revision) {
        boolean complete() {
            return world != null && site != null && founder != null && placement != null
                    && link != null && revision >= 0;
        }
    }

    enum Trust { VERIFIED, UNAVAILABLE, INVALID }
    record Evidence(Binding current, UUID actualPlacement, UUID actualMarker, Trust balance, Trust provider) {}
    interface Source {
        // Independently validate the current world, history, owner, placement, marker, balance
        // provenance and provider. Return null on missing authority. Never activate or repair.
        Evidence current(ServerLevel level, BlockPos pos, ShelterInlet machine);
    }

    enum Kind { VERIFIED, UNAVAILABLE, FAULT, CHANGED }
    enum Reason { OK, CONTEXT, IDENTITY, CHUNK, MACHINE, OWNER, BALANCE, PROVIDER, PORT, SHAPE, CONTENT }
    record Result(GovernorSupply.Reading reading, Kind kind, Reason reason) {
        // A missing or contradictory binding invalidates the entire report.
        boolean withholdReport() { return reason == Reason.CONTEXT || reason == Reason.IDENTITY; }
    }

    private static Result reject(Kind kind, Reason reason) {
        var status = reason == Reason.CHUNK ? GovernorSupply.Status.UNLOADED
                : reason == Reason.OWNER ? GovernorSupply.Status.STALE : GovernorSupply.Status.UNKNOWN;
        return new Result(new GovernorSupply.Reading(status, 0), kind, reason);
    }

    private static Result unavailable(Reason reason) { return reject(Kind.UNAVAILABLE, reason); }
    private static Result fault(Reason reason) { return reject(Kind.FAULT, reason); }

    private static boolean sameOwner(ServerLevel level, BlockPos pos, LevelChunk chunk,
                                     BlockState state, ShelterInlet inlet) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == chunk
                && chunk.getBlockState(pos) == state
                && chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK) == inlet
                && !inlet.isRemoved() && inlet.getLevel() == level
                && pos.equals(inlet.getBlockPos()) && inlet.getBlockState() == state;
    }

    private static boolean enabled(ServerLevel level) {
        var server = level.getServer();
        return server.isSameThread() && server.isSingleplayer() && !server.isPublished()
                && server.overworld() == level && AfterfallConfig.ALPHA2_UTILITIES.get()
                && AfterfallConfig.ALPHA4_SETTLEMENTS.get();
    }

    // A null result means only that these prerequisites survived this particular check.
    private static Result veto(ServerLevel level, BlockPos pos, LevelChunk chunk, BlockState state,
                               ShelterInlet inlet, Binding expected, Source source,
                               ShelterInlet.LoadEvidence load) {
        if (!sameOwner(level, pos, chunk, state, inlet)) return reject(Kind.CHANGED, Reason.OWNER);
        if (!inlet.governorActive()) return unavailable(Reason.MACHINE);
        var now = inlet.governorLoad();
        if (now == null) return unavailable(Reason.BALANCE);
        if (!now.exact()) return fault(Reason.BALANCE);
        if (now != load) return reject(Kind.CHANGED, Reason.BALANCE);
        var proof = source.current(level, pos, inlet);
        if (proof == null || proof.current() == null || !proof.current().complete()
                || proof.actualPlacement() == null || proof.actualMarker() == null)
            return unavailable(Reason.IDENTITY);
        if (!expected.equals(proof.current()) || !expected.placement().equals(proof.actualPlacement())
                || !expected.link().equals(proof.actualMarker())) return fault(Reason.IDENTITY);
        if (proof.balance() == Trust.INVALID) return fault(Reason.BALANCE);
        if (proof.balance() != Trust.VERIFIED) return unavailable(Reason.BALANCE);
        if (proof.provider() == Trust.INVALID) return fault(Reason.PROVIDER);
        if (proof.provider() != Trust.VERIFIED || ShelterInlet.pure(1).isEmpty())
            return unavailable(Reason.PROVIDER);
        if (!sameOwner(level, pos, chunk, state, inlet)) return reject(Kind.CHANGED, Reason.OWNER);
        if (!enabled(level)) return unavailable(Reason.CONTEXT);
        if (!inlet.governorActive()) return unavailable(Reason.MACHINE);
        if (inlet.governorLoad() != load) return reject(Kind.CHANGED, Reason.BALANCE);
        return null;
    }

    static Result inspect(ServerLevel level, Binding expected, Source source) {
        if (expected == null || !expected.complete() || source == null) return unavailable(Reason.IDENTITY);
        if (!enabled(level)) return unavailable(Reason.CONTEXT);
        var pos = BlockPos.of(expected.position());
        if (level.isOutsideBuildHeight(pos)) return unavailable(Reason.MACHINE);
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return unavailable(Reason.CHUNK);
        var state = chunk.getBlockState(pos);
        if (!state.is(ShelterInlet.BLOCK.get())) return unavailable(Reason.MACHINE);
        var owner = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.CHECK);
        if (!(owner instanceof ShelterInlet inlet) || owner.isRemoved() || owner.getLevel() != level)
            return unavailable(Reason.MACHINE);
        var load = inlet.governorLoad();
        var denial = veto(level, pos, chunk, state, inlet, expected, source, load);
        if (denial != null) return denial;
        int scalar = inlet.governorWater();
        if (scalar < 0 || scalar > 1000) return fault(Reason.BALANCE);

        // No fallback face and no second capability lookup, including on failure.
        var port = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, state, inlet, Direction.DOWN);
        if (!sameOwner(level, pos, chunk, state, inlet)) return reject(Kind.CHANGED, Reason.OWNER);
        if (inlet.governorLoad() != load) return reject(Kind.CHANGED, Reason.BALANCE);
        if (port == null) return unavailable(Reason.PORT);
        if (!inlet.ownsGovernorOutput(port)) return fault(Reason.PORT);
        if (port.getTanks() != 1 || port.getTankCapacity(0) != 1000) return fault(Reason.SHAPE);
        var water = port.getFluidInTank(0);
        denial = veto(level, pos, chunk, state, inlet, expected, source, load);
        if (denial != null) return denial;
        if (inlet.governorWater() != scalar) return reject(Kind.CHANGED, Reason.BALANCE);
        if (water == null || water.getAmount() != scalar) return fault(Reason.CONTENT);
        if (scalar == 0) {
            if (water != FluidStack.EMPTY) return fault(Reason.CONTENT);
        } else if (water.isEmpty() || !FluidStack.matches(water, ShelterInlet.pure(scalar))) {
            return fault(Reason.CONTENT);
        }
        return new Result(new GovernorSupply.Reading(GovernorSupply.Status.LIVE, scalar),
                Kind.VERIFIED, Reason.OK);
    }
}
