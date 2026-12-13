package io.github.brov3r.survivex.reward;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Loads and validates the {@code promo-codes} configuration section.
 */
final class PromoCodes {

    private static final Logger LOGGER = LoggerFactory.getLogger(PromoCodes.class);

    /**
     * Prevents instantiation of the configuration loader.
     *
     * @throws UnsupportedOperationException always
     */
    private PromoCodes() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Loads every valid promotional code from the plugin configuration root.
     * <p>
     * Invalid entries are logged and skipped without affecting the other codes. When two keys
     * resolve to the same canonical code, the first entry is kept and the later one is ignored.
     *
     * @param root raw plugin configuration root
     * @return unmodifiable canonical code to definition mapping in configuration order
     * @throws NullPointerException if {@code root} is {@code null}
     */
    static Map<String, PromoCode> load(CommentedConfigurationNode root) {
        Objects.requireNonNull(root, "Root node cannot be null");
        Map<String, PromoCode> codes = new LinkedHashMap<>();
        CommentedConfigurationNode section = root.node("promo-codes");
        if (section.virtual() || section.raw() == null) {
            return Collections.unmodifiableMap(codes);
        }
        if (!section.isMap()) {
            LOGGER.warn("'promo-codes' must be a map of code definitions; promotional codes skipped");
            return Collections.unmodifiableMap(codes);
        }
        for (Map.Entry<Object, ? extends CommentedConfigurationNode> entry
                : section.childrenMap().entrySet()) {
            String key = String.valueOf(entry.getKey());
            try {
                PromoCode code = PromoCode.parse(key, entry.getValue());
                PromoCode previous = codes.putIfAbsent(code.id(), code);
                if (previous != null) {
                    LOGGER.warn("Promo code '{}' duplicates canonical code '{}'; ignoring the later entry",
                            key, code.id());
                }
            } catch (IllegalArgumentException ex) {
                LOGGER.warn("Ignoring invalid promo code '{}': {}", key, ex.getMessage());
            }
        }
        return Collections.unmodifiableMap(codes);
    }
}
