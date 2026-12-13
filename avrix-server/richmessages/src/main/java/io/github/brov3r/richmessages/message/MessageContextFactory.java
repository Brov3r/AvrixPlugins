package io.github.brov3r.richmessages.message;

import com.avrix.api.utils.PlayerLookupUtils;
import io.github.brov3r.richmessages.config.GeneralSettings;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.Role;
import zombie.inventory.types.HandWeapon;
import zombie.network.ServerOptions;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;

/**
 * Builds placeholder contexts for chat messages from the configured general settings.
 * <p>
 * Construction performs no game-state access; values such as the online count and server
 * name are read only when a context is requested.
 */
final class MessageContextFactory {
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final GeneralSettings general;
    private final String distanceFormat;

    /**
     * Creates a context factory for the supplied general settings.
     *
     * @param general general settings used for names, colors, and distance formatting
     */
    MessageContextFactory(GeneralSettings general) {
        this.general = general;
        this.distanceFormat = general.distanceFormat();
    }

    /**
     * Builds the context for a player who has just connected.
     *
     * @param player connected player
     * @return context populated with the player, server, and date-time placeholders
     */
    Map<String, String> joinContext(IsoPlayer player) {
        return baseContext(playerName(player), onlineCount(), player);
    }

    /**
     * Builds the context for a player who is leaving, using the post-leave online count.
     *
     * @param player disconnecting player
     * @return context populated with the player, server, and date-time placeholders
     */
    Map<String, String> leaveContext(IsoPlayer player) {
        return baseContext(playerName(player), Math.max(0, onlineCount() - 1), player);
    }

    /**
     * Builds the context for a server advertisement.
     *
     * @return context without a subject player
     */
    Map<String, String> advertisementContext() {
        return baseContext("", onlineCount(), null);
    }

    /**
     * Builds the context for a death or kill message.
     *
     * @param victim victim player
     * @param killer resolved killer context, or {@code null}
     * @param cause  resolved death cause
     * @param hit    matching PvP hit snapshot, or {@code null} when the estimates must be used
     * @return context populated with victim, attacker, weapon, distance, and cause placeholders
     */
    Map<String, String> deathContext(
            IsoPlayer victim,
            IsoGameCharacter killer,
            String cause,
            DamageTracker.Context<IsoGameCharacter> hit
    ) {
        Map<String, String> context = baseContext(playerName(victim), onlineCount(), victim);
        context.put("VICTIM", playerName(victim));
        context.put("ATTACKER", attackerName(killer));
        context.put("KILLER", attackerName(killer));
        if (DeathClassifier.PVP.equals(cause)) {
            if (hit != null) {
                context.put("WEAPON", hit.weapon());
                context.put("DISTANCE", formatDistance(hit.distance()));
            } else {
                context.put("WEAPON", weaponName(killer));
                context.put("DISTANCE", distance(victim, killer));
            }
        } else {
            context.put("WEAPON", "");
            context.put("DISTANCE", "");
        }
        context.put("CAUSE", cause);
        putPlayerDetails(context, "VICTIM", victim);
        putPlayerDetails(context, "ATTACKER", killer instanceof IsoPlayer attacker ? attacker : null);
        return context;
    }

    /**
     * Copies a death context and adds the kill subject's player placeholders.
     *
     * @param context source context
     * @param subject player to expose as the subject, or {@code null}
     * @return independent context copy with the subject placeholders applied
     */
    Map<String, String> copyForSubject(Map<String, String> context, IsoPlayer subject) {
        Map<String, String> copy = new HashMap<>(context);
        putSubject(copy, subject);
        return copy;
    }

    /**
     * Resolves the display name of a weapon observed in a hit event.
     *
     * @param weapon weapon used for the hit, or {@code null} for an unarmed hit
     * @return display name, full type fallback, or the configured bare-hands label
     */
    String weaponDisplayName(HandWeapon weapon) {
        if (weapon == null) {
            return general.bareHands();
        }

        String displayName = weapon.getDisplayName();
        if (displayName == null || displayName.isBlank()) {
            displayName = weapon.getFullType();
        }
        return displayName == null || displayName.isBlank() ? general.bareHands() : displayName;
    }

    private Map<String, String> baseContext(String playerName, int online, IsoPlayer subject) {
        Map<String, String> context = new HashMap<>();
        context.put("PLAYER", playerName);
        context.put("SERVERNAME", serverName());
        context.put("ONLINE", Integer.toString(online));
        context.put("MAXPLAYERS", Integer.toString(ServerOptions.getInstance().getMaxPlayers()));
        context.put("DATE", LocalDate.now().format(DATE_FORMAT));
        context.put("TIME", LocalTime.now().format(TIME_FORMAT));
        putSubject(context, subject);
        return context;
    }

    private void putSubject(Map<String, String> context, IsoPlayer player) {
        putPlayerDetails(context, "", player);
    }

    private void putPlayerDetails(Map<String, String> context, String prefix, IsoPlayer player) {
        if (player == null) {
            PlayerPlaceholders.putUnknown(context, prefix);
            return;
        }

        Role role = player.getRole();
        OptionalInt lastPing = PlayerLookupUtils.getConnection(player)
                .map(connection -> OptionalInt.of(connection.getLastPing()))
                .orElseGet(OptionalInt::empty);
        PlayerPlaceholders.put(
                context,
                prefix,
                role == null ? null : role.getName(),
                PlayerPlaceholders.connectionPing(lastPing),
                PlayerPlaceholders.steamId(PlayerLookupUtils.getSteamId(player))
        );
    }

    private String serverName() {
        String name = ServerOptions.getInstance().getOption("PublicName");
        return name == null || name.isBlank() ? "Server" : name;
    }

    private String attackerName(IsoGameCharacter killer) {
        if (killer instanceof IsoPlayer player) {
            return playerName(player);
        }
        if (killer instanceof IsoZombie) {
            return general.zombieAttacker();
        }
        if (killer == null) {
            return general.environmentAttacker();
        }
        return general.unknownAttacker();
    }

    private String weaponName(IsoGameCharacter killer) {
        if (!(killer instanceof IsoPlayer player)) {
            return "";
        }

        HandWeapon weapon = player.getUseHandWeapon();
        if (weapon == null && player.getPrimaryHandItem() instanceof HandWeapon primary) {
            weapon = primary;
        }
        return weaponDisplayName(weapon);
    }

    private String distance(IsoPlayer victim, IsoGameCharacter killer) {
        if (killer == null) {
            return "";
        }
        return formatDistance(victim.DistTo(killer));
    }

    private String formatDistance(float tiles) {
        return String.format(Locale.ROOT, distanceFormat, tiles);
    }

    private String playerName(IsoPlayer player) {
        String displayName = player.getDisplayName();
        if (displayName != null && !displayName.isBlank()) {
            return displayName;
        }
        String username = player.getUsername();
        return username == null ? "" : username;
    }

    private int onlineCount() {
        return PlayerLookupUtils.getOnlinePlayerCount();
    }
}
