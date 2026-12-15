package io.github.brov3r.richmessages.message;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Tracks a one-shot forced disconnect cause for each player.
 * <p>
 * Forced kick and ban requests only expose slot arrays and a technical description, so the
 * affected player is captured when the request is issued and looked up when the disconnect
 * is processed. Players are weak keys so tracking cannot keep them alive. Shared split-screen
 * connections are skipped because the request does not identify which slot caused the
 * disconnect, so no specific player can be attributed.
 *
 * @param <K> player type used as the weak key
 */
final class DisconnectTracker<K> {
    private final Map<K, Cause> causes = new WeakHashMap<>();

    /**
     * Remembers a forced kick or ban for the single player present in the request.
     * <p>
     * Unknown descriptions, empty sessions, shared sessions, null arrays, and mismatched
     * arrays are ignored. An existing cause is kept so unrelated later requests cannot
     * erase the reason a player was disconnected.
     *
     * @param players     player slots referenced by the request
     * @param usernames   usernames for the same slots
     * @param description description identifying the kick or ban operation
     */
    synchronized void record(K[] players, String[] usernames, String description) {
        Cause cause = causeFor(description);
        if (cause == null || players == null || usernames == null || players.length != usernames.length) {
            return;
        }

        int occupied = 0;
        K target = null;
        for (int i = 0; i < players.length; i++) {
            K player = players[i];
            String username = usernames[i];
            if (player != null || (username != null && !username.isBlank())) {
                occupied++;
                target = player;
            }
        }

        if (occupied != 1 || target == null) {
            return;
        }
        causes.putIfAbsent(target, cause);
    }

    /**
     * Removes and returns the recorded cause for a player.
     *
     * @param player player whose disconnect cause should be consumed
     * @return recorded cause, or {@link Cause#LEAVE} when none was recorded
     */
    synchronized Cause consume(K player) {
        Cause cause = causes.remove(player);
        return cause == null ? Cause.LEAVE : cause;
    }

    private static Cause causeFor(String description) {
        if ("command-kick".equals(description) || "avrix-kick".equals(description)) {
            return Cause.KICK;
        }
        if ("command-banid".equals(description) || "avrix-ban".equals(description)) {
            return Cause.BAN;
        }
        return null;
    }

    /**
     * Reason why a player connection was closed.
     */
    enum Cause {
        /**
         * Normal voluntary or unrecognized disconnect.
         */
        LEAVE,

        /**
         * Player was kicked by an operator or plugin.
         */
        KICK,

        /**
         * Player was banned manually or automatically.
         */
        BAN
    }
}
