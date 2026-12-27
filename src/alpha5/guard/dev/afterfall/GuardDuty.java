package dev.afterfall;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Decides what one guard does about ammunition. No Minecraft types, so the same rules run in unit tests and in the game.
 *
 * <p>Only the request, the last receipt and the hold are saved. The step is not: after loading, the guard looks at its
 * gun and hands again. Asking twice with the same request is harmless, see {@link GuardDepot}.
 */
final class GuardDuty {
    enum Step { PATROL, COVER, WALK, RELOAD, RETURN }
    enum Place { COVER, DEPOT, POST }
    /** HELD: guard and depot come from different saves. GONE: no depot there, or it is not loaded. */
    enum Answer { READY, NO_STOCK, HANDS_FULL, GONE, HELD }

    /** @param last the request behind the last rounds collected, which the depot has to confirm */
    record Saved(UUID request, UUID last, boolean held) {
        static final Saved NEW = new Saved(null, null, false);
    }

    /** Everything the rules may see and do. Called on one thread. */
    interface Body {
        /** False without a gun whose rounds can be counted, for example without TaCZ. */
        boolean armed();
        int loaded();
        int capacity();
        /** Rounds in the hand that fit the gun. */
        int spare();
        boolean threatened();
        /** Whether there is a place out of the threat's sight. */
        boolean cover();
        boolean at(Place place);
        /** Starts or continues walking. False while there is no route. */
        boolean walk(Place place);
        void patrol();
        void stay();
        /** Starts or continues the gun's own reload. */
        void reload();
        Answer reserve(UUID request, UUID last);
        /** Moves the reserved rounds into the hand, all or none. */
        Answer collect(UUID request, UUID last);
        void release(UUID request);
        void save(Saved saved);
    }

    /** In ticks. Hiding and walking together stay below {@link GuardDepot#RESERVED}. */
    static final int RETRY = 600, HIDE = 200, NO_ROUTE = 60, WALK = 600, RELOAD = 200;

    private final Supplier<UUID> ids;
    private Saved saved;
    private Step step = Step.PATROL;
    private long since, retryAt, noRouteSince = -1;
    // Per errand. Otherwise a threat that comes and goes could keep an empty guard in cover forever.
    private int hidden;

    GuardDuty(Saved saved, Supplier<UUID> ids) {
        this.saved = saved;
        this.ids = ids;
    }

    Step step() {
        return step;
    }

    Saved saved() {
        return saved;
    }

    static boolean low(Body body) {
        return body.loaded() * 4 <= body.capacity();
    }

    /** False leaves the guard to its ordinary combat behavior. */
    boolean wants(Body body, long now) {
        if (!body.threatened()) return true;
        if (!body.armed() || !low(body)) return false;
        return body.spare() > 0 || !saved.held() && now >= retryAt || hidden < HIDE && body.cover();
    }

    void tick(Body body, long now) {
        if (!body.armed()) {
            if (step == Step.WALK || step == Step.COVER) release(body);
            enter(Step.PATROL, now);
            body.patrol();
            return;
        }
        if (hide(body, now)) return;
        switch (step) {
            case PATROL -> {
                if (low(body) && now >= retryAt && (body.spare() > 0 || !saved.held())) begin(body, now);
                else body.patrol();
            }
            case COVER -> begin(body, now);
            case WALK -> fetch(body, now);
            case RELOAD -> {
                if (body.spare() == 0 || body.loaded() >= body.capacity()) enter(Step.RETURN, now);
                else if (now - since >= RELOAD) later(body, now);
                else body.reload();
            }
            case RETURN -> {
                if (body.at(Place.POST) || !travel(body, Place.POST, now)) {
                    hidden = 0;
                    enter(Step.PATROL, now);
                }
            }
        }
    }

    private boolean hide(Body body, long now) {
        if (!body.threatened() || !low(body) || hidden >= HIDE || !body.cover()) return false;
        hidden++;
        if (step != Step.COVER) enter(Step.COVER, now);
        if (!body.at(Place.COVER)) {
            if (travel(body, Place.COVER, now)) return true;
            hidden = HIDE;
            return false;
        }
        if (body.spare() > 0) body.reload();
        else body.stay();
        return true;
    }

    /** Rounds already in the hand come first, so an interrupted errand never collects twice. */
    private void begin(Body body, long now) {
        if (body.spare() > 0) {
            enter(Step.RELOAD, now);
            return;
        }
        if (!low(body) || saved.held() || now < retryAt) {
            enter(Step.RETURN, now);
            return;
        }
        if (saved.request() == null) save(body, new Saved(ids.get(), saved.last(), false));
        act(body, body.reserve(saved.request(), saved.last()), Step.WALK, now);
    }

    private void fetch(Body body, long now) {
        if (!body.at(Place.DEPOT)) {
            if (!travel(body, Place.DEPOT, now)) later(body, now);
            return;
        }
        // Again on arrival: the reservation may have run out, and others can take stock at any time.
        var answer = body.reserve(saved.request(), saved.last());
        if (answer == Answer.READY) answer = body.collect(saved.request(), saved.last());
        if (answer == Answer.READY) save(body, new Saved(null, saved.request(), false));
        act(body, answer, Step.RELOAD, now);
    }

    private void act(Body body, Answer answer, Step next, long now) {
        switch (answer) {
            case READY -> enter(next, now);
            case HELD -> {
                // Nobody can tell whether the rounds were lost or doubled. A person has to assign the depot again.
                save(body, new Saved(saved.request(), saved.last(), true));
                enter(Step.RETURN, now);
            }
            default -> later(body, now);
        }
    }

    private void later(Body body, long now) {
        release(body);
        retryAt = now + RETRY;
        enter(Step.RETURN, now);
    }

    private void release(Body body) {
        if (saved.request() != null) body.release(saved.request());
    }

    private boolean travel(Body body, Place place, long now) {
        if (body.walk(place)) noRouteSince = -1;
        else if (noRouteSince < 0) noRouteSince = now;
        return (noRouteSince < 0 || now - noRouteSince < NO_ROUTE) && now - since < WALK;
    }

    private void enter(Step next, long now) {
        if (step == next) return;
        step = next;
        since = now;
        noRouteSince = -1;
    }

    private void save(Body body, Saved next) {
        saved = next;
        body.save(next);
    }
}
