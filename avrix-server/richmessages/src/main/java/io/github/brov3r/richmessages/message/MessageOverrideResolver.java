package io.github.brov3r.richmessages.message;

import io.github.brov3r.richmessages.config.DeathOverride;
import io.github.brov3r.richmessages.config.DeathSettings;
import io.github.brov3r.richmessages.config.MessageOverride;
import io.github.brov3r.richmessages.config.MessageTemplate;

import java.util.List;

/**
 * Selects role- and player-specific message variants.
 */
final class MessageOverrideResolver {

    private MessageOverrideResolver() {
        throw new UnsupportedOperationException("Static utility class cannot be instantiated");
    }

    /**
     * Resolves variants for a section. Player matches take precedence over role matches.
     *
     * @param overrides configured overrides, in declaration order
     * @param defaults  section variants used when nothing matches
     * @param identity  identity to match, or {@code null}
     * @return selected variants
     */
    static List<MessageTemplate> resolve(
            List<MessageOverride> overrides,
            List<MessageTemplate> defaults,
            PlayerIdentity identity
    ) {
        if (identity == null || overrides == null || overrides.isEmpty()) {
            return defaults;
        }

        for (MessageOverride override : overrides) {
            if (!override.players().isEmpty() && matchesPlayers(override.players(), identity)
                    && !override.messages().isEmpty()) {
                return override.messages();
            }
        }
        for (MessageOverride override : overrides) {
            if (!override.roles().isEmpty() && matchesRole(override.roles(), identity)
                    && !override.messages().isEmpty()) {
                return override.messages();
            }
        }
        return defaults;
    }

    /**
     * Resolves death variants for one cause. Player matches take precedence over role matches.
     *
     * @param settings configured death sections
     * @param cause    resolved cause name
     * @param victim   victim identity, or {@code null}
     * @return selected variants; a matching override's own fallback is used before the section fallback
     */
    static List<MessageTemplate> resolveDeath(
            DeathSettings settings,
            String cause,
            PlayerIdentity victim
    ) {
        if (victim != null && settings.overrides() != null) {
            for (DeathOverride override : settings.overrides()) {
                if (!override.players().isEmpty() && matchesPlayers(override.players(), victim)) {
                    List<MessageTemplate> messages = overrideMessages(override, cause);
                    if (!messages.isEmpty()) {
                        return messages;
                    }
                }
            }
            for (DeathOverride override : settings.overrides()) {
                if (!override.roles().isEmpty() && matchesRole(override.roles(), victim)) {
                    List<MessageTemplate> messages = overrideMessages(override, cause);
                    if (!messages.isEmpty()) {
                        return messages;
                    }
                }
            }
        }

        List<MessageTemplate> messages = messagesFor(settings, cause);
        return messages.isEmpty() ? settings.fallback() : messages;
    }

    private static List<MessageTemplate> messagesFor(DeathSettings settings, String cause) {
        return switch (cause) {
            case "pvp" -> settings.pvp();
            case "zombie" -> settings.zombie();
            case "fire" -> withEnvironmentFallback(settings.fire(), settings.environment());
            case "fall" -> withEnvironmentFallback(settings.fall(), settings.environment());
            case "environment" -> settings.environment();
            default -> settings.fallback();
        };
    }

    private static List<MessageTemplate> overrideMessages(DeathOverride override, String cause) {
        List<MessageTemplate> messages = messagesFor(override, cause);
        return messages.isEmpty() ? override.fallback() : messages;
    }

    private static List<MessageTemplate> messagesFor(DeathOverride override, String cause) {
        return switch (cause) {
            case "pvp" -> override.pvp();
            case "zombie" -> override.zombie();
            case "fire" -> withEnvironmentFallback(override.fire(), override.environment());
            case "fall" -> withEnvironmentFallback(override.fall(), override.environment());
            case "environment" -> override.environment();
            default -> override.fallback();
        };
    }

    private static List<MessageTemplate> withEnvironmentFallback(
            List<MessageTemplate> specific,
            List<MessageTemplate> environment
    ) {
        return specific.isEmpty() ? environment : specific;
    }

    private static boolean matchesPlayers(List<String> players, PlayerIdentity identity) {
        String steamId = identity.steamId() == 0L ? null : Long.toString(identity.steamId());
        for (String player : players) {
            if (player == null || player.isBlank()) {
                continue;
            }
            String candidate = player.trim();
            if (candidate.equalsIgnoreCase(identity.username())) {
                return true;
            }
            if (steamId != null && candidate.equals(steamId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesRole(List<String> roles, PlayerIdentity identity) {
        if (identity.roleName() == null || identity.roleName().isBlank()) {
            return false;
        }
        for (String role : roles) {
            if (role != null && role.trim().equalsIgnoreCase(identity.roleName())) {
                return true;
            }
        }
        return false;
    }
}
