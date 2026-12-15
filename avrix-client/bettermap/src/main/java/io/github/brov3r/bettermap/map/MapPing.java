package io.github.brov3r.bettermap.map;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A received group map ping and the wire format shared inside faction and safehouse chat.
 *
 * @param author username of the player who sent the ping
 * @param point ping location in world tile coordinates
 * @param expiresAt expiry timestamp from {@link System#nanoTime()}
 */
record MapPing(String author, MapScene.Point point, long expiresAt) {
    static final long LIFETIME_NANOS = 15_000_000_000L;
    static final int MAX_CACHED = 64;

    private static final Pattern ID_PATTERN = Pattern.compile("[0-9a-f]{8}");
    private static final Pattern PAYLOAD_PATTERN = Pattern.compile(
            "\\[BM1:([0-9a-f]{8})] Ping (0|[1-9][0-9]{0,9}),(0|[1-9][0-9]{0,9})");

    MapPing {
        Objects.requireNonNull(author, "author");
        Objects.requireNonNull(point, "point");
    }

    /**
     * Encodes a ping payload in the single format understood by BetterMap.
     *
     * @param id eight lowercase hexadecimal digits identifying the ping
     * @param x non-negative world tile X coordinate
     * @param y non-negative world tile Y coordinate
     * @return readable chat payload such as {@code [BM1:abcd1234] Ping 10600,9800}
     * @throws IllegalArgumentException when the id or coordinates are invalid
     */
    static String encode(String id, int x, int y) {
        if (!isValidId(id)) {
            throw new IllegalArgumentException("Ping id must be exactly 8 lowercase hex digits.");
        }
        if (x < 0 || y < 0) {
            throw new IllegalArgumentException("Ping coordinates must be non-negative.");
        }
        return "[BM1:" + id + "] Ping " + x + "," + y;
    }

    /**
     * Parses a chat message using the strict BetterMap ping payload format.
     *
     * @param text chat message text to parse
     * @return parsed ping data, or {@code null} when the text is not exactly one valid payload
     */
    static Parsed parse(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = PAYLOAD_PATTERN.matcher(text);
        if (!matcher.matches()) {
            return null;
        }
        int x = parseCoordinate(matcher.group(2));
        int y = parseCoordinate(matcher.group(3));
        if (x < 0 || y < 0) {
            return null;
        }
        return new Parsed(matcher.group(1), x, y);
    }

    /**
     * Reports whether the ping is still present at the supplied timestamp.
     *
     * @param now current monotonic timestamp from {@link System#nanoTime()}
     * @return {@code true} while the current time is before the expiry timestamp
     */
    boolean isActive(long now) {
        return now < expiresAt;
    }

    private static int parseCoordinate(String text) {
        long value = Long.parseLong(text);
        return value > Integer.MAX_VALUE ? -1 : (int) value;
    }

    private static boolean isValidId(String id) {
        return id != null && ID_PATTERN.matcher(id).matches();
    }

    /**
     * Data decoded from a ping payload.
     *
     * @param id eight lowercase hexadecimal digits identifying the ping
     * @param x non-negative world tile X coordinate
     * @param y non-negative world tile Y coordinate
     */
    record Parsed(String id, int x, int y) {
    }

    /**
     * Bounded duplicate-protection cache with a fixed ping lifetime.
     */
    static final class Cache {
        private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>();

        /**
         * Stores a unique {@code (author, id)} ping unless it is already cached.
         *
         * @param author username of the ping author
         * @param id eight lowercase hexadecimal digits identifying the ping
         * @param point ping location in world tile coordinates
         * @param now current monotonic timestamp from {@link System#nanoTime()}
         * @param faction whether the ping arrived in faction chat instead of safehouse chat
         * @return {@code true} when the ping was added to the cache
         */
        boolean add(String author, String id, MapScene.Point point, long now, boolean faction) {
            if (author == null || author.isBlank() || !isValidId(id) || point == null) {
                return false;
            }
            prune(now);
            Key key = new Key(author, id);
            if (entries.containsKey(key)) {
                return false;
            }
            while (entries.size() >= MAX_CACHED) {
                Iterator<Key> oldest = entries.keySet().iterator();
                if (!oldest.hasNext()) {
                    break;
                }
                oldest.next();
                oldest.remove();
            }
            entries.put(key, new Entry(new MapPing(author, point, now + LIFETIME_NANOS), faction));
            return true;
        }

        /**
         * Removes expired or disallowed entries and returns the remaining active pings.
         *
         * @param now current monotonic timestamp from {@link System#nanoTime()}
         * @param permitted predicate deciding whether an entry still belongs to an active group
         * @return immutable list of active pings in insertion order
         */
        List<MapPing> active(long now, Predicate<Entry> permitted) {
            List<MapPing> result = new ArrayList<>();
            Iterator<Map.Entry<Key, Entry>> iterator = entries.entrySet().iterator();
            while (iterator.hasNext()) {
                Entry entry = iterator.next().getValue();
                if (!entry.ping().isActive(now) || !permitted.test(entry)) {
                    iterator.remove();
                } else {
                    result.add(entry.ping());
                }
            }
            return List.copyOf(result);
        }

        /**
         * Removes all cached entries.
         */
        void clear() {
            entries.clear();
        }

        private void prune(long now) {
            Iterator<Map.Entry<Key, Entry>> iterator = entries.entrySet().iterator();
            while (iterator.hasNext()) {
                if (!iterator.next().getValue().ping().isActive(now)) {
                    iterator.remove();
                }
            }
        }

        /**
         * Cached ping entry with its source chat channel.
         *
         * @param ping cached ping data
         * @param faction whether the ping arrived in faction chat instead of safehouse chat
         */
        record Entry(MapPing ping, boolean faction) {
        }

        private record Key(String author, String id) {
        }
    }
}
