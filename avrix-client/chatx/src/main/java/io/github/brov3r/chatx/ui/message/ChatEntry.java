package io.github.brov3r.chatx.ui.message;

import com.lixui.graphics.Color;
import io.github.brov3r.chatx.i18n.ChatLocale;

import java.util.Locale;
import java.util.Objects;

/**
 * Immutable description of one chat line shown by the ChatX interface.
 *
 * @param role   author role that selects the leading icon and accent color
 * @param time   display time of the message
 * @param level  chat level such as {@code ALL}, {@code Say} or {@code Admin}
 * @param prefix optional text placed before the author
 * @param suffix optional text placed after the author
 * @param author    display name of the author
 * @param text      message body
 * @param recipient optional private-message recipient shown next to the level
 */
public record ChatEntry(Role role, String time, Level level, String prefix, String suffix,
                        String author, String text, String recipient) {

    /**
     * Creates a normalized message with non-null text fields.
     *
     * @param role      author role
     * @param time      display time
     * @param level     chat level
     * @param prefix    optional prefix
     * @param suffix    optional suffix
     * @param author    author name
     * @param text      message body
     * @param recipient optional private-message recipient
     */
    public ChatEntry {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(time, "time");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(author, "author");
        Objects.requireNonNull(text, "text");
        prefix = prefix == null ? "" : prefix;
        suffix = suffix == null ? "" : suffix;
        recipient = recipient == null ? "" : recipient;
    }

    /**
     * Creates a message without a private recipient.
     *
     * @param role   author role
     * @param time   display time
     * @param level  chat level
     * @param prefix optional prefix
     * @param suffix optional suffix
     * @param author author name
     * @param text   message body
     */
    public ChatEntry(Role role, String time, Level level, String prefix, String suffix,
                     String author, String text) {
        this(role, time, level, prefix, suffix, author, text, "");
    }

    /**
     * Author roles that change the leading icon and accent color.
     */
    public enum Role {
        /** Regular player message. */
        PLAYER("user.svg", Color.hex("#7EA6F5")),
        /** Administrator message. */
        ADMIN("crown.svg", Color.hex("#E7B75F")),
        /** Server message. */
        SERVER("earth.svg", Color.hex("#86C46A")),
        /** Radio message. */
        RADIO("audio-waves.svg", Color.hex("#9AA3AD"));

        private final String iconName;
        private final Color color;

        Role(String iconName, Color color) {
            this.iconName = iconName;
            this.color = color;
        }

        /**
         * Returns the bundled icon shown before the message.
         *
         * @return icon resource name
         */
        public String iconName() {
            return iconName;
        }

        /**
         * Returns the role accent color.
         *
         * @return accent color
         */
        public Color color() {
            return color;
        }
    }

    /**
     * Chat levels available in the composer and rendered next to the timestamp.
     */
    public enum Level {
        /** General chat room. */
        ALL(Color.hex("#86C46A")),
        /** Local say chat. */
        SAY(Color.hex("#7EA6F5")),
        /** Admin chat. */
        ADMIN(Color.hex("#E7B75F")),
        /** Safehouse chat. */
        SAFEHOUSE(Color.hex("#C39BF2")),
        /** Faction chat. */
        FACTION(Color.hex("#E39A5B")),
        /** Private whisper chat. */
        WHISPER(Color.hex("#9AA3AD")),
        /** Shout chat. */
        YELL(Color.hex("#F29B76"));

        private final Color color;

        Level(Color color) {
            this.color = color;
        }

        /**
         * Returns the localized label displayed in the composer and message prefix.
         *
         * @return display label
         */
        public String label() {
            return ChatLocale.tr("level." + name().toLowerCase(Locale.ROOT));
        }

        /**
         * Returns the accent color used for the level marker.
         *
         * @return level color
         */
        public Color color() {
            return color;
        }
    }
}
