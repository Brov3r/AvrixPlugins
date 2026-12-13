package io.github.brov3r.survivex.reward;

import com.avrix.api.commands.CommandContext;
import io.github.brov3r.survivex.command.CommandBook;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Executes the administrative promotional code commands.
 * <p>
 * The helpers list defined codes, describe one code with its persisted counters, disable a code
 * without deleting its history and show a bounded page of successful redemptions. All state is
 * read from the world database owned by {@link PromoRedemptions}; the live definition map is only
 * used for configured reward, limit and date information.
 */
final class PromoAdmin {

    private static final int PAGE_SIZE = 10;
    private static final int MAX_PAGE = 10_000;

    /**
     * Prevents instantiation of the command helper.
     *
     * @throws UnsupportedOperationException always
     */
    private PromoAdmin() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Lists one page of defined promotional codes together with their current status.
     *
     * @param book        command book that owns messages
     * @param definitions live canonical code definitions
     * @param redemptions store that owns disabled markers and counters
     * @param context     command context of the caller
     * @return localized reply text
     * @throws NullPointerException if any argument is {@code null}
     */
    static String list(CommandBook book, Map<String, PromoCode> definitions,
                       PromoRedemptions redemptions, CommandContext context) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(definitions, "Promo definitions cannot be null");
        Objects.requireNonNull(redemptions, "Promo redemptions cannot be null");
        String[] args = context.args();
        if (args.length > 1) {
            return usage(book, "promos");
        }
        int page;
        try {
            page = parsePage(args.length == 0 ? null : args[0]);
        } catch (IllegalArgumentException ex) {
            return usage(book, "promos");
        }
        if (definitions.isEmpty()) {
            return book.text("promos-empty");
        }
        List<PromoCode> codes = new ArrayList<>(definitions.values());
        codes.sort(Comparator.comparing(PromoCode::id));
        int pages = pages(codes.size());
        if (page > pages) {
            return book.text("promos-page-out", page, pages);
        }

        Instant now = Instant.now();
        StringBuilder reply = new StringBuilder(book.text("promos-header", page, pages));
        int from = offset(page);
        int to = Math.min(from + PAGE_SIZE, codes.size());
        List<PromoCode> pageCodes = codes.subList(from, to);
        List<String> pageIds = pageCodes.stream().map(PromoCode::id).toList();
        Map<String, PromoRedemptions.Usage> usages = redemptions.usages(pageIds);
        for (PromoCode code : pageCodes) {
            PromoRedemptions.Usage usage = usages.get(code.id());
            long uses = usage == null ? 0L : usage.uses();
            boolean disabled = usage != null && usage.disabled();
            Object maxUses = code.maxUses() == 0
                    ? book.fragment("promo-unlimited") : Integer.toString(code.maxUses());
            reply.append('\n').append(book.text("promos-entry", code.id(),
                    status(book, code, uses, disabled, now), uses, maxUses));
        }
        return reply.toString();
    }

    /**
     * Describes one promotional code with its reward, limits, dates, counters and status.
     *
     * @param book        command book that owns messages
     * @param definitions live canonical code definitions
     * @param redemptions store that owns disabled markers and counters
     * @param context     command context of the caller
     * @return localized reply text
     * @throws NullPointerException if any argument is {@code null}
     */
    static String info(CommandBook book, Map<String, PromoCode> definitions,
                       PromoRedemptions redemptions, CommandContext context) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(definitions, "Promo definitions cannot be null");
        Objects.requireNonNull(redemptions, "Promo redemptions cannot be null");
        String[] args = context.args();
        if (args.length != 1) {
            return usage(book, "promoinfo");
        }
        String id = PromoCode.canonicalId(args[0]);
        PromoCode code = definitions.get(id);
        if (code == null) {
            return book.text("promo-info-unknown", id.isEmpty() ? args[0] : id);
        }

        PromoRedemptions.Stats stats = redemptions.stats(id);
        boolean disabled = redemptions.disabled(id);
        Instant now = Instant.now();
        Object maxUses = code.maxUses() == 0
                ? book.fragment("promo-unlimited") : Integer.toString(code.maxUses());
        Object availableFrom = text(book, code.availableFrom());
        Object availableUntil = text(book, code.availableUntil());
        Object lastReservation = stats.lastReservedAt() == null
                ? book.fragment("promo-none")
                : Instant.ofEpochMilli(stats.lastReservedAt()).toString();
        return String.join("\n",
                book.text("promo-info-header", code.id(),
                        status(book, code, stats.uses(), disabled, now)),
                book.text("promo-info-reward", reward(book, code)),
                book.text("promo-info-limits", stats.uses(), maxUses,
                        code.maxUsesPerAccount(), stats.accounts()),
                book.text("promo-info-dates", availableFrom, availableUntil, lastReservation));
    }

    /**
     * Disables one promotional code while keeping its counters and redemption history.
     *
     * @param book        command book that owns messages
     * @param definitions live canonical code definitions
     * @param redemptions store that owns disabled markers
     * @param context     command context of the caller
     * @return localized reply text
     * @throws NullPointerException if any argument is {@code null}
     */
    static String delete(CommandBook book, Map<String, PromoCode> definitions,
                         PromoRedemptions redemptions, CommandContext context) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(definitions, "Promo definitions cannot be null");
        Objects.requireNonNull(redemptions, "Promo redemptions cannot be null");
        String[] args = context.args();
        if (args.length != 1) {
            return usage(book, "delpromo");
        }
        String id = PromoCode.canonicalId(args[0]);
        if (id.isEmpty()) {
            return book.text("promo-delete-unknown", args[0]);
        }
        if (redemptions.disabled(id)) {
            return book.text("promo-delete-already", id);
        }
        if (!definitions.containsKey(id)) {
            return book.text("promo-delete-unknown", id);
        }
        if (!redemptions.disable(id, Instant.now())) {
            return book.text("promo-delete-already", id);
        }
        return book.text("promo-delete-disabled", id);
    }

    /**
     * Shows one bounded page of successful redemptions for a promotional code.
     *
     * @param book        command book that owns messages
     * @param definitions live canonical code definitions
     * @param redemptions store that owns counters and the redemption log
     * @param context     command context of the caller
     * @return localized reply text
     * @throws NullPointerException if any argument is {@code null}
     */
    static String log(CommandBook book, Map<String, PromoCode> definitions,
                      PromoRedemptions redemptions, CommandContext context) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(definitions, "Promo definitions cannot be null");
        Objects.requireNonNull(redemptions, "Promo redemptions cannot be null");
        String[] args = context.args();
        if (args.length < 1 || args.length > 2) {
            return usage(book, "promolog");
        }
        String id = PromoCode.canonicalId(args[0]);
        if (id.isEmpty()) {
            return book.text("promo-log-unknown", args[0]);
        }
        int page;
        try {
            page = parsePage(args.length == 2 ? args[1] : null);
        } catch (IllegalArgumentException ex) {
            return usage(book, "promolog");
        }

        PromoRedemptions.Stats stats = redemptions.stats(id);
        boolean known = definitions.containsKey(id) || stats.uses() > 0
                || stats.entries() > 0 || stats.accounts() > 0;
        if (!known) {
            return book.text("promo-log-unknown", id);
        }
        int pages = pages(stats.entries());
        if (page > pages) {
            return book.text("promo-log-page-out", page, pages);
        }

        List<PromoRedemptions.Entry> entries =
                redemptions.entries(id, PAGE_SIZE, offset(page));
        StringBuilder reply = new StringBuilder(book.text("promo-log-header", id,
                stats.uses(), stats.accounts(), stats.entries()));
        if (entries.isEmpty()) {
            reply.append('\n').append(book.text("promo-log-empty"));
        } else {
            for (PromoRedemptions.Entry entry : entries) {
                reply.append('\n').append(book.text("promo-log-entry", entry.account(),
                        Instant.ofEpochMilli(entry.reservedAt()).toString()));
            }
        }
        return reply.append('\n').append(book.text("promo-log-page", page, pages)).toString();
    }

    /**
     * Builds the configured reward description of one code.
     * <p>
     * Template markup is preserved, while the reward value is escaped so it cannot inject tags.
     *
     * @param book command book that owns messages
     * @param code code whose reward is described
     * @return trusted localized reward description
     */
    private static Object reward(CommandBook book, PromoCode code) {
        if (code.rewardType() == null) {
            return book.fragment("promo-reward-event", code.event());
        }
        if ("kit".equals(code.rewardType())) {
            return book.fragment("promo-reward-kit", code.rewardValue());
        }
        if (code.rewardDurationSeconds() > 0) {
            return book.fragment("promo-reward-permission-duration", code.rewardValue(),
                    code.rewardDurationSeconds());
        }
        return book.fragment("promo-reward-permission", code.rewardValue());
    }

    /**
     * Determines the localized administrative status of one code.
     *
     * @param book     command book that owns messages
     * @param code     code being described
     * @param uses     global successful redemptions of the code
     * @param disabled whether the code was disabled by staff
     * @param now      current time used for the availability window and limits
     * @return trusted status fragment configured in the messages section
     */
    private static Object status(CommandBook book, PromoCode code, long uses, boolean disabled,
                                 Instant now) {
        if (disabled) {
            return book.fragment("promo-status-disabled");
        }
        if (code.availableUntil() != null && !now.isBefore(code.availableUntil())) {
            return book.fragment("promo-status-expired");
        }
        if (code.availableFrom() != null && now.isBefore(code.availableFrom())) {
            return book.fragment("promo-status-scheduled");
        }
        if (code.maxUses() > 0 && uses >= code.maxUses()) {
            return book.fragment("promo-status-exhausted");
        }
        return book.fragment("promo-status-active");
    }

    private static Object text(CommandBook book, Instant moment) {
        return moment == null ? book.fragment("promo-none") : moment.toString();
    }

    private static int parsePage(String raw) {
        String value = raw == null ? "1" : raw.strip();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Page cannot be blank");
        }
        long page;
        try {
            page = Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Page must be a positive integer", ex);
        }
        if (page < 1 || page > MAX_PAGE) {
            throw new IllegalArgumentException("Page is out of range");
        }
        return (int) page;
    }

    private static int pages(long total) {
        if (total <= 0) {
            return 1;
        }
        long pages = total / PAGE_SIZE + (total % PAGE_SIZE == 0 ? 0 : 1);
        return pages > MAX_PAGE ? MAX_PAGE : (int) pages;
    }

    private static int offset(int page) {
        long offset = (long) (page - 1) * PAGE_SIZE;
        if (offset > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Page offset is out of range");
        }
        return (int) offset;
    }

    private static String usage(CommandBook book, String command) {
        return book.text(command + "-usage", book.syntax(command));
    }
}
