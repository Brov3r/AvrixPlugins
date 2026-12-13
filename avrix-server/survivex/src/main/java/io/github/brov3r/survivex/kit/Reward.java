package io.github.brov3r.survivex.kit;

import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.permissions.PlayerPermission;
import io.github.brov3r.survivex.command.CommandBook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;

import java.time.Instant;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;

/**
 * Promo or referral reward that grants one kit or one permission.
 * <p>
 * The reward is delivered after the caller has already stored its own redemption state;
 * this class never creates regular kit claims and never rolls a redemption back.
 */
public final class Reward {

    private static final Logger LOGGER = LoggerFactory.getLogger(Reward.class);

    private final String kitId;
    private final String permission;
    private final int durationSeconds;

    private Reward(String kitId, String permission, int durationSeconds) {
        this.kitId = kitId;
        this.permission = permission;
        this.durationSeconds = durationSeconds;
    }

    /**
     * Parses and validates a reward definition.
     * <p>
     * Exactly one of {@code kit} and {@code permission} must be nonblank. An absent
     * {@code duration-seconds} or the value {@code 0} means a permanent permission grant.
     * A malformed duration is rejected instead of being treated as permanent. Permission
     * nodes starting with {@code -} are rejected because they deny rather than grant access.
     *
     * @param node reward configuration node
     * @return validated reward definition
     * @throws NullPointerException     if {@code node} is {@code null}
     * @throws IllegalArgumentException if the node is not a mapping or any field is invalid
     */
    public static Reward parse(CommentedConfigurationNode node) throws IllegalArgumentException {
        Objects.requireNonNull(node, "Reward node cannot be null");
        if (!node.isMap()) {
            throw new IllegalArgumentException("Reward config must be a mapping");
        }
        String kit = readText(node.node("kit"), "kit");
        String permission = readText(node.node("permission"), "permission");
        boolean hasKit = !kit.isEmpty();
        boolean hasPermission = !permission.isEmpty();
        if (hasKit == hasPermission) {
            throw new IllegalArgumentException("Reward must define exactly one of kit or permission");
        }
        if (hasPermission && permission.startsWith("-")) {
            throw new IllegalArgumentException("Reward permission cannot be negated");
        }
        int durationSeconds = readDuration(node.node("duration-seconds"));
        if (hasKit) {
            return new Reward(Kit.canonicalId(kit), null, durationSeconds);
        }
        return new Reward(null, permission.toLowerCase(Locale.ROOT), durationSeconds);
    }

    /**
     * Checks whether the reward can be delivered to the player right now.
     * <p>
     * Kit rewards check item types and inventory space only, ignoring ordinary kit permissions,
     * limits, cooldowns and availability windows. Permission rewards need no preflight.
     *
     * @param book   command book that owns configuration and localized messages
     * @param player player who would receive the reward
     * @return {@code null} when the reward can be delivered, otherwise a localized error text
     * @throws NullPointerException if {@code book} or {@code player} is {@code null}
     */
    public String preflight(CommandBook book, IsoPlayer player) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(player, "Player cannot be null");
        if (kitId == null) {
            return null;
        }
        Kit kit = KitCommands.lookupRewardKit(book, kitId);
        if (kit == null) {
            return book.text("kit-not-found", kitId);
        }
        return KitCommands.preflight(book, kit, player);
    }

    /**
     * Delivers the reward without creating or releasing any kit claim.
     *
     * @param book   command book that owns configuration and localized messages
     * @param player player who receives the reward
     * @return confirmed delivery result
     * @throws NullPointerException if {@code book} or {@code player} is {@code null}
     */
    public Result deliver(CommandBook book, IsoPlayer player) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(player, "Player cannot be null");
        if (kitId != null) {
            Kit kit = KitCommands.lookupRewardKit(book, kitId);
            if (kit == null) {
                LOGGER.warn("Reward kit '{}' is not configured", kitId);
                return Result.NONE;
            }
            return KitCommands.addItems(kit, player, player.getUsername()).result();
        }
        return deliverPermission(player);
    }

    private Result deliverPermission(IsoPlayer player) {
        String account = player.getUsername();
        Instant expiration = durationSeconds == 0 ? null : Instant.now().plusSeconds(durationSeconds);
        boolean longerGrant;
        try {
            longerGrant = hasLongerGrant(account, expiration);
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to read existing reward permissions for '{}'", account, ex);
            return Result.NONE;
        }
        if (longerGrant) {
            return Result.SUCCESS;
        }
        try {
            boolean granted = expiration == null
                    ? PermissionsManager.grantPermissionToPlayer(account, permission)
                    : PermissionsManager.grantPermissionToPlayer(account, permission, expiration);
            return granted ? Result.SUCCESS : Result.NONE;
        } catch (RuntimeException ex) {
            LOGGER.warn("Failed to grant reward permission '{}' to '{}'", permission, account, ex);
            return Result.UNCERTAIN;
        }
    }

    private boolean hasLongerGrant(String account, Instant expiration) {
        return hasLongerGrant(PermissionsManager.getPlayerPermissionEntries(account), permission, expiration);
    }

    /**
     * Checks whether an existing grant already lasts at least as long as the requested expiry.
     *
     * @param entries    active permission entries of the player
     * @param permission normalized permission node to inspect
     * @param expiration requested expiry, or {@code null} for a permanent grant
     * @return {@code true} when granting would shorten an existing permanent or longer grant
     * @throws NullPointerException if {@code entries} or {@code permission} is {@code null}
     */
    static boolean hasLongerGrant(Collection<PlayerPermission> entries, String permission, Instant expiration) {
        Objects.requireNonNull(entries, "Permission entries cannot be null");
        Objects.requireNonNull(permission, "Permission cannot be null");
        for (PlayerPermission entry : entries) {
            if (entry.isNegated() || !permission.equals(entry.node())) {
                continue;
            }
            if (entry.expiration() == null) {
                return true;
            }
            if (expiration != null && entry.expiration().isAfter(expiration)) {
                return true;
            }
        }
        return false;
    }

    private static String readText(CommentedConfigurationNode node, String field) {
        Object raw = node.raw();
        if (raw == null) {
            return "";
        }
        if (!(raw instanceof String text)) {
            throw new IllegalArgumentException("Reward " + field + " must be a string");
        }
        String value = text.strip();
        if (value.isEmpty()) {
            return "";
        }
        if (containsWhitespace(value)) {
            throw new IllegalArgumentException("Reward " + field + " cannot contain whitespace");
        }
        return value;
    }

    private static int readDuration(CommentedConfigurationNode node) {
        Object raw = node.raw();
        if (raw == null) {
            return 0;
        }
        if (!(raw instanceof Number number)) {
            throw new IllegalArgumentException("Reward duration-seconds must be a non-negative integer");
        }
        double value = number.doubleValue();
        long integral = number.longValue();
        if (Double.isNaN(value) || Double.isInfinite(value) || value != (double) integral
                || integral < 0 || integral > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Reward duration-seconds must be a non-negative integer");
        }
        return (int) integral;
    }

    private static boolean containsWhitespace(String value) {
        for (int index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the configured kit identifier for a kit reward.
     *
     * @return canonical kit identifier, or {@code null} for a permission reward
     */
    String kitId() {
        return kitId;
    }

    /**
     * Returns the configured permission node for a permission reward.
     *
     * @return normalized permission node, or {@code null} for a kit reward
     */
    String permission() {
        return permission;
    }

    /**
     * Returns the requested permission duration.
     *
     * @return duration in seconds, or {@code 0} for a permanent grant
     */
    int durationSeconds() {
        return durationSeconds;
    }

    /**
     * Confirmed outcome of a reward delivery attempt.
     */
    public enum Result {
        /** The whole reward was delivered. */
        SUCCESS,
        /** No part of the reward was confirmed as delivered. */
        NONE,
        /** Delivery was partial or its outcome could not be confirmed. */
        UNCERTAIN
    }
}
