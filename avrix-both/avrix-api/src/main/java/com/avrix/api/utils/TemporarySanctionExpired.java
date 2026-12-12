package com.avrix.api.utils;

import com.avrix.api.events.AvrixEvents;
import com.avrix.api.utils.TemporarySanctionStore.Key;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;

/**
 * Describes one tracked temporary sanction removed at or after its deadline.
 * The server publishes it to Java listeners on the game thread after persisting the removal.
 * It does not report manual removals or imply that an independent ban or mute has ended.
 * The payload describes the removed record even if the same target receives a new sanction.
 * It omits the moderation reason, raw IP addresses, and credentials.
 * The deadline may stop enforcement before cleanup succeeds. Notifications are live and are not replayed.
 *
 * @param kind        type of sanction that expired
 * @param targetId    normalized username, unsigned decimal SteamID64, or an opaque IP alias;
 *                    IP aliases can be correlated within this process only
 * @param expiresAt   stored deadline of the removed sanction
 * @param processedAt server wall-clock instant after the removal was persisted
 * @see AvrixEvents#TEMPORARY_SANCTION_EXPIRED
 */
public record TemporarySanctionExpired(Kind kind, String targetId, Instant expiresAt, Instant processedAt) {

    static TemporarySanctionExpired from(Key key, Instant expiresAt, Instant processedAt) {
        Kind kind = switch (key.kind()) {
            case USER -> Kind.USERNAME_BAN;
            case STEAM -> Kind.STEAM_ID_BAN;
            case IP -> Kind.IP_BAN;
            case MUTE -> Kind.CHAT_MUTE;
        };
        String targetId = kind == Kind.IP_BAN ? IpAlias.forAddress(key.target()) : key.target();
        return new TemporarySanctionExpired(kind, targetId, expiresAt, processedAt);
    }

    /**
     * Identifies the kind of temporary moderation record that ended.
     */
    public enum Kind {
        /** A ban keyed by username. */
        USERNAME_BAN,
        /** A ban keyed by SteamID64. */
        STEAM_ID_BAN,
        /** A ban keyed by IP address. */
        IP_BAN,
        /** An all-chat mute keyed by username. */
        CHAT_MUTE
    }

    private static final class IpAlias {
        private static final String ALGORITHM = "HmacSHA256";
        private static final SecretKeySpec SECRET = generateKey();

        private IpAlias() {
            throw new UnsupportedOperationException("Utility class cannot be instantiated");
        }

        private static SecretKeySpec generateKey() {
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            return new SecretKeySpec(key, ALGORITHM);
        }

        private static String forAddress(String address) {
            try {
                Mac mac = Mac.getInstance(ALGORITHM);
                mac.init(SECRET);
                return "ip:" + HexFormat.of().formatHex(mac.doFinal(address.getBytes(StandardCharsets.UTF_8)));
            } catch (GeneralSecurityException ex) {
                throw new IllegalStateException("The runtime does not support IP aliases", ex);
            }
        }
    }
}
