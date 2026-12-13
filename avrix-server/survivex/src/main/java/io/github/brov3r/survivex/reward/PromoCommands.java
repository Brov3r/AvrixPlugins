package io.github.brov3r.survivex.reward;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.EventManager;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.kit.Reward;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.IsoPlayer;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registers and executes the player-facing {@code /promo} command and the administrative
 * promotional code commands.
 */
public final class PromoCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(PromoCommands.class);
    private static final String USAGE = "/promo <code>";
    private static final String CREATE_USAGE = "/createpromo <code> <kit|permission|event> <value>"
            + " [uses=N] [per-account=N] [expires=7d] [duration=30d]";
    private static final String LIST_USAGE = "/promos [page]";
    private static final String INFO_USAGE = "/promoinfo <code>";
    private static final String DELETE_USAGE = "/delpromo <code>";
    private static final String LOG_USAGE = "/promolog <code> [page]";

    /**
     * Prevents instantiation of the command registry.
     *
     * @throws UnsupportedOperationException always
     */
    private PromoCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers the player-facing and administrative promotional code commands and writes an empty
     * code section when it is absent.
     * <p>
     * The code definitions and messages are added to the command book root; the caller persists
     * that tree together with the other command groups. Configured codes are loaded once here and
     * override stored world codes with the same canonical id. Codes created later through
     * {@code /createpromo} are added to the same live map, so {@code /promo} sees them immediately
     * without a restart. Disabled markers, counters and the redemption log live in the separate
     * SQLite database, so disabling survives a restart for both configured and world codes.
     *
     * @param book     command book that owns the commands and their messages
     * @param database open database that stores promotional codes and redemptions
     * @throws NullPointerException if {@code book} or {@code database} is {@code null}
     */
    public static void register(CommandBook book, SqliteDatabase database) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(database, "Promo database cannot be null");
        book.messages(defaultMessages());
        CommentedConfigurationNode codes = book.root().node("promo-codes");
        if (codes.virtual() || codes.raw() == null) {
            codes.raw(new LinkedHashMap<>());
        }
        PromoRedemptions redemptions = new PromoRedemptions(database);
        WorldPromos worldPromos = new WorldPromos(database);
        Map<String, PromoCode> definitions = new ConcurrentHashMap<>(worldPromos.load());
        definitions.putAll(PromoCodes.load(book.root()));
        book.add("promo", "redeem", USAGE, "survivex.promo", 0,
                context -> execute(book, redemptions, definitions, context));
        book.add("createpromo", "promocreate,addpromo,cpr", CREATE_USAGE, "survivex.createpromo", 0,
                context -> CreatePromo.execute(book, worldPromos, definitions, context));
        book.add("promos", "promolist", LIST_USAGE, "survivex.promos", 0,
                context -> PromoAdmin.list(book, definitions, redemptions, context));
        book.add("promoinfo", "codeinfo,pi", INFO_USAGE, "survivex.promoinfo", 0,
                context -> PromoAdmin.info(book, definitions, redemptions, context));
        book.add("delpromo", "removepromo,dpr", DELETE_USAGE, "survivex.delpromo", 0,
                context -> PromoAdmin.delete(book, definitions, redemptions, context));
        book.add("promolog", "redemptions", LOG_USAGE, "survivex.promolog", 0,
                context -> PromoAdmin.log(book, definitions, redemptions, context));
    }

    private static String execute(CommandBook book, PromoRedemptions redemptions,
                                  Map<String, PromoCode> definitions, CommandContext context) {
        try {
            return dispatch(book, redemptions, definitions, context);
        } catch (RuntimeException ex) {
            LOGGER.warn("Promo command failed for '{}'", context.senderName(), ex);
            return book.text("failed");
        }
    }

    private static String dispatch(CommandBook book, PromoRedemptions redemptions,
                                   Map<String, PromoCode> definitions, CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        String account = Accounts.key(player.getUsername());
        if (account == null) {
            return book.text("failed");
        }
        String[] args = context.args();
        if (args.length != 1) {
            return usage(book);
        }
        PromoCode code = definitions.get(PromoCode.canonicalId(args[0]));
        if (code == null) {
            return book.text("promo-invalid", args[0]);
        }
        Instant now = Instant.now();
        if (!code.availableAt(now)) {
            return book.text("promo-unavailable", code.id());
        }
        if (code.eventOnly() && !EventManager.hasListeners(code.event())) {
            return book.text("promo-no-event", code.id());
        }
        if (!code.eventOnly()) {
            String problem;
            try {
                problem = code.reward().preflight(book, player);
            } catch (RuntimeException ex) {
                LOGGER.warn("Promo reward preflight failed for '{}'", code.id(), ex);
                return book.text("failed");
            }
            if (problem != null) {
                return problem;
            }
        }

        PromoRedemptions.Reservation reservation = redemptions.reserve(code, account, now);
        return switch (reservation.status()) {
            case LIMIT -> book.text("promo-limit", code.id());
            case ACCOUNT_LIMIT -> book.text("promo-account-limit", code.id());
            case UNAVAILABLE -> book.text("promo-unavailable", code.id());
            case DISABLED -> book.text("promo-disabled", code.id());
            case GRANTED -> deliver(book, redemptions, code, player, account, reservation);
            default -> book.text("failed");
        };
    }

    private static String deliver(CommandBook book, PromoRedemptions redemptions, PromoCode code,
                                  IsoPlayer player, String account,
                                  PromoRedemptions.Reservation reservation) {
        if (code.eventOnly()) {
            if (!publish(code, player)) {
                return book.text("promo-uncertain", code.id());
            }
            return book.text("promo-redeemed", code.id());
        }

        Reward.Result result;
        try {
            result = code.reward().deliver(book, player);
        } catch (RuntimeException ex) {
            LOGGER.warn("Promo reward delivery failed for '{}'; the reservation is kept",
                    code.id(), ex);
            return book.text("promo-uncertain", code.id());
        }
        if (result == Reward.Result.SUCCESS) {
            publish(code, player);
            return book.text("promo-redeemed", code.id());
        }
        if (result == Reward.Result.NONE) {
            redemptions.release(code, account, reservation);
            return book.text("promo-failed", code.id());
        }
        LOGGER.warn("Promo code '{}' delivery returned {}; the reservation is kept",
                code.id(), result);
        return book.text("promo-uncertain", code.id());
    }

    /**
     * Publishes the fixed redemption event and the code's own event when it differs.
     * <p>
     * Every successful redemption attempts {@link PromoCode#DEFAULT_EVENT} exactly once with the
     * configured code identifier. A code that names a different event publishes that event as
     * well, for compatibility; a code that names the standard event publishes it only once.
     * When the code's own event fails, an event-only code stops without the standard event,
     * while a code with a reward still attempts the standard event. A failing listener is logged
     * and does not prevent the remaining publication attempt.
     *
     * @param code   redeemed code whose configured identifier is sent with the event
     * @param player redeeming player
     * @return {@code true} when every required event publication completed without a runtime error
     */
    static boolean publish(PromoCode code, IsoPlayer player) {
        boolean published = publishEvent(code.event(), code, player);
        if (!published && code.eventOnly()) {
            return false;
        }
        if (!PromoCode.DEFAULT_EVENT.equals(code.event())) {
            published = publishEvent(PromoCode.DEFAULT_EVENT, code, player) && published;
        }
        return published;
    }

    private static boolean publishEvent(String event, PromoCode code, IsoPlayer player) {
        try {
            EventManager.publish(event, player, code.configuredId());
            return true;
        } catch (RuntimeException ex) {
            LOGGER.warn("Promo event '{}' failed for code '{}'", event, code.id(), ex);
            return false;
        }
    }

    private static String usage(CommandBook book) {
        String registered = book.usage("promo");
        Object usage = registered == null || registered.isBlank() ? USAGE : book.syntax("promo");
        return book.text("promo-usage", usage);
    }

    private static Map<String, String> defaultMessages() {
        return Map.ofEntries(
                Map.entry("createpromo-created", "Created promo code {0}."),
                Map.entry("createpromo-duplicate", "Promo code {0} already exists."),
                Map.entry("createpromo-unknown-kit", "Kit '{0}' was not found."),
                Map.entry("promo-account-limit", "You have already redeemed promo code {0}."),
                Map.entry("promo-delete-already", "Promo code {0} is already disabled."),
                Map.entry("promo-delete-disabled", "Promo code {0} was disabled; its history is kept."),
                Map.entry("promo-delete-unknown", "Promo code '{0}' was not found."),
                Map.entry("promo-delete-usage", "Usage: {0}"),
                Map.entry("promo-disabled", "Promo code {0} has been disabled by staff."),
                Map.entry("promo-failed", "The reward for promo code {0} could not be delivered."
                        + " The code was not consumed."),
                Map.entry("promo-info-dates", "Available from {0} until {1}; last redemption {2}."),
                Map.entry("promo-info-header", "Promo code {0} [{1}]"),
                Map.entry("promo-info-limits", "Uses: {0}/{1}; per account: {2}; accounts: {3}."),
                Map.entry("promo-info-reward", "Reward: {0}"),
                Map.entry("promo-info-unknown", "Promo code '{0}' was not found."),
                Map.entry("promo-info-usage", "Usage: {0}"),
                Map.entry("promo-invalid", "Promo code '{0}' was not found."),
                Map.entry("promo-limit", "Promo code {0} has reached its global use limit."),
                Map.entry("promo-log-empty", "No successful redemptions are recorded."),
                Map.entry("promo-log-entry", "{0} at {1}"),
                Map.entry("promo-log-header", "Redemption log for {0}: uses {1}, accounts {2},"
                        + " entries {3}."),
                Map.entry("promo-log-page", "Page {0}/{1}."),
                Map.entry("promo-log-page-out", "Page {0} is out of range; the last page is {1}."),
                Map.entry("promo-log-unknown", "Promo code '{0}' has no recorded history."),
                Map.entry("promo-log-usage", "Usage: {0}"),
                Map.entry("promo-no-event", "Promo code {0} is event-only and has no active listeners."),
                Map.entry("promo-none", "none"),
                Map.entry("promo-redeemed", "Promo code {0} redeemed."),
                Map.entry("promo-reward-event", "event {0}"),
                Map.entry("promo-reward-kit", "kit {0}"),
                Map.entry("promo-reward-permission", "permission {0}"),
                Map.entry("promo-reward-permission-duration", "permission {0} for {1} seconds"),
                Map.entry("promo-status-active", "active"),
                Map.entry("promo-status-disabled", "disabled"),
                Map.entry("promo-status-exhausted", "exhausted"),
                Map.entry("promo-status-expired", "expired"),
                Map.entry("promo-status-scheduled", "scheduled"),
                Map.entry("promo-unavailable", "Promo code {0} is not available right now."),
                Map.entry("promo-uncertain", "Promo code {0} was consumed, but its reward or event"
                        + " may be incomplete. Contact staff if anything is missing."),
                Map.entry("promo-unlimited", "unlimited"),
                Map.entry("promo-usage", "Usage: {0}"),
                Map.entry("promos-empty", "No promotional codes are defined."),
                Map.entry("promos-entry", "{0} [{1}] uses {2}/{3}"),
                Map.entry("promos-header", "Promotional codes (page {0}/{1}):"),
                Map.entry("promos-page-out", "Page {0} is out of range; the last page is {1}."),
                Map.entry("promos-usage", "Usage: {0}")
        );
    }
}
