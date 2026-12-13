package io.github.brov3r.survivex.kit;

import io.github.brov3r.survivex.command.CommandBook;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.WeakHashMap;

/**
 * Effective kit definitions of a command book, cached in memory.
 * <p>
 * The catalog merges the YAML kits with the world kit contribution and is updated by the kit
 * administration commands, so ordinary lookups never query SQL. The static registry is keyed by a
 * {@link CommandBook} through a weak reference. A stored catalog keeps the effective definitions
 * and the claim store, but never references the book, so an unreachable book cannot be retained by
 * its cached catalog.
 */
final class KitCatalog {

    private static final Map<CommandBook, KitCatalog> REGISTRY = new WeakHashMap<>();
    private static final Object REGISTRY_LOCK = new Object();

    private final Map<String, Kit> kits = new TreeMap<>();
    private final KitClaims claims;
    private final Object lock = new Object();

    private KitCatalog(Map<String, Kit> initial, KitClaims claims) {
        this.claims = claims;
        for (Kit kit : initial.values()) {
            kits.put(kit.id(), kit);
        }
    }

    /**
     * Builds a catalog and installs it as the effective catalog of the given book.
     *
     * @param book command book that owns the commands and configuration
     * @param kits initial canonical identifier to kit mapping
     * @return installed catalog
     * @throws NullPointerException if {@code book} or {@code kits} is {@code null}
     */
    static KitCatalog install(CommandBook book, Map<String, Kit> kits) {
        return install(book, kits, null);
    }

    /**
     * Builds a catalog bound to the claim store and installs it for the given book.
     *
     * @param book   command book that owns the commands and configuration
     * @param kits   initial canonical identifier to kit mapping
     * @param claims claim store used by the cooldown reset command, or {@code null} for none
     * @return installed catalog
     * @throws NullPointerException if {@code book} or {@code kits} is {@code null}
     */
    static KitCatalog install(CommandBook book, Map<String, Kit> kits, KitClaims claims) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(kits, "Kit definitions cannot be null");
        KitCatalog catalog = new KitCatalog(kits, claims);
        synchronized (REGISTRY_LOCK) {
            REGISTRY.put(book, catalog);
        }
        return catalog;
    }

    /**
     * Returns the catalog installed for the given book.
     *
     * @param book command book to look up
     * @return installed catalog, or {@code null} when the kit commands were never registered
     * @throws NullPointerException if {@code book} is {@code null}
     */
    static KitCatalog existing(CommandBook book) {
        Objects.requireNonNull(book, "Command book cannot be null");
        synchronized (REGISTRY_LOCK) {
            return REGISTRY.get(book);
        }
    }

    /**
     * Resolves one kit by its canonical identifier.
     *
     * @param canonicalId canonical kit identifier
     * @return matching kit, or {@code null} when the identifier is unknown
     * @throws NullPointerException if {@code canonicalId} is {@code null}
     */
    Kit get(String canonicalId) {
        Objects.requireNonNull(canonicalId, "Kit id cannot be null");
        synchronized (lock) {
            return kits.get(canonicalId);
        }
    }

    /**
     * Checks whether the catalog contains a kit.
     *
     * @param canonicalId canonical kit identifier
     * @return {@code true} when the kit is available in this world
     * @throws NullPointerException if {@code canonicalId} is {@code null}
     */
    boolean contains(String canonicalId) {
        return get(canonicalId) != null;
    }

    /**
     * Returns an immutable copy of every effective kit in identifier order.
     *
     * @return canonical identifier to kit mapping unaffected by later catalog updates
     */
    Map<String, Kit> snapshot() {
        synchronized (lock) {
            return Collections.unmodifiableMap(new TreeMap<>(kits));
        }
    }

    /**
     * Returns the claim store bound to this catalog.
     *
     * @return claim store, or {@code null} when the catalog was installed without one
     */
    KitClaims claims() {
        return claims;
    }

    /**
     * Adds or replaces one kit definition.
     *
     * @param kit kit to store
     * @throws NullPointerException if {@code kit} is {@code null}
     */
    void put(Kit kit) {
        Objects.requireNonNull(kit, "Kit cannot be null");
        synchronized (lock) {
            kits.put(kit.id(), kit);
        }
    }

    /**
     * Removes one kit definition.
     *
     * @param canonicalId canonical kit identifier
     * @throws NullPointerException if {@code canonicalId} is {@code null}
     */
    void remove(String canonicalId) {
        Objects.requireNonNull(canonicalId, "Kit id cannot be null");
        synchronized (lock) {
            kits.remove(canonicalId);
        }
    }
}
