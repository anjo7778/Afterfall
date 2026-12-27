package dev.afterfall;

import dev.afterfall.CampHistory.Past;
import dev.afterfall.CampHistory.Site;
import dev.afterfall.CampLayout.Lot;
import dev.afterfall.Construction.Plan;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;

/** One immutable pre-placement receipt per site. Never reroll the history of an interrupted visit. */
record CampJournal(long seed, Site site, Past past, List<BlockPos> streets, List<Lot> lots) {
    CampJournal {
        streets = List.copyOf(streets);
        lots = List.copyOf(lots);
        if (past.day() < 1 || past.residents() < 0 || past.stock().building()
                || streets.size() != Math.max(1, past.residents())
                || new HashSet<>(streets).size() != streets.size()
                || (past.residents() == 0) != (past.condition() == CampHistory.Condition.ABANDONED)
                || (past.residents() == 0) != (past.abandoned() > 0) || past.abandoned() > past.day()) {
            throw new IllegalArgumentException("Invalid camp receipt");
        }
        var counts = new java.util.EnumMap<Plan, Integer>(Plan.class);
        for (var plan : past.buildings()) counts.merge(plan, 1, Integer::sum);
        if (!counts.equals(past.stock().growth().counts())) throw new IllegalArgumentException("Incorrect history");
        var occupied = new HashSet<BlockPos>(streets);
        for (var pos : streets) check(site, seed, pos);
        for (var lot : lots) {
            if (past.residents() == 0) {
                if (lot.plan() != Plan.BARRICADE_V1 && lot.plan() != Plan.SHELTER_V1) {
                    throw new IllegalArgumentException("Invalid ruin");
                }
                var pos = new BlockPos(lot.x(), lot.y(), lot.z());
                check(site, seed, pos);
                if (!occupied.add(pos)) throw new IllegalArgumentException("Duplicate ruin");
                continue;
            }
            counts.merge(lot.plan(), -1, Integer::sum);
            for (var cell : lot.plan().cells) {
                var pos = new BlockPos(lot.x() + cell.dx(), lot.y() + cell.dy(), lot.z() + cell.dz());
                check(site, seed, pos);
                if ((pos.getX() >> 4) != (lot.x() >> 4) || (pos.getZ() >> 4) != (lot.z() >> 4)
                        || !occupied.add(pos)) throw new IllegalArgumentException("Invalid camp lot");
            }
        }
        if (past.residents() > 0 && counts.values().stream().anyMatch(n -> n != 0)) {
            throw new IllegalArgumentException("Missing paid building");
        }
    }

    private static void check(Site site, long seed, BlockPos pos) {
        if (Math.abs((pos.getX() >> 4) - (site.x(seed) >> 4)) > 2
                || Math.abs((pos.getZ() >> 4) - (site.z(seed) >> 4)) > 2) {
            throw new IllegalArgumentException("Receipt outside camp");
        }
    }

    UUID id() { return site.identity(seed, 0); }

    enum Step { REUSE, PLACE, WAIT }

    static Step step(boolean matching, boolean empty) {
        return matching ? Step.REUSE : empty ? Step.PLACE : Step.WAIT;
    }

    boolean reconcile(SettlementData data, long now) {
        if (!data.origins.compatible(this)) return false;
        if (data.origins.firstDay(seed, site) != 0) return true;
        var center = streets.getFirst();
        return data.establish(seed, site, past, center.getX(), center.getZ(), now);
    }

    private CompoundTag encode() {
        var tag = new CompoundTag();
        tag.putInt("Version", 1);
        tag.putUUID("Site", id());
        tag.putLong("Seed", seed);
        tag.putLong("Day", past.day());
        tag.putLong("Lost", past.abandoned());
        tag.putInt("Residents", past.residents());
        tag.putString("Condition", past.condition().name());
        tag.put("Stock", CampStock.CODEC.encodeStart(NbtOps.INSTANCE, past.stock()).getOrThrow());
        tag.putLongArray("Streets", streets.stream().mapToLong(BlockPos::asLong).toArray());
        var plans = new ListTag();
        for (var plan : past.buildings()) plans.add(net.minecraft.nbt.StringTag.valueOf(plan.name()));
        tag.put("History", plans);
        var layout = new ListTag();
        for (var lot : lots) {
            var entry = new CompoundTag();
            entry.putString("Plan", lot.plan().name());
            entry.putLong("At", new BlockPos(lot.x(), lot.y(), lot.z()).asLong());
            layout.add(entry);
        }
        tag.put("Lots", layout);
        return tag;
    }

    void begin(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        if (!Files.notExists(file)) throw new IOException("Pending camp receipt already exists");
        var temp = Files.createTempFile(file.getParent(), "arrival-", ".tmp");
        try {
            NbtIo.writeCompressed(encode(), temp);
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static CampJournal read(Path file, long seed, Site site) throws IOException {
        try {
            var tag = NbtIo.readCompressed(file, NbtAccounter.create(2L * 1024 * 1024));
            if (tag.getInt("Version") != 1 || tag.getLong("Seed") != seed
                    || !tag.getUUID("Site").equals(site.identity(seed, 0))) throw new IOException("Wrong camp receipt");
            var stock = CampStock.CODEC.parse(NbtOps.INSTANCE, tag.get("Stock")).getOrThrow();
            var plans = new ArrayList<Plan>();
            for (var item : tag.getList("History", Tag.TAG_STRING)) plans.add(Plan.valueOf(item.getAsString()));
            var past = new Past(tag.getLong("Day"), tag.getLong("Lost"), tag.getInt("Residents"),
                    CampHistory.Condition.valueOf(tag.getString("Condition")), stock, List.copyOf(plans));
            var streets = java.util.Arrays.stream(tag.getLongArray("Streets")).mapToObj(BlockPos::of).toList();
            var lots = new ArrayList<Lot>();
            for (var item : tag.getList("Lots", Tag.TAG_COMPOUND)) {
                var row = (CompoundTag) item;
                var pos = BlockPos.of(row.getLong("At"));
                lots.add(new Lot(Plan.valueOf(row.getString("Plan")), pos.getX(), pos.getY(), pos.getZ()));
            }
            var receipt = new CampJournal(seed, site, past, streets, lots);
            if (!receipt.encode().equals(tag)) throw new IOException("Incomplete camp receipt");
            return receipt;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid camp receipt", invalid);
        }
    }
}
