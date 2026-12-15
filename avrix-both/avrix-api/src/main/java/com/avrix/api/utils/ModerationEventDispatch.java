package com.avrix.api.utils;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.events.EventManager;
import com.avrix.api.scheduler.Scheduler;
import com.avrix.api.utils.ModerationEvent.Target;
import com.avrix.api.utils.TemporarySanctionStore.Key;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import zombie.network.GameServer;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;

/**
 * Queues explicit moderation notification events for the next server game tick.
 */
final class ModerationEventDispatch {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModerationEventDispatch.class);

    private ModerationEventDispatch() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    static void ban(Target target, String value, boolean banned, Instant expiresAt) {
        enqueue(banned ? AvrixEvents.PLAYER_BANNED : AvrixEvents.PLAYER_UNBANNED, target, value, expiresAt);
    }

    static void mute(String username, boolean muted, Instant expiresAt) {
        enqueue(muted ? AvrixEvents.PLAYER_MUTED : AvrixEvents.PLAYER_UNMUTED, Target.USERNAME, username, expiresAt);
    }

    static void temporary(Key key, boolean applied, Instant expiresAt) {
        switch (key.kind()) {
            case USER -> ban(Target.USERNAME, key.target(), applied, expiresAt);
            case STEAM -> ban(Target.STEAM_ID, key.target(), applied, expiresAt);
            case IP -> ban(Target.IP, key.target(), applied, expiresAt);
            case MUTE -> mute(key.target(), applied, expiresAt);
            default -> throw new IllegalStateException("Unsupported temporary sanction kind: " + key.kind());
        }
    }

    private static void enqueue(String name, Target target, String value, Instant expiresAt) {
        try {
            if (!GameServer.server || !EventManager.hasListeners(name)) {
                return;
            }
            if (value == null || value.isBlank()) {
                return;
            }
            String targetId = canonicalize(target, value);
            if (targetId == null) {
                return;
            }
            ModerationEvent event = new ModerationEvent(target, targetId, Optional.ofNullable(expiresAt));
            Scheduler.get().runNextTick(ModerationEventDispatch.class, () -> EventManager.publish(name, event));
        } catch (RejectedExecutionException exception) {
            LOGGER.debug("Could not queue {} during scheduler shutdown", name, exception);
        } catch (RuntimeException exception) {
            LOGGER.warn("Could not queue {}", name, exception);
        }
    }

    private static String canonicalize(Target target, String value) {
        return switch (target) {
            case USERNAME, ACCOUNT_IP -> ModerationActionUtils.accountKey(value.strip());
            case STEAM_ID -> ModerationActionUtils.canonicalSteamId(value);
            case IP -> {
                String address = ModerationActionUtils.canonicalIp(value);
                yield address == null ? null : TemporarySanctionExpired.IpAlias.forAddress(address);
            }
        };
    }
}
