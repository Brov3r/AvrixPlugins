package io.github.brov3r.survivex.player;

import com.avrix.api.utils.PlayerLookupUtils;
import zombie.characters.IsoPlayer;

import java.util.Optional;

/**
 * Account-name keys and online-player resolution shared by SurviveX.
 */
public final class Accounts {

    /**
     * Prevents instantiation of the utility class.
     *
     * @throws UnsupportedOperationException always
     */
    private Accounts() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Builds a case-insensitive account key that folds only ASCII letters.
     * <p>
     * Vanilla server storage compares account names with SQLite {@code LOWER}, which folds only
     * {@code A-Z}. Non-ASCII letters therefore keep their case: {@code "Élodie"} and
     * {@code "élodie"} produce different keys.
     *
     * @param username account name from a command or a game player
     * @return trimmed key with ASCII {@code A-Z} converted to lower case, or {@code null} when
     *         the name is {@code null} or blank
     */
    public static String key(final String username) {
        if (username == null) {
            return null;
        }
        String name = username.strip();
        if (name.isEmpty()) {
            return null;
        }
        StringBuilder key = new StringBuilder(name.length());
        for (int index = 0; index < name.length(); index++) {
            char current = name.charAt(index);
            key.append(current >= 'A' && current <= 'Z' ? (char) (current + ('a' - 'A')) : current);
        }
        return key.toString();
    }

    /**
     * Finds the online player whose account name matches the requested name.
     * <p>
     * The vanilla lookup falls back to Java {@code equalsIgnoreCase}, which also folds non-ASCII
     * letters. The returned player must additionally have the same ASCII-folded account key, so
     * {@code "Élodie"} never resolves to {@code "élodie"}.
     *
     * @param username requested account name
     * @return the matching online player, or empty when the name is blank or no account matches
     */
    public static Optional<IsoPlayer> online(final String username) {
        if (key(username) == null) {
            return Optional.empty();
        }
        return PlayerLookupUtils.getPlayerByUsername(username)
                .filter(player -> player != null && matches(username, player.getUsername()));
    }

    /**
     * Checks whether two names identify the same account key.
     *
     * @param requested requested account name
     * @param actual    account name of a candidate player
     * @return {@code true} when both names are valid and their ASCII-folded keys are equal
     */
    static boolean matches(final String requested, final String actual) {
        String requestedKey = key(requested);
        return requestedKey != null && requestedKey.equals(key(actual));
    }
}
