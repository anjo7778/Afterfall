package dev.afterfall;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32;

/** Test-only write-ahead record for direct aid. The world has a single server-thread writer.
 * A reservation counts until a confirmed no-effect callback releases it. Never replay healing. */
final class ClinicPayments {
    private static final int MAGIC = 0x41464331;
    private static final int SIZE = 56;
    private record Slot(District district, int serial) {}
    record Charge(long ticket, District district, int serial, UUID patient, long until) {
        private Slot slot() { return new Slot(district, serial); }
    }
    private final Path path;
    private final LinkedHashMap<Slot, Charge> active = new LinkedHashMap<>();
    private long end;
    private boolean stopped;

    private ClinicPayments(Path path) {
        this.path = path;
    }

    static ClinicPayments open(Path path) throws IOException {
        var journal = new ClinicPayments(path);
        // The caller creates a new file explicitly. A missing established file is an error.
        try (var ch = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            long length = ch.size();
            if (length % SIZE != 0) throw new IOException("Partial clinic record");
            var row = ByteBuffer.allocate(SIZE);
            while (journal.end < length) {
                row.clear();
                while (row.hasRemaining()) {
                    if (ch.read(row) <= 0) throw new IOException("Short clinic record");
                }
                row.flip();
                if (row.getInt() != MAGIC || row.getInt(SIZE - 4) != checksum(row)) {
                    throw new IOException("Invalid clinic record");
                }
                int operation = row.getInt();
                var district = new District(row.getInt(), row.getInt());
                int serial = row.getInt();
                long ticket = row.getLong();
                var patient = new UUID(row.getLong(), row.getLong());
                long until = row.getLong();
                journal.apply(new Charge(ticket, district, serial, patient, until), operation);
                journal.end += SIZE;
            }
        }
        return journal;
    }

    Collection<Charge> active() {
        return List.copyOf(active.values());
    }

    Charge reserve(District district, int serial, UUID patient, long until) throws IOException {
        var charge = new Charge(end / SIZE + 1, district, serial, patient, until);
        append(charge, 1);
        return charge;
    }

    void release(Charge charge) throws IOException {
        append(charge, -1);
    }

    private static int checksum(ByteBuffer row) {
        var sum = new CRC32();
        sum.update(row.array(), 0, SIZE - 4);
        return (int) sum.getValue();
    }

    private void apply(Charge charge, int operation) throws IOException {
        if (charge.serial < 1 || charge.serial > District.MAX_AID || charge.until < 0
                || charge.ticket < 1) throw new IOException("Invalid clinic charge");
        var slot = charge.slot();
        if (operation == 1 && charge.ticket == end / SIZE + 1 && active.putIfAbsent(slot, charge) == null) return;
        if (operation == -1 && active.remove(slot, charge)) return;
        throw new IOException("Inconsistent clinic charge sequence");
    }

    private void append(Charge charge, int operation) throws IOException {
        if (stopped) throw new IOException("Clinic journal requires reopen");
        // Fail closed on any error, including a partial write or uncertain force.
        stopped = true;
        apply(charge, operation);
        var row = ByteBuffer.allocate(SIZE);
        row.putInt(MAGIC).putInt(operation).putInt(charge.district.x()).putInt(charge.district.z())
                .putInt(charge.serial).putLong(charge.ticket).putLong(charge.patient.getMostSignificantBits())
                .putLong(charge.patient.getLeastSignificantBits()).putLong(charge.until);
        row.putInt(checksum(row)).flip();
        try (var ch = FileChannel.open(path, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
                var lock = ch.tryLock()) {
            if (lock == null || ch.size() != end) throw new IOException("Unexpected clinic writer");
            ch.position(end);
            while (row.hasRemaining()) {
                if (ch.write(row) <= 0) throw new IOException("Short clinic write");
            }
            ch.force(true);
        }
        end += SIZE;
        stopped = false;
    }
}
