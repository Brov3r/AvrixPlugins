package io.github.brov3r.survivex.reward;

import com.avrix.api.commands.CommandContext;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.kit.KitCommands;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.Instant;
import java.util.Map;

/**
 * Executes the administrative {@code /createpromo} command.
 * <p>
 * A created code is written only to the world database. The live map shared with {@code /promo}
 * is updated as soon as the insert is confirmed, so no configuration file is rewritten and no
 * restart is needed.
 */
final class CreatePromo {

    private static final Logger LOGGER = LoggerFactory.getLogger(CreatePromo.class);
    private static final String COMMAND = "createpromo";

    /**
     * Prevents instantiation of the command helper.
     *
     * @throws UnsupportedOperationException always
     */
    private CreatePromo() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Executes one creation request and reports the localized outcome.
     *
     * @param book        command book that owns configuration and messages
     * @param promos      persistent store for codes created at runtime
     * @param definitions live canonical map shared with {@code /promo}
     * @param context     command context of the caller
     * @return localized reply text
     */
    static String execute(CommandBook book, WorldPromos promos, Map<String, PromoCode> definitions,
                          CommandContext context) {
        try {
            return create(book, promos, definitions, context);
        } catch (RuntimeException ex) {
            LOGGER.warn("Create promo command failed for '{}'", context.senderName(), ex);
            return book.text("failed");
        }
    }

    private static String create(CommandBook book, WorldPromos promos,
                                 Map<String, PromoCode> definitions, CommandContext context) {
        PromoDefinition definition;
        try {
            definition = PromoDefinition.parse(context.args(), Instant.now());
        } catch (IllegalArgumentException ex) {
            return book.usage(COMMAND);
        }
        String code = PromoCode.canonicalId(definition.code());
        if (configured(book, code)) {
            return book.text("createpromo-duplicate", code);
        }
        if ("kit".equalsIgnoreCase(definition.type())
                && !KitCommands.kitExists(book, definition.value())) {
            return book.text("createpromo-unknown-kit", definition.value());
        }
        if (!promos.insert(definition)) {
            return book.text("createpromo-duplicate", code);
        }
        definitions.putIfAbsent(code, definition.toPromoCode());
        return book.text("createpromo-created", code);
    }

    /**
     * Checks every raw {@code promo-codes} key, including entries that failed validation.
     *
     * @param book command book that owns the configuration root
     * @param code canonical code to look up
     * @return {@code true} when the configuration already declares the code
     */
    private static boolean configured(CommandBook book, String code) {
        CommentedConfigurationNode section = book.root().node("promo-codes");
        if (!section.isMap()) {
            return false;
        }
        for (Object key : section.childrenMap().keySet()) {
            if (code.equals(PromoCode.canonicalId(String.valueOf(key)))) {
                return true;
            }
        }
        return false;
    }
}
