package dev.afterfall;

import java.util.Objects;

/** Synthetic, immutable persisted observations. No write is evidence of its own durability. */
public final class RetirementProofCheck {
    enum State { HELD, ACKNOWLEDGED, RETIRED, OPEN, CLOSED }
    enum Action { HOLD, RECLAIM, REUSE }
    record Order(String sender, String target, int lane, long generation, ColdStorageExposure history, int count) {}
    record Record(Order order, State state) {}
    // The independent per-lane fence must survive rollback of the two endpoint saves.
    // OPEN is durable before reservation. CLOSED follows durable acknowledgement and target retirement.
    record Images(Record sender, Record target, Record fence) {
        Action authorize(String from, String to, int lane) {
            if (sender == null || target == null || fence == null
                    || target.state != State.RETIRED || fence.state != State.CLOSED) return Action.HOLD;
            var proof = fence.order;
            if (proof == null || !proof.equals(sender.order) || !proof.equals(target.order)
                    || !Objects.equals(from, proof.sender) || !Objects.equals(to, proof.target)
                    || from == null || to == null || lane < 0 || lane >= 2 || proof.lane != lane
                    || proof.generation <= 0 || proof.generation == Long.MAX_VALUE
                    || proof.history == null || proof.count <= 0 || proof.count > 64) return Action.HOLD;
            if (sender.state == State.ACKNOWLEDGED) return Action.RECLAIM;
            return sender.state == State.RETIRED ? Action.REUSE : Action.HOLD;
        }

        // A fresh reservation must replace CLOSED with a later durable OPEN before debiting.
        Images advance() {
            return switch (authorize("S", "D", 0)) {
                case HOLD -> this;
                case RECLAIM -> new Images(new Record(sender.order, State.RETIRED), target, fence);
                case REUSE -> {
                    Order o = fence.order;
                    var next = new Order(o.sender, o.target, o.lane, Math.incrementExact(o.generation), o.history, o.count);
                    yield new Images(sender, target, new Record(next, State.OPEN));
                }
            };
        }
    }

    private static void require(boolean ok) {
        if (!ok) throw new AssertionError("Unsafe retirement decision");
    }

    private static void held(Images image) {
        require(image.authorize("S", "D", 0) == Action.HOLD && image.advance() == image);
    }

    public static void main(String[] args) {
        var a = new ColdStorageExposure(100, 240, 120, 0);
        var b = new ColdStorageExposure(100, 240, 60, 20);
        var current = new Order("S", "D", 0, 2, a, 3);
        var prior = new Order("S", "D", 0, 1, a, 3);
        var ack = new Record(current, State.ACKNOWLEDGED);
        var retired = new Record(current, State.RETIRED);
        var old = new Record(prior, State.RETIRED);
        var closed = new Record(current, State.CLOSED);
        var open = new Record(current, State.OPEN);
        var former = new Record(prior, State.CLOSED);
        var unresolved = new Record(current, State.HELD);

        // Old counters agree with one another after a two-chunk rollback.
        var rollback = new Images(old, old, closed);
        require(rollback.sender.order.generation == rollback.target.order.generation
                && rollback.target.order.generation < rollback.fence.order.generation);
        held(new Images(old, old, open));
        held(new Images(old, old, closed));
        int checked = 0;
        int allowed = 0;
        for (var source : new Record[]{null, old, unresolved, ack, retired}) {
            for (var destination : new Record[]{null, old, unresolved, retired}) {
                for (var fence : new Record[]{null, open, closed}) {
                    var image = new Images(source, destination, fence);
                    checked++;
                    if (destination == retired && fence == closed && (source == ack || source == retired)) {
                        var ready = source == ack ? image.advance() : image;
                        require(ready.equals(new Images(retired, retired, closed)));
                        require(ready.authorize("S", "D", 0) == Action.REUSE);
                        var reserved = ready.advance();
                        require(reserved.fence.order.generation == 3 && reserved.fence.state == State.OPEN);
                        held(reserved);
                        allowed++;
                    } else held(image);
                }
            }
        }
        require(checked == 60 && allowed == 2);
        held(new Images(ack, retired, former));
        for (var wrong : new Order[]{
                new Order("old", "D", 0, 2, a, 3), new Order("S", "old", 0, 2, a, 3),
                new Order("S", "D", 1, 2, a, 3), new Order("S", "D", 0, 2, b, 3),
                new Order("S", "D", 0, 2, a, 2), new Order("S", "D", 0, 3, a, 3)}) {
            held(new Images(new Record(wrong, State.ACKNOWLEDGED), retired, closed));
            held(new Images(ack, new Record(wrong, State.RETIRED), closed));
            held(new Images(ack, retired, new Record(wrong, State.CLOSED)));
        }
        for (long generation : new long[]{-1, 0, Long.MAX_VALUE}) {
            var invalid = new Order("S", "D", 0, generation, a, 3);
            var end = new Record(invalid, State.RETIRED);
            held(new Images(end, end, new Record(invalid, State.CLOSED)));
        }
        // Explicit limit: coordinated rollback of all three images looks exactly like a valid earlier checkpoint.
        require(new Images(old, old, former).authorize("S", "D", 0) == Action.REUSE);
        System.out.println("AF_RETIRE PASS matrix=" + checked + " held=58 reclaim=1 reuse=1 conflicts=18 boundaries=3");
        System.out.println("AF_RETIRE LIMIT coordinated rollback of both endpoints and the fence is indistinguishable");
    }
}
