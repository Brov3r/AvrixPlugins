package com.avrix.api.utils;

import java.io.IOException;
import java.io.InputStream;
import java.io.Serial;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.BooleanSupplier;

final class TemporarySanctionStore {

    private TemporarySanctionStore() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    static Map<Key, Entry> read(Path file) throws IOException {
        Properties properties = new UniqueProperties();
        try (InputStream input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (NoSuchFileException ex) {
            return new LinkedHashMap<>();
        } catch (IllegalArgumentException ex) {
            throw new IOException("Malformed temporary moderation properties", ex);
        }

        if (!"1".equals(required(properties, "version"))) {
            throw new IOException("Unsupported temporary moderation state");
        }
        String count = required(properties, "count");
        int size;
        try {
            size = Integer.parseInt(count);
        } catch (NumberFormatException ex) {
            throw new IOException("Invalid temporary moderation count", ex);
        }
        if (size < 0 || !Integer.toString(size).equals(count) || properties.size() != 2 + 4L * size) {
            throw new IOException("Temporary moderation count does not match the stored fields");
        }
        Map<Key, Entry> entries = new LinkedHashMap<>();
        for (int index = 0; index < size; index++) {
            String prefix = index + ".";
            Kind kind;
            Instant expiresAt;
            String expiration = required(properties, prefix + "expires");
            try {
                kind = Kind.valueOf(required(properties, prefix + "kind"));
                expiresAt = Instant.parse(expiration);
            } catch (IllegalArgumentException | DateTimeParseException ex) {
                throw new IOException("Invalid temporary moderation kind or deadline at index " + index, ex);
            }
            String target = required(properties, prefix + "target");
            String reason = required(properties, prefix + "reason");
            if (!target.equals(canonicalTarget(kind, target)) || !expiration.equals(expiresAt.toString())) {
                throw new IOException("Noncanonical temporary moderation target or deadline at index " + index);
            }
            Key key = new Key(kind, target);
            if (entries.putIfAbsent(key, new Entry(expiresAt, reason)) != null) {
                throw new IOException("Duplicate temporary moderation sanction at index " + index);
            }
        }
        return entries;
    }

    private static String required(Properties properties, String field) throws IOException {
        String value = properties.getProperty(field);
        if (value == null) {
            throw new IOException("Missing temporary moderation field: " + field);
        }
        return value;
    }

    static String canonicalTarget(Kind kind, String target) {
        if (target == null || target.isBlank()) {
            return null;
        }
        return switch (kind) {
            case STEAM -> ModerationActionUtils.canonicalSteamId(target);
            case IP -> ModerationActionUtils.canonicalIp(target);
            case USER, MUTE -> ModerationActionUtils.accountKey(target.strip());
        };
    }

    static void write(Path file, Map<Key, Entry> entries) throws IOException {
        write(file, entries, () -> true);
    }

    static boolean write(Path file, Map<Key, Entry> entries, BooleanSupplier readyToReplace) throws IOException {
        Properties properties = new Properties();
        properties.setProperty("version", "1");
        properties.setProperty("count", Integer.toString(entries.size()));
        int index = 0;
        for (Map.Entry<Key, Entry> record : entries.entrySet()) {
            String prefix = index++ + ".";
            Key key = record.getKey();
            if (!key.target().equals(canonicalTarget(key.kind(), key.target()))) {
                throw new IOException("Cannot store a noncanonical temporary moderation target");
            }
            properties.setProperty(prefix + "kind", key.kind().name());
            properties.setProperty(prefix + "target", key.target());
            properties.setProperty(prefix + "expires", record.getValue().expiresAt().toString());
            properties.setProperty(prefix + "reason", record.getValue().reason());
        }

        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "moderation-", ".tmp");
        try {
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                properties.store(Channels.newOutputStream(channel), "Avrix temporary moderation state");
                channel.force(true);
            }
            if (!readyToReplace.getAsBoolean()) {
                Files.delete(temporary);
                return false;
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                // A failed replacement must leave the last committed state intact.
                throw new IOException("Atomic replacement is required for temporary moderation state", ex);
            }
        } catch (IOException | RuntimeException ex) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException | RuntimeException cleanupFailure) {
                ex.addSuppressed(cleanupFailure);
            }
            throw ex;
        }
        return true;
    }

    private static final class UniqueProperties extends Properties {
        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * Records a property once and rejects duplicate fields when loading a state file.
         *
         * @param key property name
         * @param value property value
         * @return the previous value, which is always {@code null}
         * @throws IllegalArgumentException if the field is already present
         */
        @Override
        public synchronized Object put(Object key, Object value) {
            if (containsKey(key)) {
                throw new IllegalArgumentException("Duplicate temporary moderation field");
            }
            return super.put(key, value);
        }
    }

    enum Kind {
        /**
         * A ban keyed by account username.
         */
        USER,
        /**
         * A ban keyed by Steam account ID.
         */
        STEAM,
        /**
         * A ban keyed by IP address.
         */
        IP,
        /**
         * A chat mute keyed by account username.
         */
        MUTE
    }

    record Key(Kind kind, String target) {
    }

    record Entry(Instant expiresAt, String reason) {
        boolean isActive(Instant now) {
            return now.isBefore(expiresAt);
        }
    }
}
