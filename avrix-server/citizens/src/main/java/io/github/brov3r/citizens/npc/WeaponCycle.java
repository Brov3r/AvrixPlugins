package io.github.brov3r.citizens.npc;

/**
 * Server clock for one firearm. Ammunition moves only on completed reloads and confirmed hits.
 */
final class WeaponCycle {
    private static final long AIM_MILLIS = 450;
    private static final long RELOAD_MILLIS = 2_500;
    private final int capacity;
    private int loaded;
    private int reserve;
    private long ready;
    private long lastSeen;
    private long timeoutMillis = 3_000L;
    private Object target;
    private Step step = Step.IDLE;

    WeaponCycle(int capacity, int spares) {
        this.capacity = Math.clamp(capacity, 1, 200);
        loaded = this.capacity;
        reserve = this.capacity * Math.clamp(spares, 0, 10);
    }

    Step prepare(Object identity, long now) {
        if (stale(now)) {
            cancel();
        }
        lastSeen = now;
        if (loaded == 0) {
            if (reserve == 0) {
                return Step.EMPTY;
            }
            if (step != Step.RELOAD) {
                target = null;
                ready = now + RELOAD_MILLIS;
                step = Step.RELOAD;
            }
            if (now < ready) {
                return Step.RELOAD;
            }
            loaded = Math.min(capacity, reserve);
            reserve -= loaded;
        }
        if (step != Step.AIM || target != identity) {
            target = identity;
            step = Step.AIM;
            ready = now + AIM_MILLIS;
        }
        return now < ready ? Step.AIM : Step.FIRE;
    }

    void schedule(long window) {
        timeoutMillis = Math.max(3_000L, window);
    }

    void fired() {
        if (step == Step.AIM && loaded > 0) {
            loaded--;
        }
        cancel();
    }

    void cancel() {
        step = Step.IDLE;
        target = null;
    }

    boolean stale(long now) {
        return step != Step.IDLE && (now < lastSeen || now - lastSeen > timeoutMillis);
    }

    int loaded() {
        return loaded;
    }

    int reserve() {
        return reserve;
    }

    Step step() {
        return step;
    }

    enum Step {
        /** No pending weapon action. */
        IDLE,
        /** Waiting for the same target to remain in sight. */
        AIM,
        /** Transferring a spare magazine. */
        RELOAD,
        /** A shot may be attempted this tick. */
        FIRE,
        /** No ammunition left. */
        EMPTY
    }
}
