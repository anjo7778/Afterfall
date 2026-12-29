package dev.afterfall;

import static dev.afterfall.FridgeGameCheck.A;
import static dev.afterfall.FridgeGameCheck.B;
import static dev.afterfall.HydroFood.gen;

import com.mrh0.createaddition.energy.network.WireGraph;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerLevel;

/** Capture actual provider output for the newer-graph cases. Never edit the running graph. */
final class GuardedGraph {
    private static int balance(CompoundTag data, BlockPos p) throws IOException {
        var buffers = data.getList("Buffers", 10);
        int total = 0;
        for (int i = 0; i < buffers.size(); i++) {
            var row = buffers.getCompound(i);
            var at = BlockPos.of(row.getLong("Pos"));
            if (!at.equals(gen(p).east()) && !at.equals(p.north())) continue;
            if (!row.contains("In", 3) || !row.contains("Out", 3)
                    || row.getInt("In") < 0 || row.getInt("Out") < 0)
                throw new IOException("Invalid persisted wire counters");
            total = Math.addExact(total, Math.addExact(row.getInt("In"), row.getInt("Out")));
        }
        return total;
    }

    private static void check(CompoundTag data, int a, int b) throws IOException {
        if (balance(data, A) != a || balance(data, B) != b)
            throw new IOException("Unexpected persisted wire balances");
    }

    static void capture(ServerLevel level, Path committed) {
        if (!"true".equals(System.getenv("AF_GRAPH_TRIAL"))) return;
        Path output = Path.of("later-graph.dat");
        try (var paths = Files.walk(committed.resolve("data"))) {
            boolean found = false;
            for (var file : paths.filter(Files::isRegularFile).toList()) {
                if (!file.toString().endsWith(".dat")) continue;
                try (var input = Files.newInputStream(file)) {
                    if (input.read() != 31 || input.read() != 139) continue;
                }
                var wrapper = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
                var old = wrapper.getCompound("data");
                if (!old.contains("Buffers", 9)) continue;
                if (found || Files.exists(output)) throw new IOException("Ambiguous graph generation");
                found = true;
                check(old, 19, 15);
                var current = WireGraph.get(level).save(new CompoundTag(), level.registryAccess());
                wrapper.put("data", current);
                NbtIo.writeCompressed(wrapper, output);
                var saved = NbtIo.readCompressed(output, NbtAccounter.unlimitedHeap()).getCompound("data");
                if (!saved.equals(current)) throw new IOException("Graph serialization mismatch");
                check(saved, 43, 27);
                System.err.println("AF_GRAPH committed=19,15 later=43,27 roundtrip=true");
            }
            if (!found) throw new IOException("No saved graph");
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }
}
