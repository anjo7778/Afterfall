package dev.afterfall;

/** Synthetic immutable chunk images, one reserved transfer at a time. No world or provider access. */
public final class FoodSplitSaveCheck {
    private static final ColdStorageExposure A = new ColdStorageExposure(100, 240, 120, 0);
    private static final ColdStorageExposure B = new ColdStorageExposure(100, 240, 60, 20);

    record Lot(ColdStorageExposure exposure, int count) {
        Lot add(Lot incoming) {
            require(exposure.equals(incoming.exposure), "Incompatible histories");
            int sum = Math.addExact(count, incoming.count);
            require(count >= 0 && incoming.count > 0 && sum <= 64, "Insufficient space");
            return new Lot(exposure, sum);
        }
    }
    record Stock(Lot a, Lot b) {
        Stock add(Stock incoming) { return new Stock(a.add(incoming.a), b.add(incoming.b)); }
    }
    record Intent(long sequence, String sender, String recipient, Stock cargo) {}
    // Either pending or released retains the entire intent until durable reconciliation.
    record Source(String installation, Stock remaining, Intent intent, boolean pending) {}
    // Receipt and inventory are fields of the same atomic destination image.
    record Destination(String installation, Stock inventory, Intent receipt) {}
    record Snapshot(Source source, Destination destination) {}

    private static Stock stock(int a, int b) { return new Stock(new Lot(A, a), new Lot(B, b)); }
    // Explicit initialized marker. Missing receipt data must never mean "undelivered".
    private static final Intent UNUSED = new Intent(0, "", "", stock(0, 0));
    private static final Intent ORDER = new Intent(17, "source-3", "barrel-8", stock(3, 2));
    private static final Source BEFORE = new Source(ORDER.sender, stock(4, 3), ORDER, true);
    private static final Source AFTER = new Source(ORDER.sender, stock(4, 3), ORDER, false);
    private static final Destination EMPTY_RECEIPT = new Destination(ORDER.recipient, stock(61, 62), UNUSED);
    private static final Destination DELIVERED = new Destination(ORDER.recipient, stock(64, 64), ORDER);
    private static final Snapshot DONE = new Snapshot(AFTER, DELIVERED);

    // Caller must fence inventory access until reconciliation. Never infer delivery from counts.
    private static Snapshot recover(Snapshot saved, Intent durable) {
        Source s = saved.source;
        Destination d = saved.destination;
        require(s != null && d != null && durable != null && durable.equals(s.intent), "Missing reservation");
        require(s.installation.equals(durable.sender) && d.installation.equals(durable.recipient),
                "Changed installation");
        if (UNUSED.equals(d.receipt)) {
            // Only valid for a known intact, initially receipt-free destination image.
            d = new Destination(d.installation, d.inventory.add(durable.cargo), durable);
        } else {
            require(durable.equals(d.receipt), "Conflicting receipt");
        }
        return new Snapshot(new Source(s.installation, s.remaining, durable, false), d);
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException(reason);
    }

    private static void totals(Snapshot image, int a, int b) {
        var s = image.source;
        var d = image.destination.inventory;
        var cargo = s.pending ? s.intent.cargo : stock(0, 0);
        for (var inventory : new Stock[]{s.remaining, cargo, d})
            require(inventory.a.exposure.equals(A) && inventory.b.exposure.equals(B), "History changed");
        require(s.remaining.a.count + cargo.a.count + d.a.count == a
                && s.remaining.b.count + cargo.b.count + d.b.count == b, "Wrong physical counts");
    }

    private static void replay(Snapshot saved, Snapshot expected) {
        Snapshot recovered = recover(saved, ORDER);
        require(expected.equals(recovered), "Wrong recovered image");
        // Interrupt the repair itself before either write, after each individual write, and after both.
        for (Source source : new Source[]{saved.source, recovered.source}) {
            for (Destination destination : new Destination[]{saved.destination, recovered.destination}) {
                var restarted = recover(new Snapshot(source, destination), ORDER);
                require(expected.equals(restarted) && restarted.equals(recover(restarted, ORDER)), "Repeated delivery");
            }
        }
    }

    private static void reject(Snapshot saved, Intent intent) {
        try {
            recover(saved, intent);
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("Ambiguous state was released");
    }

    public static void main(String[] args) {
        var sourceFirst = new Snapshot(AFTER, EMPTY_RECEIPT);
        var destinationFirst = new Snapshot(BEFORE, DELIVERED);
        totals(sourceFirst, 65, 65);
        totals(destinationFirst, 71, 69);
        System.out.println("AF_SPLIT unprotected source-first=130 destination-first=140 expected=135");
        for (Source s : new Source[]{BEFORE, AFTER}) {
            for (Destination d : new Destination[]{EMPTY_RECEIPT, DELIVERED}) {
                var saved = new Snapshot(s, d);
                replay(saved, DONE);
                totals(recover(saved, ORDER), 68, 67);
            }
        }
        // Same item counts as an undelivered image, but the transferred food was consumed.
        var eaten = new Destination(ORDER.recipient, EMPTY_RECEIPT.inventory, ORDER);
        replay(new Snapshot(BEFORE, eaten), new Snapshot(AFTER, eaten));
        totals(recover(new Snapshot(BEFORE, eaten), ORDER), 65, 65);
        reject(sourceFirst, null);
        reject(new Snapshot(BEFORE, new Destination(ORDER.recipient, stock(61, 62), null)), ORDER);
        reject(new Snapshot(BEFORE, null), ORDER);
        reject(new Snapshot(BEFORE, new Destination("replacement", stock(61, 62), UNUSED)), ORDER);
        reject(new Snapshot(BEFORE, new Destination(ORDER.recipient, stock(61, 63), UNUSED)), ORDER);
        reject(new Snapshot(BEFORE, new Destination(ORDER.recipient, new Stock(new Lot(B, 61), new Lot(B, 62)), UNUSED)), ORDER);
        for (Intent conflict : new Intent[]{
                new Intent(16, ORDER.sender, ORDER.recipient, ORDER.cargo),
                new Intent(17, ORDER.sender, ORDER.recipient, stock(2, 3)),
                new Intent(17, ORDER.sender, ORDER.recipient, new Stock(new Lot(B, 3), new Lot(A, 2)))}) {
            reject(new Snapshot(BEFORE, new Destination(ORDER.recipient, stock(61, 62), conflict)), ORDER);
        }
        System.out.println("AF_SPLIT PASS A=68 B=67 saveOrders=4 repairCuts=20 consumed=5 refusals=9");
    }
}
