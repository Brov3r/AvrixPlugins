package io.github.brov3r.citizens.npc;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Mutable spatial index of citizens keyed by unique identifier and case-insensitive name.
 * <p>
 * Citizens are partitioned into hashed 8x8 world buckets by floored x and y coordinates;
 * the z coordinate is ignored by spatial queries.
 */
public final class CitizenIndex {

    private static final int BUCKET_SIZE = 8;
    private static final long MAX_BUCKET_CELLS = 4096L;

    private final Map<UUID, Citizen> citizensById = new HashMap<>();
    private final Map<String, UUID> idsByName = new HashMap<>();
    private final Map<Long, Set<Citizen>> buckets = new HashMap<>();

    /**
     * Creates an empty citizen index.
     */
    public CitizenIndex() {
    }

    /**
     * Adds a citizen or replaces the profile and position of an existing citizen with the same identifier.
     * <p>
     * A name already used by another citizen, compared case-insensitively with {@link Locale#ROOT},
     * is rejected before any index is changed.
     *
     * @param citizen citizen to store in the index
     * @throws NullPointerException if citizen is null
     * @throws IllegalArgumentException if another citizen already uses the same name ignoring case
     */
    public void put(Citizen citizen) {
        Objects.requireNonNull(citizen, "citizen");
        String normalizedName = normalizeName(citizen.name());
        UUID nameOwner = idsByName.get(normalizedName);
        if (nameOwner != null && !nameOwner.equals(citizen.id())) {
            throw new IllegalArgumentException("Citizen name is already used: " + citizen.name());
        }

        Citizen previous = citizensById.get(citizen.id());
        long newBucketKey = bucketKeyFor(citizen);
        if (previous == null) {
            addToBucket(newBucketKey, citizen);
        } else {
            String previousName = normalizeName(previous.name());
            if (!previousName.equals(normalizedName)) {
                idsByName.remove(previousName);
            }
            long previousBucketKey = bucketKeyFor(previous);
            if (previousBucketKey == newBucketKey) {
                replaceInBucket(newBucketKey, previous, citizen);
            } else {
                removeFromBucket(previousBucketKey, previous);
                addToBucket(newBucketKey, citizen);
            }
        }

        citizensById.put(citizen.id(), citizen);
        idsByName.put(normalizedName, citizen.id());
    }

    /**
     * Removes the citizen with the given identifier from all indexes.
     *
     * @param id identifier of the citizen to remove, may be null
     * @return the removed citizen, or null if no citizen has this identifier
     */
    public Citizen remove(UUID id) {
        if (id == null) {
            return null;
        }
        Citizen removed = citizensById.remove(id);
        if (removed == null) {
            return null;
        }
        idsByName.remove(normalizeName(removed.name()));
        removeFromBucket(bucketKeyFor(removed), removed);
        return removed;
    }

    /**
     * Finds a citizen by identifier.
     *
     * @param id identifier of the citizen to find, may be null
     * @return the matching citizen, or null if absent or id is null
     */
    public Citizen get(UUID id) {
        if (id == null) {
            return null;
        }
        return citizensById.get(id);
    }

    /**
     * Finds a citizen by display name ignoring case with {@link Locale#ROOT}.
     *
     * @param name display name to look up, may be null
     * @return the matching citizen, or null if absent or name is null
     */
    public Citizen named(String name) {
        if (name == null) {
            return null;
        }
        UUID id = idsByName.get(normalizeName(name));
        return id == null ? null : citizensById.get(id);
    }

    /**
     * Returns an unmodifiable snapshot of all indexed citizens.
     *
     * @return unmodifiable collection containing every indexed citizen
     */
    public Collection<Citizen> all() {
        return List.copyOf(citizensById.values());
    }

    /**
     * Finds citizens inside the axis-aligned square centered on the given coordinates.
     * <p>
     * Queries covering a bounded number of buckets inspect only buckets overlapping the square;
     * larger queries scan all indexed citizens. The z coordinate is ignored in both cases.
     *
     * @param x center x coordinate of the query square
     * @param y center y coordinate of the query square
     * @param radius half-size of the square; negative values produce an empty list
     * @return unmodifiable list of citizens whose x and y coordinates are within radius of the center
     * @throws IllegalArgumentException if x or y is not finite
     */
    public List<Citizen> nearby(float x, float y, int radius) {
        if (!Float.isFinite(x)) {
            throw new IllegalArgumentException("Query x must be finite: " + x);
        }
        if (!Float.isFinite(y)) {
            throw new IllegalArgumentException("Query y must be finite: " + y);
        }
        if (radius < 0) {
            return List.of();
        }

        long minBucketX = bucketCoordinate((double) x - radius);
        long maxBucketX = bucketCoordinate((double) x + radius);
        long minBucketY = bucketCoordinate((double) y - radius);
        long maxBucketY = bucketCoordinate((double) y + radius);
        long spanX = bucketSpan(minBucketX, maxBucketX);
        long spanY = bucketSpan(minBucketY, maxBucketY);
        if (spanX == 0 || spanY == 0) {
            return List.of();
        }

        List<Citizen> result = new ArrayList<>();
        if (spanX * spanY > MAX_BUCKET_CELLS) {
            for (Citizen citizen : citizensById.values()) {
                if (isWithinSquare(citizen, x, y, radius)) {
                    result.add(citizen);
                }
            }
            return List.copyOf(result);
        }

        long bucketX = minBucketX;
        while (true) {
            long bucketY = minBucketY;
            while (true) {
                Set<Citizen> bucket = buckets.get(bucketKey((int) bucketX, (int) bucketY));
                if (bucket != null) {
                    for (Citizen citizen : bucket) {
                        if (isWithinSquare(citizen, x, y, radius)) {
                            result.add(citizen);
                        }
                    }
                }
                if (bucketY == maxBucketY) {
                    break;
                }
                bucketY++;
            }
            if (bucketX == maxBucketX) {
                break;
            }
            bucketX++;
        }
        return List.copyOf(result);
    }

    private static String normalizeName(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private static long bucketCoordinate(double coordinate) {
        return (long) Math.floor(coordinate / BUCKET_SIZE);
    }

    private static long bucketSpan(long minBucket, long maxBucket) {
        if (maxBucket < minBucket) {
            return 0;
        }
        long difference = maxBucket - minBucket;
        if (difference < 0 || difference >= MAX_BUCKET_CELLS) {
            return MAX_BUCKET_CELLS + 1;
        }
        return difference + 1;
    }

    private static long bucketKey(int bucketX, int bucketY) {
        return ((long) bucketX << 32) | (bucketY & 0xFFFFFFFFL);
    }

    private static long bucketKeyFor(Citizen citizen) {
        return bucketKey((int) bucketCoordinate(citizen.x()), (int) bucketCoordinate(citizen.y()));
    }

    private static boolean isWithinSquare(Citizen citizen, float x, float y, int radius) {
        return Math.abs((double) citizen.x() - x) <= radius
                && Math.abs((double) citizen.y() - y) <= radius;
    }

    private void addToBucket(long key, Citizen citizen) {
        buckets.computeIfAbsent(key, ignored -> new HashSet<>()).add(citizen);
    }

    private void replaceInBucket(long key, Citizen previous, Citizen replacement) {
        Set<Citizen> bucket = buckets.get(key);
        if (bucket == null) {
            addToBucket(key, replacement);
            return;
        }
        bucket.remove(previous);
        bucket.add(replacement);
    }

    private void removeFromBucket(long key, Citizen citizen) {
        Set<Citizen> bucket = buckets.get(key);
        if (bucket == null) {
            return;
        }
        bucket.remove(citizen);
        if (bucket.isEmpty()) {
            buckets.remove(key);
        }
    }
}
