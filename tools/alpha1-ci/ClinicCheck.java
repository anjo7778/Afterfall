package dev.afterfall;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Journal boundary only. The villager receipt and rollback checks require the in-game fixture. */
final class ClinicCheck {
    private static final District HOME = new District(-1, 7);
    private static final UUID NPC = new UUID(1, 2);

    public static void main(String[] args) throws IOException {
        Path dir = Files.createTempDirectory("clinic-");
        Path file = Files.createFile(dir.resolve("complete.bin"));
        var payments = ClinicPayments.open(file);
        payments.reserve(HOME, 1, NPC, 1300);
        payments.reserve(HOME, 2, NPC, 2500);
        var expected = List.of(new ClinicPayments.Charge(1, HOME, 1, NPC, 1300),
                new ClinicPayments.Charge(2, HOME, 2, NPC, 2500));
        byte[] good = Files.readAllBytes(file);
        check(good.length == 112, "expected two v1 records");

        Path missing = dir.resolve("missing.bin");
        rejects(() -> ClinicPayments.open(missing));
        check(Files.notExists(missing), "missing file recreated");
        damaged(dir.resolve("partial.bin"), Arrays.copyOf(good, 111));
        byte[] invalid = good.clone();
        invalid[80] ^= 1;
        damaged(dir.resolve("checksum.bin"), invalid);
        // Both checksums are valid but ticket one must not replay over ticket two.
        byte[] replay = good.clone();
        System.arraycopy(good, 0, replay, 56, 56);
        damaged(dir.resolve("replay.bin"), replay);

        var reopened = ClinicPayments.open(file);
        check(expected.equals(List.copyOf(reopened.active())), "wrong patient, district or cooldown");
        check(Arrays.equals(good, Files.readAllBytes(file)), "read changed valid history");
        rejects(() -> reopened.reserve(HOME, 2, new UUID(3, 4), 2600));
        check(Arrays.equals(good, Files.readAllBytes(file)), "sold an occupied kit twice");

        var remaining = ClinicPayments.open(file);
        var canceled = remaining.reserve(HOME, 3, NPC, 3700);
        remaining.release(canceled);
        var third = remaining.reserve(HOME, 3, NPC, 3800);
        var fourth = remaining.reserve(HOME, 4, NPC, 5000);
        rejects(() -> remaining.reserve(HOME, 5, NPC, 6200));
        var full = ClinicPayments.open(file);
        check(List.copyOf(full.active()).equals(List.of(expected.get(0), expected.get(1), third, fourth)),
                "wrong stock after cancel, replacement or fifth attempt");
        check(HOME.report(0, 1, 0, full.active().size()).aid() == 0, "district still has stock");
        System.out.println("PASS missing, partial, checksum, replay, reopen, collision, release, four-kit cap");
    }

    private static void damaged(Path path, byte[] bytes) throws IOException {
        Files.write(path, bytes);
        for (int i = 0; i < 2; i++) {
            rejects(() -> ClinicPayments.open(path));
            check(Arrays.equals(bytes, Files.readAllBytes(path)), "recovery rewrote damaged history");
        }
    }

    @FunctionalInterface
    private interface Attempt { void run() throws IOException; }

    private static void rejects(Attempt attempt) {
        try {
            attempt.run();
            throw new AssertionError("unsafe journal operation accepted");
        } catch (IOException expected) {
            // Only a rejected read or reservation is a pass.
        }
    }

    private static void check(boolean condition, String why) {
        if (!condition) throw new AssertionError(why);
    }
}
