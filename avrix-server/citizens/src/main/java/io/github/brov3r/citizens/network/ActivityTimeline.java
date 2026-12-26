package io.github.brov3r.citizens.network;

import io.github.brov3r.citizens.api.CitizenActivity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tracks active citizen activities and their expiration deadlines.
 *
 * <p>Storage is allocated lazily on the first started activity and released when no activity
 * remains, so ticking an empty timeline performs no work.</p>
 */
final class ActivityTimeline {
    private static final long MIN_DURATION_MILLIS = 250L;
    private static final long MAX_DURATION_MILLIS = 600_000L;

    private Map<UUID, ScheduledActivity> activities;
    private long nearestDeadline = Long.MAX_VALUE;

    /**
     * Checks whether an activity is supported as a visual citizen activity.
     *
     * @param activity activity to check, may be null
     * @return true if the activity is supported, false when null or a door action
     */
    static boolean validActivity(CitizenActivity activity) {
        return activity != null
                && activity != CitizenActivity.OPEN_DOOR
                && activity != CitizenActivity.CLOSE_DOOR;
    }

    /**
     * Checks whether a requested activity duration is within accepted bounds.
     *
     * @param durationMillis duration in milliseconds
     * @return true if the duration is between 250 and 600000 milliseconds inclusive
     */
    static boolean validDuration(long durationMillis) {
        return durationMillis >= MIN_DURATION_MILLIS && durationMillis <= MAX_DURATION_MILLIS;
    }

    /**
     * Starts tracking an activity without a completion callback when the citizen is not already
     * performing one.
     *
     * @param id citizen identifier, rejected when null
     * @param activity visual activity to perform, rejected when unsupported
     * @param durationMillis duration in milliseconds, rejected when out of bounds
     * @param nowMillis current time in milliseconds
     * @return true when the activity was started, false when rejected or already active
     */
    boolean play(UUID id, CitizenActivity activity, long durationMillis, long nowMillis) {
        return play(id, activity, durationMillis, nowMillis, null);
    }

    /**
     * Starts tracking an activity with an optional completion callback when the citizen is not
     * already performing one.
     *
     * @param id citizen identifier, rejected when null
     * @param activity visual activity to perform, rejected when unsupported
     * @param durationMillis duration in milliseconds, rejected when out of bounds
     * @param nowMillis current time in milliseconds
     * @param completed callback stored with the activity and exposed on expiration, may be null
     * @return true when the activity was started, false when rejected or already active
     */
    boolean play(UUID id, CitizenActivity activity, long durationMillis, long nowMillis,
                 Runnable completed) {
        if (id == null || !validActivity(activity) || !validDuration(durationMillis)) {
            return false;
        }
        if (activities != null && activities.containsKey(id)) {
            return false;
        }
        if (activities == null) {
            activities = new LinkedHashMap<>();
        }
        long deadline = deadline(nowMillis, durationMillis);
        activities.put(id, new ScheduledActivity(activity, deadline, completed));
        nearestDeadline = Math.min(nearestDeadline, deadline);
        return true;
    }

    /**
     * Stops tracking an active activity without producing exit notifications.
     *
     * @param id citizen identifier, ignored when null
     * @return true if an activity was removed, false otherwise
     */
    boolean stop(UUID id) {
        if (id == null || activities == null) {
            return false;
        }
        ScheduledActivity removed = activities.remove(id);
        if (activities.isEmpty()) {
            activities = null;
            nearestDeadline = Long.MAX_VALUE;
        }
        return removed != null;
    }

    /**
     * Checks whether a citizen currently has a tracked activity.
     *
     * @param id citizen identifier, may be null
     * @return true when the citizen has an active activity, false otherwise
     */
    boolean performing(UUID id) {
        return id != null && activities != null && activities.containsKey(id);
    }

    /**
     * Returns the active activity of a citizen.
     *
     * @param id citizen identifier, may be null
     * @return tracked activity, or null when the citizen has none
     */
    CitizenActivity activity(UUID id) {
        if (id == null || activities == null) {
            return null;
        }
        ScheduledActivity scheduled = activities.get(id);
        return scheduled == null ? null : scheduled.activity();
    }

    /**
     * Selects an activity to replay without removing a pending completion from the server tick.
     *
     * @param id citizen visible to a new or reconnecting observer
     * @param nowMillis snapshot time in milliseconds
     * @return the activity before its deadline, otherwise null
     */
    CitizenActivity snapshot(UUID id, long nowMillis) {
        ScheduledActivity scheduled = activities == null ? null : activities.get(id);
        return scheduled != null && nowMillis < scheduled.endMillis() ? scheduled.activity() : null;
    }

    /**
     * Removes and returns every activity whose deadline has been reached.
     *
     * @param nowMillis current time in milliseconds
     * @return expired activities in insertion order, or an empty list when none expired
     */
    List<ExpiredActivity> expire(long nowMillis) {
        if (activities == null || nowMillis < nearestDeadline) {
            return List.of();
        }
        List<ExpiredActivity> expired = null;
        long nextDeadline = Long.MAX_VALUE;
        var iterator = activities.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, ScheduledActivity> entry = iterator.next();
            ScheduledActivity scheduled = entry.getValue();
            if (nowMillis >= scheduled.endMillis()) {
                if (expired == null) {
                    expired = new ArrayList<>();
                }
                expired.add(new ExpiredActivity(entry.getKey(), scheduled.activity(),
                        scheduled.completed()));
                iterator.remove();
            } else {
                nextDeadline = Math.min(nextDeadline, scheduled.endMillis());
            }
        }
        nearestDeadline = nextDeadline;
        if (activities.isEmpty()) {
            activities = null;
        }
        return expired == null ? List.of() : expired;
    }

    /**
     * Removes every tracked activity without producing exit notifications.
     */
    void clear() {
        activities = null;
        nearestDeadline = Long.MAX_VALUE;
    }

    private static long deadline(long nowMillis, long durationMillis) {
        long deadline = nowMillis + durationMillis;
        return deadline < nowMillis ? Long.MAX_VALUE : deadline;
    }

    /**
     * Scheduled activity metadata without any player or view reference.
     *
     * @param activity visual activity being performed
     * @param endMillis time in milliseconds when the activity expires
     * @param completed completion callback exposed on expiration, may be null
     */
    private record ScheduledActivity(CitizenActivity activity, long endMillis, Runnable completed) {
    }

    /**
     * Expired activity entry reported by {@link #expire(long)}.
     *
     * @param id citizen identifier whose activity expired
     * @param activity visual activity that expired
     * @param completed completion callback of the expired activity, may be null
     */
    record ExpiredActivity(UUID id, CitizenActivity activity, Runnable completed) {
    }
}
