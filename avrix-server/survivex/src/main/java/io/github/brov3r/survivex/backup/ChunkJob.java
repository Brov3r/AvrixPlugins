package io.github.brov3r.survivex.backup;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Persisted description of one chunk reset or restore job.
 * <p>
 * The marker file stores exactly this record, so a job can be recovered after a restart without
 * depending on in-memory state. A restore job always references a backup identifier; a reset job
 * has no backup source.
 *
 * @param id       unique job identifier
 * @param restore  {@code true} when chunks are restored from a backup, {@code false} when they are reset
 * @param backupId backup identifier for a restore job, or an empty string for a reset job
 * @param points   chunk coordinates covered by the job, never empty
 */
record ChunkJob(UUID id, boolean restore, String backupId, List<ChunkPoint> points) {

    private static final int FORMAT_VERSION = 1;

    /**
     * Validates and defensively copies the job description.
     *
     * @throws NullPointerException     if the identifier, backup identifier or point list is null
     * @throws IllegalArgumentException if the job has no points or a restore job has no backup identifier
     */
    ChunkJob {
        Objects.requireNonNull(id, "Job id cannot be null");
        Objects.requireNonNull(backupId, "Backup id cannot be null");
        points = List.copyOf(points);
        if (points.isEmpty()) {
            throw new IllegalArgumentException("A chunk job needs at least one point");
        }
        for (ChunkPoint point : points) {
            if (point.x() < 0 || point.y() < 0) {
                throw new IllegalArgumentException("Chunk coordinates cannot be negative");
            }
        }
        backupId = backupId.strip();
        if (restore && backupId.isEmpty()) {
            throw new IllegalArgumentException("A restore job needs a backup id");
        }
        if (!restore) {
            backupId = "";
        }
    }

    /**
     * Computes the inclusive bounds of every chunk in the job.
     *
     * @return rectangle that contains all job points
     */
    ChunkArea area() {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (ChunkPoint point : points) {
            minX = Math.min(minX, point.x());
            minY = Math.min(minY, point.y());
            maxX = Math.max(maxX, point.x());
            maxY = Math.max(maxY, point.y());
        }
        return new ChunkArea(minX, minY, maxX, maxY);
    }

    /**
     * Serializes the job into the pending marker format.
     *
     * @return versioned key-value text with one field per line
     */
    String encode() {
        StringBuilder pointText = new StringBuilder();
        for (ChunkPoint point : points) {
            if (!pointText.isEmpty()) {
                pointText.append(';');
            }
            pointText.append(point.x()).append(',').append(point.y());
        }
        return "version=" + FORMAT_VERSION + '\n'
                + "id=" + id + '\n'
                + "type=" + (restore ? "restore" : "reset") + '\n'
                + "backup=" + backupId + '\n'
                + "points=" + pointText + '\n';
    }

    /**
     * Parses a job from the pending marker text.
     *
     * @param text marker content
     * @return parsed job
     * @throws NullPointerException if {@code text} is null
     * @throws IOException          if the text is malformed or describes an invalid job
     */
    static ChunkJob decode(String text) throws IOException {
        Objects.requireNonNull(text, "Job text cannot be null");
        Map<String, String> values = new HashMap<>();
        for (String line : text.split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            int separator = line.indexOf('=');
            if (separator <= 0) {
                throw new IOException("Malformed chunk job line: " + line);
            }
            values.put(line.substring(0, separator), line.substring(separator + 1));
        }

        String version = require(values, "version");
        if (!Integer.toString(FORMAT_VERSION).equals(version)) {
            throw new IOException("Unsupported chunk job format version: " + version);
        }
        String type = require(values, "type");
        if (!"restore".equals(type) && !"reset".equals(type)) {
            throw new IOException("Unknown chunk job type: " + type);
        }
        try {
            UUID id = UUID.fromString(require(values, "id"));
            String backupId = require(values, "backup");
            List<ChunkPoint> points = parsePoints(require(values, "points"));
            return new ChunkJob(id, "restore".equals(type), backupId, points);
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid chunk job content", ex);
        }
    }

    /**
     * Parses the semicolon-separated list of chunk points.
     *
     * @param text encoded points
     * @return immutable point list
     * @throws IOException if a point is malformed
     */
    private static List<ChunkPoint> parsePoints(String text) throws IOException {
        List<ChunkPoint> points = new ArrayList<>();
        for (String entry : text.split(";")) {
            String value = entry.strip();
            if (value.isEmpty()) {
                continue;
            }
            String[] coordinates = value.split(",", -1);
            if (coordinates.length != 2) {
                throw new IOException("Malformed chunk point: " + value);
            }
            try {
                points.add(new ChunkPoint(Integer.parseInt(coordinates[0].strip()),
                        Integer.parseInt(coordinates[1].strip())));
            } catch (NumberFormatException ex) {
                throw new IOException("Malformed chunk point: " + value, ex);
            }
        }
        return List.copyOf(points);
    }

    /**
     * Reads a required field from the decoded marker values.
     *
     * @param values decoded key-value pairs
     * @param key    required key
     * @return non-null field text
     * @throws IOException if the field is absent
     */
    private static String require(Map<String, String> values, String key) throws IOException {
        String value = values.get(key);
        if (value == null) {
            throw new IOException("Missing chunk job field: " + key);
        }
        return value;
    }
}
