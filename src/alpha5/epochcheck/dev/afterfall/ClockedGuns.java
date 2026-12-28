package dev.afterfall;

import com.tacz.guns.util.time.GunTime;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Test only, compiled with its own check. Ends every preparation when TaCZ's clock starts over, which it does while a single-player
 * world closes. TaCZ publishes its draw time only when the guard ticks, so until then an old 0 would still look like a ready gun.
 *
 * <p>{@link PreparedGuns} compares the record of a guard whenever it is asked. This class hands it one that is bound to the clock
 * and is gone after a reset. Neither PreparedGuns nor KeptReloadWeapon has to change. Calls nothing in TaCZ by itself, so a gun is
 * only drawn again when the owner prepares it again. Server thread only.
 */
final class ClockedGuns implements PreparedGuns.Access {
    private static final class Period {
        /** Weak, because TaCZ's record leads back to the guard. */
        final WeakReference<Object> data;
        final long epoch;
        /** The latest time seen, in case the time falls before the epoch changes. */
        long now;

        Period(Object data) {
            this.data = new WeakReference<>(data);
            now = GunTime.nowMillis();
            epoch = GunTime.epoch();
        }

        boolean over(Object present) {
            if (data.get() != present || GunTime.epoch() != epoch) return true;
            long time = GunTime.nowMillis();
            if (time < now) return true;
            now = time;
            return false;
        }
    }

    private final PreparedGuns.Access access;
    private final Map<Responder, Period> periods = new WeakHashMap<>();

    ClockedGuns(PreparedGuns.Access access) {
        this.access = access;
    }

    @Override public Object operator(Responder guard) { return access.operator(guard); }

    /** Null after a reset, also after one in the middle of a preparation. That is never a valid record. */
    @Override public Object data(Responder guard) {
        var period = periods.get(guard);
        if (period == null) return null;
        if (!period.over(access.data(guard))) return period;
        periods.remove(guard);
        return null;
    }

    /** The first call of a preparation. The period has to begin before TaCZ notes any time. */
    @Override public void initialData(Responder guard) {
        periods.put(guard, new Period(access.data(guard)));
        access.initialData(guard);
    }

    @Override public void draw(Responder guard) { access.draw(guard); }
}
