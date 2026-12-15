package com.avrix.api.utils;

import com.avrix.api.events.AvrixEvents;

import java.time.Instant;
import java.util.Optional;

/**
 * Describes one explicit moderation change for a ban or all-chat mute.
 * <p>
 * The server publishes it to Java listeners on the game thread on the next server tick.
 * Each instance is a snapshot of the reported change, not the current sanction state; for a short-lived
 * sanction, natural expiry may already have been delivered before this event is published.
 * Natural expiry is reported separately by {@link TemporarySanctionExpired}.
 * The payload omits the moderation reason and actor, and raw IP addresses are never exposed.
 *
 * @param target    kind of identifier used by the sanction
 * @param targetId  normalized account username for {@link Target#USERNAME} and {@link Target#ACCOUNT_IP},
 *                  unsigned decimal SteamID64 for {@link Target#STEAM_ID}, or an opaque process-local
 *                  IP alias for {@link Target#IP}; aliases can be correlated within this process only
 * @param expiresAt deadline of the affected sanction, empty for a permanent change, and otherwise present
 *                  including on removal
 * @see AvrixEvents#PLAYER_BANNED
 * @see AvrixEvents#PLAYER_UNBANNED
 * @see AvrixEvents#PLAYER_MUTED
 * @see AvrixEvents#PLAYER_UNMUTED
 */
public record ModerationEvent(Target target, String targetId, Optional<Instant> expiresAt) {

    /**
     * Identifies how a moderation sanction is keyed.
     */
    public enum Target {
        /** A ban or mute keyed by normalized account username. */
        USERNAME,
        /** A ban keyed by canonical unsigned decimal SteamID64. */
        STEAM_ID,
        /** An address-only ban keyed by an opaque process-local IP alias. */
        IP,
        /** An IP ban keyed by the normalized username of the associated account. */
        ACCOUNT_IP
    }
}
