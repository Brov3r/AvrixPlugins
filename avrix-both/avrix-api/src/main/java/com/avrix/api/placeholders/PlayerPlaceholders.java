package com.avrix.api.placeholders;

import com.avrix.api.utils.FactionUtils;
import zombie.characters.BodyDamage.BodyDamage;
import zombie.characters.Faction;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;

import java.util.Map;
import java.util.function.Function;

/**
 * Builtin placeholders that expose values of the player bound to a {@link PlaceholderContext}.
 * <p>
 * Every resolver returns {@code null} when the placeholder cannot be resolved, so the
 * template keeps the original token. Values are read lazily on each render and directly
 * from the game objects; no data is cached or queried from storage.
 */
final class PlayerPlaceholders {

    private PlayerPlaceholders() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Adds the player placeholders to a builtin resolver map.
     *
     * @param builtins mutable map that receives the resolvers under their placeholder names
     */
    static void addTo(Map<String, Function<PlaceholderContext, String>> builtins) {
        builtins.put("player_name", player(IsoPlayer::getUsername));
        builtins.put("player_display_name", player(IsoPlayer::getDisplayName));
        builtins.put("player_online_id", player(character -> {
            short onlineId = character.getOnlineID();
            return onlineId < 0 ? null : Short.toString(onlineId);
        }));
        builtins.put("player_role", player(character -> {
            Role role = character.getRole();
            return role == null ? null : role.getName();
        }));
        builtins.put("player_faction", player(character -> {
            Faction faction = FactionUtils.getForPlayer(character);
            return faction == null ? "" : faction.getName();
        }));
        builtins.put("player_x", player(character -> coordinate(character.getX())));
        builtins.put("player_y", player(character -> coordinate(character.getY())));
        builtins.put("player_z", player(character -> coordinate(character.getZ())));
        builtins.put("player_zombie_kills", player(character -> Integer.toString(character.getZombieKills())));
        builtins.put("player_hours_survived", player(character -> {
            double hours = character.getHoursSurvived();
            return Double.isFinite(hours) ? Long.toString((long) Math.floor(hours)) : null;
        }));
        builtins.put("player_health", player(character -> {
            BodyDamage bodyDamage = character.getBodyDamage();
            if (bodyDamage == null) {
                return null;
            }
            float health = bodyDamage.getOverallBodyHealth();
            return Float.isFinite(health) ? Integer.toString(Math.round(health)) : null;
        }));
        builtins.put("player_dead", player(character -> Boolean.toString(character.isDead())));
    }

    private static Function<PlaceholderContext, String> player(Function<IsoPlayer, String> reader) {
        return context -> {
            IsoPlayer player = context.player();
            return player == null ? null : reader.apply(player);
        };
    }

    private static String coordinate(float value) {
        return Float.isFinite(value) ? Integer.toString((int) Math.floor(value)) : null;
    }
}
