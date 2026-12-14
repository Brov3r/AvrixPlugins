package io.github.brov3r.survivex.moderation;

import com.avrix.api.commands.CommandContext;
import com.avrix.api.database.Databases;
import com.avrix.api.network.ServerConnectionEventDispatcher;
import com.avrix.api.utils.ModerationActionUtils;
import com.avrix.api.utils.ModerationActionUtils.ModerationResult;
import com.avrix.api.utils.PlayerLookupUtils;
import com.avrix.api.utils.TemporaryModerationUtils;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.player.Accounts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.characters.Role;
import zombie.characters.Roles;
import zombie.core.Core;
import zombie.core.raknet.UdpConnection;
import zombie.network.GameServer;
import zombie.network.ServerWorldDatabase;
import zombie.network.Userlog;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Registers the ban, kick, mute, gag, warning, freeze, jail and moderation listing commands of the
 * plugin.
 * <p>
 * Commands are registered through the shared command book, so permission, cooldown and usage
 * handling stays consistent with the rest of the plugin; permissions are declared with each
 * command and checked by the Avrix command manager before the handler runs. Replies are taken
 * from the book messages, with feature-specific defaults under {@code mod-} keys. Duration-bounded
 * commands reject permanent markers, malformed values and values above the configured maximum
 * instead of falling back to a permanent sanction.
 * <p>
 * The listings are read from their authoritative stores only when the command runs: voice and text
 * restrictions come from the SurviveX database, while the banned accounts come from the world
 * whitelist of the running game.
 */
public final class ModerationCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger(ModerationCommands.class);

    private static final String FAILED = "failed";
    private static final String NOT_FOUND = "not-found";

    private static final String MSG_BAN_SUCCESS = "mod-ban-success";
    private static final String MSG_TEMPBAN_SUCCESS = "mod-tempban-success";
    private static final String MSG_UNBAN_SUCCESS = "mod-unban-success";
    private static final String MSG_UNTEMPBAN_SUCCESS = "mod-untempban-success";
    private static final String MSG_KICK_SUCCESS = "mod-kick-success";
    private static final String MSG_KICK_FAILED = "mod-kick-failed";
    private static final String MSG_TEMPKICK_SUCCESS = "mod-tempkick-success";
    private static final String MSG_TEMPKICK_ACTIVE = "mod-tempkick-active";
    private static final String MSG_TEMPKICK_PROTECTED = "mod-tempkick-protected";
    private static final String MSG_MUTE_SUCCESS = "mod-mute-success";
    private static final String MSG_MUTE_PERMANENT = "mod-mute-permanent";
    private static final String MSG_GAG_SUCCESS = "mod-gag-success";
    private static final String MSG_GAG_PERMANENT = "mod-gag-permanent";
    private static final String MSG_UNMUTE_SUCCESS = "mod-unmute-success";
    private static final String MSG_UNGAG_SUCCESS = "mod-ungag-success";
    private static final String MSG_UNMUTE_NONE = "mod-unmute-none";
    private static final String MSG_UNGAG_NONE = "mod-ungag-none";
    private static final String MSG_MUTE_STATUS_ACTIVE = "mod-mute-status-active";
    private static final String MSG_MUTE_STATUS_INACTIVE = "mod-mute-status-inactive";
    private static final String MSG_GAG_STATUS_ACTIVE = "mod-gag-status-active";
    private static final String MSG_GAG_STATUS_INACTIVE = "mod-gag-status-inactive";
    private static final String MSG_DURATION_INVALID = "mod-duration-invalid";
    private static final String MSG_DURATION_REQUIRED = "mod-duration-required";
    private static final String MSG_WARN_SUCCESS = "mod-warn-success";
    private static final String MSG_WARN_LIST_HEADER = "mod-warn-list-header";
    private static final String MSG_WARN_LIST_LINE = "mod-warn-list-line";
    private static final String MSG_WARN_LIST_EMPTY = "mod-warn-list-empty";
    private static final String MSG_WARN_LIST_PAGE_MISSING = "mod-warn-list-page-missing";
    private static final String MSG_UNWARN_SUCCESS = "mod-unwarn-success";
    private static final String MSG_UNWARN_NONE = "mod-unwarn-none";
    private static final String MSG_FREEZE_PERMANENT = "mod-freeze-permanent";
    private static final String MSG_FREEZE_TIMED = "mod-freeze-timed";
    private static final String MSG_FREEZE_OFF = "mod-freeze-off";
    private static final String MSG_FREEZE_NONE = "mod-freeze-none";
    private static final String MSG_FREEZE_JAILED = "mod-freeze-jailed";
    private static final String MSG_JAIL_PERMANENT = "mod-jail-permanent";
    private static final String MSG_JAIL_TIMED = "mod-jail-timed";
    private static final String MSG_JAIL_FREEZE_LIFTED = "mod-jail-freeze-lifted";
    private static final String MSG_JAIL_NONE = "mod-jail-none";
    private static final String MSG_JAIL_RELEASED = "mod-jail-released";
    private static final String MSG_JAIL_MISSING = "mod-jail-missing";
    private static final String MSG_JAIL_SET = "mod-jail-set";
    private static final String MSG_MUTELIST_HEADER = "mod-mutelist-header";
    private static final String MSG_MUTELIST_EMPTY = "mod-mutelist-empty";
    private static final String MSG_MUTELIST_PAGE_MISSING = "mod-mutelist-page-missing";
    private static final String MSG_GAGLIST_HEADER = "mod-gaglist-header";
    private static final String MSG_GAGLIST_EMPTY = "mod-gaglist-empty";
    private static final String MSG_GAGLIST_PAGE_MISSING = "mod-gaglist-page-missing";
    private static final String MSG_BANLIST_HEADER = "mod-banlist-header";
    private static final String MSG_BANLIST_EMPTY = "mod-banlist-empty";
    private static final String MSG_BANLIST_PAGE_MISSING = "mod-banlist-page-missing";
    private static final String MSG_BANLIST_PERMANENT = "mod-banlist-permanent";
    private static final String MSG_BANLIST_TEMPORARY = "mod-banlist-temporary";
    private static final String MSG_BANLIST_PERMANENT_MORE = "mod-banlist-permanent-more";
    private static final String MSG_BANLIST_TEMPORARY_MORE = "mod-banlist-temporary-more";
    private static final String MSG_LIST_ENTRY = "mod-list-entry";
    private static final String MSG_LIST_PERMANENT = "mod-list-permanent";
    private static final String MSG_LIST_MORE = "mod-list-more";
    private static final String MSG_LIST_NONE = "mod-list-none";

    private static final String CONFIG_SECTION = "moderation";
    private static final String CONFIG_MAX_DURATION = "max-duration";
    private static final String CONFIG_WARNINGS_PER_PAGE = "warnings-per-page";
    private static final String CONFIG_JAIL_RADIUS = "jail-radius";
    private static final String CONFIG_FREEZE_RADIUS = "freeze-radius";
    private static final Duration CONFIG_MAXIMUM = Duration.ofDays(3650L);
    private static final int DEFAULT_WARNINGS_PER_PAGE = 10;
    private static final int MAXIMUM_WARNINGS_PER_PAGE = 50;
    private static final int PAGE_SIZE = 5;
    private static final double DEFAULT_JAIL_RADIUS = 8.0D;
    private static final double DEFAULT_FREEZE_RADIUS = 1.0D;
    private static final double MINIMUM_JAIL_RADIUS = 1.0D;
    private static final double MAXIMUM_JAIL_RADIUS = 128.0D;
    private static final String SELECT_BANNED = "SELECT username FROM whitelist "
            + "WHERE world = ? AND role = ? AND username IS NOT NULL AND username <> '' "
            + "ORDER BY username LIMIT ? OFFSET ?";

    private static final Map<String, String> MESSAGES = Map.ofEntries(
            Map.entry(MSG_BAN_SUCCESS, "Banned {0}."),
            Map.entry(MSG_TEMPBAN_SUCCESS, "Temporarily banned {0} for {1}."),
            Map.entry(MSG_UNBAN_SUCCESS, "Unbanned {0}."),
            Map.entry(MSG_UNTEMPBAN_SUCCESS, "Removed the temporary ban for {0}."),
            Map.entry(MSG_KICK_SUCCESS, "Kicked {0}."),
            Map.entry(MSG_KICK_FAILED, "{0} could not be kicked."),
            Map.entry(MSG_TEMPKICK_SUCCESS, "Temporarily kicked {0} for {1}."),
            Map.entry(MSG_TEMPKICK_ACTIVE, "{0} already has an active temporary ban. Nothing was changed."),
            Map.entry(MSG_TEMPKICK_PROTECTED, "{0} cannot be kicked."),
            Map.entry(MSG_MUTE_SUCCESS, "Muted {0} for {1}."),
            Map.entry(MSG_MUTE_PERMANENT, "Muted {0} permanently."),
            Map.entry(MSG_GAG_SUCCESS, "Gagged {0} for {1}."),
            Map.entry(MSG_GAG_PERMANENT, "Gagged {0} permanently."),
            Map.entry(MSG_UNMUTE_SUCCESS, "Unmuted {0}."),
            Map.entry(MSG_UNGAG_SUCCESS, "Ungagged {0}."),
            Map.entry(MSG_UNMUTE_NONE, "{0} is not muted."),
            Map.entry(MSG_UNGAG_NONE, "{0} is not gagged."),
            Map.entry(MSG_MUTE_STATUS_ACTIVE, "{0} is muted."),
            Map.entry(MSG_MUTE_STATUS_INACTIVE, "{0} is not muted."),
            Map.entry(MSG_GAG_STATUS_ACTIVE, "{0} is gagged."),
            Map.entry(MSG_GAG_STATUS_INACTIVE, "{0} is not gagged."),
            Map.entry(MSG_DURATION_INVALID, "Invalid duration '{0}'. Use s, m, h, d or w (max {1})."),
            Map.entry(MSG_DURATION_REQUIRED, "This command needs a limited duration. Use /ban instead."),
            Map.entry(MSG_WARN_SUCCESS, "Warned {0}: {1} (warning #{2})."),
            Map.entry(MSG_WARN_LIST_HEADER, "Warnings for {0}: {1} total (page {2}/{3})."),
            Map.entry(MSG_WARN_LIST_LINE, "#{0} [{1}] {2} (by {3})"),
            Map.entry(MSG_WARN_LIST_EMPTY, "{0} has no warnings."),
            Map.entry(MSG_WARN_LIST_PAGE_MISSING, "Page {0} does not exist; {1} has {2} page(s) of warnings."),
            Map.entry(MSG_UNWARN_SUCCESS, "Removed warning #{0} from {1}: {2}"),
            Map.entry(MSG_UNWARN_NONE, "Warning #{0} does not exist."),
            Map.entry(MSG_FREEZE_PERMANENT, "Froze {0} permanently."),
            Map.entry(MSG_FREEZE_TIMED, "Froze {0} for {1}."),
            Map.entry(MSG_FREEZE_OFF, "Unfroze {0}."),
            Map.entry(MSG_FREEZE_NONE, "{0} is not frozen."),
            Map.entry(MSG_FREEZE_JAILED, "{0} is jailed; release the player before freezing."),
            Map.entry(MSG_JAIL_PERMANENT, "Jailed {0} permanently."),
            Map.entry(MSG_JAIL_TIMED, "Jailed {0} for {1}."),
            Map.entry(MSG_JAIL_FREEZE_LIFTED, " The active freeze was lifted."),
            Map.entry(MSG_JAIL_NONE, "{0} is not jailed."),
            Map.entry(MSG_JAIL_RELEASED, "Released {0} from jail."),
            Map.entry(MSG_JAIL_MISSING, "The jail location is not set. Use /setjail first."),
            Map.entry(MSG_JAIL_SET, "Jail location set to {0}, {1}, {2} with radius {3}."),
            Map.entry(MSG_MUTELIST_HEADER, "Active voice restrictions (page {0}):"),
            Map.entry(MSG_MUTELIST_EMPTY, "No active voice restrictions."),
            Map.entry(MSG_MUTELIST_PAGE_MISSING, "Page {0} has no active voice restrictions."),
            Map.entry(MSG_GAGLIST_HEADER, "Active text chat restrictions (page {0}):"),
            Map.entry(MSG_GAGLIST_EMPTY, "No active text chat restrictions."),
            Map.entry(MSG_GAGLIST_PAGE_MISSING, "Page {0} has no active text chat restrictions."),
            Map.entry(MSG_BANLIST_HEADER, "Banned accounts in this world (page {0}):"),
            Map.entry(MSG_BANLIST_EMPTY, "No banned accounts in this world."),
            Map.entry(MSG_BANLIST_PAGE_MISSING, "Page {0} has no banned accounts."),
            Map.entry(MSG_BANLIST_PERMANENT, "Permanent bans:"),
            Map.entry(MSG_BANLIST_TEMPORARY, "Temporary bans:"),
            Map.entry(MSG_BANLIST_PERMANENT_MORE, "More permanent bans: /banlist {0}"),
            Map.entry(MSG_BANLIST_TEMPORARY_MORE, "More temporary bans: /banlist {0}"),
            Map.entry(MSG_LIST_ENTRY, "{0} ({1})"),
            Map.entry(MSG_LIST_PERMANENT, "permanent"),
            Map.entry(MSG_LIST_MORE, "More results: /{0} {1}"),
            Map.entry(MSG_LIST_NONE, "none"),
            Map.entry(ModerationService.MSG_GAG_BLOCKED,
                    "You are muted in text chat and cannot send messages."),
            Map.entry(ModerationService.MSG_FREEZE_NOTICE, "You have been frozen by a moderator."),
            Map.entry(ModerationService.MSG_FREEZE_EXPIRED, "Your freeze has expired."),
            Map.entry(ModerationService.MSG_FREEZE_LIFTED, "Your freeze has been lifted."),
            Map.entry(ModerationService.MSG_JAIL_NOTICE, "You have been jailed by a moderator."),
            Map.entry(ModerationService.MSG_JAIL_EXPIRED, "Your jail sentence has expired."),
            Map.entry(ModerationService.MSG_JAIL_RELEASE, "You have been released from jail.")
    );

    /**
     * Prevents instantiation of the command registration utility.
     *
     * @throws UnsupportedOperationException always
     */
    private ModerationCommands() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    /**
     * Registers all moderation commands and their message defaults.
     *
     * @param book          shared command book that owns registration, permissions and messages
     * @param restrictions  restriction feature that owns the moderation runtime used by the commands
     * @throws NullPointerException if {@code book} or {@code restrictions} is {@code null}
     */
    public static void register(CommandBook book, Restrictions restrictions) {
        Objects.requireNonNull(book, "Command book cannot be null");
        Objects.requireNonNull(restrictions, "Restrictions cannot be null");

        book.messages(MESSAGES);
        CommentedConfigurationNode maximum = book.root().node(CONFIG_SECTION, CONFIG_MAX_DURATION);
        if (maximum.virtual()) {
            maximum.raw(SanctionDuration.describe(SanctionDuration.DEFAULT_MAXIMUM));
        }
        defaultConfig(book, CONFIG_WARNINGS_PER_PAGE, DEFAULT_WARNINGS_PER_PAGE);
        defaultConfig(book, CONFIG_JAIL_RADIUS, DEFAULT_JAIL_RADIUS);
        defaultConfig(book, CONFIG_FREEZE_RADIUS, DEFAULT_FREEZE_RADIUS);
        ModerationService moderation = restrictions.moderation();
        moderation.attach(book);

        book.add("ban", "permaban", "ban <user> [reason]", "survivex.ban", 0,
                context -> ban(book, context));
        book.add("tempban", "tban", "tempban <user> <duration> [reason]", "survivex.tempban", 0,
                context -> tempBan(book, moderation, context));
        book.add("unban", "pardon", "unban <user> [temp|permanent]", "survivex.unban", 0,
                context -> unban(book, moderation, context));
        book.add("kick", "eject", "kick <user> [-r] [reason]", "survivex.kick", 0,
                context -> kick(book, context));
        book.add("tempkick", "tkick", "tempkick <user> <duration> [reason]", "survivex.tempkick", 0,
                context -> tempKick(book, moderation, context));
        book.add("mute", "vmute", "mute <user> [duration|permanent] | status <user>", "survivex.mute", 0,
                context -> restrict(book, restrictions, context, true, "mute"));
        book.add("gag", "gmute", "gag <user> [duration|permanent] | status <user>", "survivex.gag", 0,
                context -> restrict(book, restrictions, context, false, "gag"));
        book.add("unmute", "unvmute", "unmute <user>", "survivex.unmute", 0,
                context -> unrestrict(book, restrictions, context, true, "unmute"));
        book.add("ungag", "ungmute", "ungag <user>", "survivex.ungag", 0,
                context -> unrestrict(book, restrictions, context, false, "ungag"));
        book.add("mutelist", "ml", "mutelist [page]", "survivex.mutelist", 0,
                context -> restrictionList(book, restrictions, context, true, "mutelist"));
        book.add("gaglist", "gl", "gaglist [page]", "survivex.gaglist", 0,
                context -> restrictionList(book, restrictions, context, false, "gaglist"));
        book.add("banlist", "bl", "banlist [page]", "survivex.banlist", 0,
                context -> banList(book, moderation, context));
        book.add("warn", "warning", "warn <user> <reason>", "survivex.warn", 0,
                context -> warn(book, moderation, context));
        book.add("unwarn", "delwarn", "unwarn <id>", "survivex.unwarn", 0,
                context -> unwarn(book, moderation, context));
        book.add("warnings", "warns", "warnings <user> [page]", "survivex.warnings", 0,
                context -> warnings(book, moderation, context));
        book.add("freeze", "frz", "freeze <user> [duration|permanent|off]", "survivex.freeze", 0,
                context -> freeze(book, moderation, context));
        book.add("setjail", "jailset", "setjail [radius]", "survivex.setjail", 0,
                context -> setJail(book, moderation, context));
        book.add("jail", "sendjail", "jail <user> [duration|permanent]", "survivex.jail", 0,
                context -> jail(book, moderation, context));
        book.add("unjail", "releasejail", "unjail <user>", "survivex.unjail", 0,
                context -> unJail(book, moderation, context));
    }

    private static String ban(CommandBook book, CommandContext context) {
        String username = context.getString(0, "").strip();
        if (username.isEmpty()) {
            return book.usage("ban");
        }
        String name = resolveUsername(username);
        ModerationResult result = ModerationActionUtils.banPlayer(name, context.joinArgs(1).strip());
        return result.success()
                ? book.text(MSG_BAN_SUCCESS, name)
                : failure(book, result);
    }

    private static String tempBan(CommandBook book, ModerationService moderation, CommandContext context) {
        String username = context.getString(0, "").strip();
        String rawDuration = context.getString(1, "").strip();
        if (username.isEmpty() || rawDuration.isEmpty()) {
            return book.usage("tempban");
        }
        if (SanctionDuration.isPermanent(rawDuration)) {
            return book.text(MSG_DURATION_REQUIRED);
        }
        Duration maximum = maximumDuration(book);
        Optional<Duration> duration = SanctionDuration.parse(rawDuration, maximum);
        if (duration.isEmpty()) {
            return book.text(MSG_DURATION_INVALID, rawDuration, SanctionDuration.describe(maximum));
        }
        String name = resolveUsername(username);
        String reason = context.joinArgs(2).strip();
        ModerationResult result = TemporaryModerationUtils.banPlayer(name, reason, duration.get());
        if (!result.success()) {
            return failure(book, result);
        }
        indexTemporaryBan(moderation, name);
        return book.text(MSG_TEMPBAN_SUCCESS, name, SanctionDuration.describe(duration.get()));
    }

    private static String unban(CommandBook book, ModerationService moderation, CommandContext context) {
        String username = context.getString(0, "").strip();
        if (username.isEmpty() || context.length() > 2) {
            return book.usage("unban");
        }
        String name = resolveUsername(username);
        String mode = context.getString(1, "").strip().toLowerCase(Locale.ROOT);
        boolean temporary;
        if (mode.isEmpty()) {
            temporary = TemporaryModerationUtils.isTemporarilyBanned(name);
        } else if ("temp".equals(mode) || "temporary".equals(mode)) {
            temporary = true;
        } else if ("perm".equals(mode) || "permanent".equals(mode)) {
            temporary = false;
        } else {
            return book.usage("unban");
        }

        ModerationResult result = temporary
                ? TemporaryModerationUtils.unbanPlayer(name)
                : ModerationActionUtils.unbanPlayer(name);
        if (!result.success()) {
            return failure(book, result);
        }
        if (temporary) {
            dropTemporaryBan(moderation, name);
        }
        return temporary
                ? book.text(MSG_UNTEMPBAN_SUCCESS, name)
                : book.text(MSG_UNBAN_SUCCESS, name);
    }

    private static String kick(CommandBook book, CommandContext context) {
        String username = context.getString(0, "").strip();
        if (username.isEmpty()) {
            return book.usage("kick");
        }
        IsoPlayer target = Accounts.online(username).orElse(null);
        if (target == null) {
            return book.text(NOT_FOUND, username);
        }
        // The command book owns the native KickUser permission. The stock action still refuses
        // protected roles, but console and RCON must never be limited by that protection.
        int reasonIndex = "-r".equalsIgnoreCase(context.getString(1, "")) ? 2 : 1;
        String reason = context.joinArgs(reasonIndex).strip();
        String name = target.getUsername();
        boolean kicked = ModerationActionUtils.kickPlayer(target, reason)
                || (context.source().isConsole() && kickFromConsole(target, reason, context.senderName()));
        return kicked
                ? book.text(MSG_KICK_SUCCESS, name)
                : book.text(MSG_KICK_FAILED, name);
    }

    private static String tempKick(CommandBook book, ModerationService moderation, CommandContext context) {
        String username = context.getString(0, "").strip();
        String rawDuration = context.getString(1, "").strip();
        if (username.isEmpty() || rawDuration.isEmpty()) {
            return book.usage("tempkick");
        }
        IsoPlayer target = Accounts.online(username).orElse(null);
        if (target == null) {
            return book.text(NOT_FOUND, username);
        }
        // Console and RCON bypass the target protection: they must never be limited.
        if (!context.source().isConsole() && isKickProtected(target)) {
            return book.text(MSG_TEMPKICK_PROTECTED, target.getUsername());
        }
        String name = target.getUsername();
        if (TemporaryModerationUtils.isTemporarilyBanned(name)) {
            return book.text(MSG_TEMPKICK_ACTIVE, name);
        }
        if (SanctionDuration.isPermanent(rawDuration)) {
            return book.text(MSG_DURATION_REQUIRED);
        }
        Duration maximum = maximumDuration(book);
        Optional<Duration> duration = SanctionDuration.parse(rawDuration, maximum);
        if (duration.isEmpty()) {
            return book.text(MSG_DURATION_INVALID, rawDuration, SanctionDuration.describe(maximum));
        }

        // A temporary ban persists before the connection is dropped, so the kick and the rejoin
        // block are applied together and a failed write cannot kick without a sanction.
        String reason = context.joinArgs(2).strip();
        ModerationResult result = TemporaryModerationUtils.banPlayer(name, reason, duration.get());
        if (!result.success()) {
            return failure(book, result);
        }
        indexTemporaryBan(moderation, name);
        return book.text(MSG_TEMPKICK_SUCCESS, name, SanctionDuration.describe(duration.get()));
    }

    private static String restrict(CommandBook book, Restrictions restrictions, CommandContext context,
                                   boolean voice, String command) {
        String first = context.getString(0, "").strip();
        if (first.isEmpty() || context.length() > 2) {
            return book.usage(command);
        }
        if ("status".equalsIgnoreCase(first)) {
            String username = resolveUsername(context.getString(1, "").strip());
            if (username.isEmpty()) {
                return book.usage(command);
            }
            boolean active = restrictions.active(username, voice, System.currentTimeMillis());
            return book.text(voice ? activeStatus(active) : gagStatus(active), username);
        }

        String username = resolveUsername(first);
        String rawDuration = context.getString(1, "").strip();
        if (context.length() == 2 && rawDuration.isEmpty()) {
            return book.usage(command);
        }
        if (rawDuration.isEmpty() || SanctionDuration.isPermanent(rawDuration)) {
            restrictions.set(username, voice, SanctionDuration.PERMANENT_EXPIRY);
            return book.text(voice ? MSG_MUTE_PERMANENT : MSG_GAG_PERMANENT, username);
        }

        Duration maximum = maximumDuration(book);
        Optional<Duration> duration = SanctionDuration.parse(rawDuration, maximum);
        if (duration.isEmpty()) {
            return book.text(MSG_DURATION_INVALID, rawDuration, SanctionDuration.describe(maximum));
        }
        OptionalLong expiresAt = expiresAt(duration.get());
        if (expiresAt.isEmpty()) {
            return book.text(MSG_DURATION_INVALID, rawDuration, SanctionDuration.describe(maximum));
        }
        // An unchanged deadline is already the requested restriction, so set() being false is not an
        // error; a temporary deadline differs on almost every invocation.
        restrictions.set(username, voice, expiresAt.getAsLong());
        return book.text(voice ? MSG_MUTE_SUCCESS : MSG_GAG_SUCCESS,
                username, SanctionDuration.describe(duration.get()));
    }

    private static String unrestrict(CommandBook book, Restrictions restrictions, CommandContext context,
                                     boolean voice, String command) {
        String username = resolveUsername(context.getString(0, "").strip());
        if (context.length() != 1 || username.isEmpty()) {
            return book.usage(command);
        }
        if (restrictions.remove(username, voice)) {
            return book.text(voice ? MSG_UNMUTE_SUCCESS : MSG_UNGAG_SUCCESS, username);
        }
        return book.text(voice ? MSG_UNMUTE_NONE : MSG_UNGAG_NONE, username);
    }

    /**
     * Lists one page of active voice or text chat restrictions.
     * <p>
     * A page contains at most {@link #PAGE_SIZE} entries ordered by account key, and an expired
     * restriction is never shown. The first page reports an empty channel, while a later missing page
     * reports that the page does not exist.
     *
     * @param book         command book that owns registration and messages
     * @param restrictions restriction feature that owns the stored deadlines
     * @param context      execution context with the optional page argument
     * @param voice        {@code true} for the voice channel, {@code false} for text chat
     * @param command      primary command name used for usage and paging hints
     * @return formatted page, empty-channel or usage reply
     */
    private static String restrictionList(CommandBook book, Restrictions restrictions, CommandContext context,
                                          boolean voice, String command) {
        if (context.length() > 1) {
            return book.usage(command);
        }
        int page = 1;
        if (context.length() == 1) {
            page = parsePage(context.getString(0, "").strip());
            if (page < 1) {
                return book.usage(command);
            }
        }
        long now = System.currentTimeMillis();
        Restrictions.RestrictionPage result = restrictions.restrictionPage(voice, page, PAGE_SIZE, now);
        if (result.entries().isEmpty()) {
            return page == 1
                    ? book.text(voice ? MSG_MUTELIST_EMPTY : MSG_GAGLIST_EMPTY)
                    : book.text(voice ? MSG_MUTELIST_PAGE_MISSING : MSG_GAGLIST_PAGE_MISSING, page);
        }
        StringBuilder reply = new StringBuilder(book.text(
                voice ? MSG_MUTELIST_HEADER : MSG_GAGLIST_HEADER, page));
        for (Restrictions.Restriction restriction : result.entries()) {
            long expiresAt = restriction.expiresAt();
            Object status = expiresAt == SanctionDuration.PERMANENT_EXPIRY
                    ? book.fragment(MSG_LIST_PERMANENT)
                    : SanctionDuration.remaining(now, expiresAt);
            reply.append('\n').append(book.text(MSG_LIST_ENTRY, restriction.account(), status));
        }
        if (result.more()) {
            reply.append('\n').append(book.text(MSG_LIST_MORE, command, page + 1));
        }
        return reply.toString();
    }

    /**
     * Lists one page of banned accounts of the current world in two sections.
     * <p>
     * The permanent section is read from the world whitelist, which the game ban sets to the banned
     * role. The temporary section is read from the SurviveX index of bans issued by {@code /tempban}
     * and {@code /tempkick}, because the temporary moderation utility keeps its bans outside the
     * whitelist and cannot enumerate them. Every indexed ban is verified against the utility before
     * it is shown, so a lifted or already expired ban is skipped; when that empties a page whose index
     * still reports a further page, the sections stay visible so the next-page hint is kept. Each
     * section holds at most {@link #PAGE_SIZE} entries for the requested page number, and the
     * whitelist is read only when this handler runs.
     *
     * @param book       command book that owns registration and messages
     * @param moderation moderation runtime that owns the temporary ban index
     * @param context    execution context with the optional page argument
     * @return formatted page, empty-world or usage reply
     */
    private static String banList(CommandBook book, ModerationService moderation, CommandContext context) {
        if (context.length() > 1) {
            return book.usage("banlist");
        }
        int page = 1;
        if (context.length() == 1) {
            page = parsePage(context.getString(0, "").strip());
            if (page < 1) {
                return book.usage("banlist");
            }
        }
        long now = System.currentTimeMillis();
        List<String> whitelistBans = bannedAccounts(page);
        boolean morePermanent = whitelistBans.size() > PAGE_SIZE;
        ModerationStore.TemporaryBanPage indexed = moderation.temporaryBans(page, PAGE_SIZE, now);
        List<String> permanent = new ArrayList<>();
        for (int index = 0; index < whitelistBans.size() && index < PAGE_SIZE; index++) {
            permanent.add(book.text(MSG_LIST_ENTRY, whitelistBans.get(index),
                    book.fragment(MSG_LIST_PERMANENT)));
        }
        List<String> temporary = new ArrayList<>();
        for (ModerationStore.TemporaryBan ban : indexed.bans()) {
            String remaining = remainingBan(ban.account(), now);
            if (remaining != null) {
                temporary.add(book.text(MSG_LIST_ENTRY, ban.account(), remaining));
            }
        }
        if (permanent.isEmpty() && temporary.isEmpty() && !indexed.more()) {
            return page == 1
                    ? book.text(MSG_BANLIST_EMPTY)
                    : book.text(MSG_BANLIST_PAGE_MISSING, page);
        }
        StringBuilder reply = new StringBuilder(book.text(MSG_BANLIST_HEADER, page));
        reply.append('\n').append(book.text(MSG_BANLIST_PERMANENT));
        appendEntries(reply, permanent, book.text(MSG_LIST_NONE));
        if (morePermanent) {
            reply.append('\n').append(book.text(MSG_BANLIST_PERMANENT_MORE, page + 1));
        }
        reply.append('\n').append(book.text(MSG_BANLIST_TEMPORARY));
        appendEntries(reply, temporary, book.text(MSG_LIST_NONE));
        if (indexed.more()) {
            reply.append('\n').append(book.text(MSG_BANLIST_TEMPORARY_MORE, page + 1));
        }
        return reply.toString();
    }

    /**
     * Reads one page of permanently banned account names of the current world.
     * <p>
     * One extra name is selected to report whether a further page exists. The query is executed
     * through the game database, so it is called only from the ban list command while the game runs.
     *
     * @param page one-based page number
     * @return up to {@link #PAGE_SIZE} names plus one marker row when more bans follow
     */
    private static List<String> bannedAccounts(final int page) {
        String world = Core.gameSaveWorld();
        int bannedRole = Roles.getDefaultForBanned().getId();
        return Databases.game().query(SELECT_BANNED, row -> row.getString("username"), world,
                bannedRole, PAGE_SIZE + 1, (long) (page - 1) * PAGE_SIZE);
    }

    /**
     * Verifies an indexed temporary ban against the temporary moderation utility.
     * <p>
     * The utility is authoritative: a ban it no longer reports, or one whose expiration has passed,
     * is hidden instead of being listed from the index.
     *
     * @param username account name recorded in the ban index
     * @param now      current time in epoch milliseconds
     * @return formatted remaining time, or {@code null} when the ban is gone, expired or unreadable
     */
    private static String remainingBan(final String username, final long now) {
        try {
            Optional<Instant> expiration = TemporaryModerationUtils.getBanExpiration(username);
            if (expiration.isEmpty() || expiration.get().toEpochMilli() <= now) {
                return null;
            }
            return SanctionDuration.remaining(now, expiration.get().toEpochMilli());
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not verify the temporary ban of '{}'; it is not listed", username, ex);
            return null;
        }
    }

    private static void appendEntries(StringBuilder reply, List<String> entries, String none) {
        if (entries.isEmpty()) {
            reply.append('\n').append(none);
            return;
        }
        for (String entry : entries) {
            reply.append('\n').append(entry);
        }
    }

    /**
     * Adds an applied temporary ban to the ban list index.
     * <p>
     * The sanction is already committed, so a failed index write is logged and never reported as a
     * failed sanction: the index is derived state used by the listing only.
     *
     * @param moderation moderation runtime that owns the temporary ban index
     * @param username   account name of the banned player
     */
    private static void indexTemporaryBan(ModerationService moderation, String username) {
        Optional<Instant> expiration;
        try {
            expiration = TemporaryModerationUtils.getBanExpiration(username);
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not read the expiration of the temporary ban of '{}'; "
                    + "the ban is not listed", username, ex);
            return;
        }
        if (expiration.isEmpty()) {
            LOGGER.debug("Temporary ban of '{}' reports no expiration; the ban is not listed", username);
            return;
        }
        try {
            moderation.indexTemporaryBan(username, expiration.get());
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not index the temporary ban of '{}'; the sanction itself was applied",
                    username, ex);
        }
    }

    /**
     * Removes a lifted temporary ban from the ban list index.
     *
     * @param moderation moderation runtime that owns the temporary ban index
     * @param username   account name whose temporary ban was lifted
     */
    private static void dropTemporaryBan(ModerationService moderation, String username) {
        try {
            moderation.dropTemporaryBan(username);
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not remove '{}' from the ban list index; the ban itself was lifted",
                    username, ex);
        }
    }

    private static String warn(CommandBook book, ModerationService moderation, CommandContext context) {
        String username = context.getString(0, "").strip();
        if (username.isEmpty() || context.length() < 2) {
            return book.usage("warn");
        }
        String reason = context.joinArgs(1).strip();
        if (reason.isEmpty()) {
            return book.usage("warn");
        }
        String name = resolveUsername(username);
        long issuedAt = System.currentTimeMillis();
        long id = moderation.warn(name, reason, context.senderName(), issuedAt);
        return book.text(MSG_WARN_SUCCESS, name, reason, id);
    }

    private static String unwarn(CommandBook book, ModerationService moderation, CommandContext context) {
        String rawId = context.getString(0, "").strip();
        if (context.length() != 1 || rawId.isEmpty()) {
            return book.usage("unwarn");
        }
        long id;
        try {
            id = Long.parseLong(rawId);
        } catch (NumberFormatException ex) {
            LOGGER.debug("Invalid warning id '{}': {}", rawId, ex.getMessage());
            return book.usage("unwarn");
        }
        if (id <= 0L) {
            return book.usage("unwarn");
        }
        Optional<ModerationStore.Warning> removed = moderation.unwarn(id);
        if (removed.isEmpty()) {
            return book.text(MSG_UNWARN_NONE, id);
        }
        ModerationStore.Warning warning = removed.get();
        return book.text(MSG_UNWARN_SUCCESS, warning.id(), warning.account(), warning.reason());
    }

    private static String warnings(CommandBook book, ModerationService moderation, CommandContext context) {
        String username = context.getString(0, "").strip();
        if (username.isEmpty() || context.length() > 2) {
            return book.usage("warnings");
        }
        int page = 1;
        if (context.length() == 2) {
            page = parsePage(context.getString(1, "").strip());
            if (page < 1) {
                return book.usage("warnings");
            }
        }
        String name = resolveUsername(username);
        ModerationStore.WarningPage result = moderation.warnings(name, page, warningsPerPage(book));
        if (result.total() == 0) {
            return book.text(MSG_WARN_LIST_EMPTY, name);
        }
        if (result.warnings().isEmpty()) {
            return book.text(MSG_WARN_LIST_PAGE_MISSING, result.page(), name, result.pageCount());
        }
        StringBuilder reply = new StringBuilder(book.text(MSG_WARN_LIST_HEADER, name, result.total(),
                result.page(), result.pageCount()));
        for (ModerationStore.Warning warning : result.warnings()) {
            reply.append('\n').append(book.text(MSG_WARN_LIST_LINE, warning.id(),
                    formatTimestamp(warning.issuedAt()), warning.reason(), warning.issuedBy()));
        }
        return reply.toString();
    }

    private static String freeze(CommandBook book, ModerationService moderation, CommandContext context) {
        String username = context.getString(0, "").strip();
        if (username.isEmpty() || context.length() > 2) {
            return book.usage("freeze");
        }
        IsoPlayer target = Accounts.online(username).orElse(null);
        if (target == null) {
            return book.text(NOT_FOUND, username);
        }
        String name = target.getUsername();
        String rawDuration = context.getString(1, "").strip();
        if (isOff(rawDuration)) {
            return moderation.unfreeze(name)
                    ? book.text(MSG_FREEZE_OFF, name)
                    : book.text(MSG_FREEZE_NONE, name);
        }
        if (moderation.isJailed(name)) {
            return book.text(MSG_FREEZE_JAILED, name);
        }
        Optional<Duration> duration = limitedDuration(book, rawDuration);
        if (duration == null) {
            return book.text(MSG_DURATION_INVALID, rawDuration,
                    SanctionDuration.describe(maximumDuration(book)));
        }
        long expiresAt = expiresAt(duration);
        if (expiresAt == Long.MIN_VALUE) {
            return book.text(MSG_DURATION_INVALID, rawDuration,
                    SanctionDuration.describe(maximumDuration(book)));
        }
        if (!moderation.freeze(target, expiresAt)) {
            return book.text(MSG_FREEZE_JAILED, name);
        }
        return duration.isEmpty()
                ? book.text(MSG_FREEZE_PERMANENT, name)
                : book.text(MSG_FREEZE_TIMED, name, SanctionDuration.describe(duration.get()));
    }

    private static String setJail(CommandBook book, ModerationService moderation, CommandContext context) {
        IsoPlayer player = context.player();
        if (player == null) {
            return book.text("player-only");
        }
        if (context.length() > 1) {
            return book.usage("setjail");
        }
        double radius = moderation.preferredJailRadius();
        String rawRadius = context.getString(0, "").strip();
        if (!rawRadius.isEmpty()) {
            Double parsed = parseRadius(rawRadius);
            if (parsed == null) {
                return book.usage("setjail");
            }
            radius = parsed;
        }
        ModerationStore.Location anchor = new ModerationStore.Location(player.getX(), player.getY(),
                player.getZ());
        moderation.setJail(anchor, radius);
        return book.text(MSG_JAIL_SET, Math.round(anchor.x()), Math.round(anchor.y()),
                Math.round(anchor.z()), formatRadius(radius));
    }

    private static String jail(CommandBook book, ModerationService moderation, CommandContext context) {
        String username = context.getString(0, "").strip();
        if (username.isEmpty() || context.length() > 2) {
            return book.usage("jail");
        }
        IsoPlayer target = Accounts.online(username).orElse(null);
        if (target == null) {
            return book.text(NOT_FOUND, username);
        }
        if (moderation.jailLocation().isEmpty()) {
            return book.text(MSG_JAIL_MISSING);
        }
        String name = target.getUsername();
        String rawDuration = context.getString(1, "").strip();
        Optional<Duration> duration = limitedDuration(book, rawDuration);
        if (duration == null) {
            return book.text(MSG_DURATION_INVALID, rawDuration,
                    SanctionDuration.describe(maximumDuration(book)));
        }
        long expiresAt = expiresAt(duration);
        if (expiresAt == Long.MIN_VALUE) {
            return book.text(MSG_DURATION_INVALID, rawDuration,
                    SanctionDuration.describe(maximumDuration(book)));
        }
        boolean freezeLifted = moderation.jail(target, expiresAt);
        String reply = duration.isEmpty()
                ? book.text(MSG_JAIL_PERMANENT, name)
                : book.text(MSG_JAIL_TIMED, name, SanctionDuration.describe(duration.get()));
        return freezeLifted ? reply + book.text(MSG_JAIL_FREEZE_LIFTED) : reply;
    }

    private static String unJail(CommandBook book, ModerationService moderation, CommandContext context) {
        String username = context.getString(0, "").strip();
        if (context.length() != 1 || username.isEmpty()) {
            return book.usage("unjail");
        }
        String name = resolveUsername(username);
        return moderation.unjail(name)
                ? book.text(MSG_JAIL_RELEASED, name)
                : book.text(MSG_JAIL_NONE, name);
    }

    /**
     * Parses an optional limited duration.
     * <p>
     * An empty value or a permanent marker becomes an empty optional and denotes a permanent
     * restriction. {@code null} is returned when the value is malformed or exceeds the maximum.
     *
     * @param book        command book that stores the configured maximum
     * @param rawDuration user-supplied duration text
     * @return empty for a permanent restriction, parsed duration for a limited one, or {@code null}
     *         when the value is invalid
     */
    private static Optional<Duration> limitedDuration(CommandBook book, String rawDuration) {
        if (rawDuration.isEmpty() || SanctionDuration.isPermanent(rawDuration)) {
            return Optional.empty();
        }
        Optional<Duration> parsed = SanctionDuration.parse(rawDuration, maximumDuration(book));
        return parsed.isPresent() ? parsed : null;
    }

    private static long expiresAt(Optional<Duration> duration) {
        if (duration.isEmpty()) {
            return SanctionDuration.PERMANENT_EXPIRY;
        }
        return expiresAt(duration.get()).orElse(Long.MIN_VALUE);
    }

    private static void defaultConfig(CommandBook book, String key, Object value) {
        CommentedConfigurationNode node = book.root().node(CONFIG_SECTION, key);
        if (node.virtual()) {
            node.raw(value);
        }
    }

    private static int warningsPerPage(CommandBook book) {
        Object raw;
        try {
            raw = book.root().node(CONFIG_SECTION, CONFIG_WARNINGS_PER_PAGE).raw();
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not read {}.{}, using {}", CONFIG_SECTION, CONFIG_WARNINGS_PER_PAGE,
                    DEFAULT_WARNINGS_PER_PAGE, ex);
            return DEFAULT_WARNINGS_PER_PAGE;
        }
        if (raw instanceof Number number) {
            int value = number.intValue();
            if (value >= 1 && value <= MAXIMUM_WARNINGS_PER_PAGE) {
                return value;
            }
        }
        if (raw != null) {
            LOGGER.warn("Invalid {}.{} value '{}', using {}", CONFIG_SECTION, CONFIG_WARNINGS_PER_PAGE,
                    raw, DEFAULT_WARNINGS_PER_PAGE);
        }
        return DEFAULT_WARNINGS_PER_PAGE;
    }

    private static int parsePage(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException ex) {
            LOGGER.debug("Invalid page number '{}': {}", raw, ex.getMessage());
            return -1;
        }
    }

    private static Double parseRadius(String raw) {
        try {
            double value = Double.parseDouble(raw);
            if (Double.isFinite(value) && value >= MINIMUM_JAIL_RADIUS && value <= MAXIMUM_JAIL_RADIUS) {
                return value;
            }
        } catch (NumberFormatException ex) {
            LOGGER.debug("Invalid jail radius '{}': {}", raw, ex.getMessage());
        }
        return null;
    }

    private static boolean isOff(String raw) {
        return "off".equalsIgnoreCase(raw)
                || "remove".equalsIgnoreCase(raw)
                || "none".equalsIgnoreCase(raw);
    }

    private static String formatTimestamp(long epochMillis) {
        return Instant.ofEpochMilli(epochMillis).toString();
    }

    private static String formatRadius(double radius) {
        if (radius == Math.rint(radius)) {
            return Long.toString((long) radius);
        }
        return String.format(Locale.ROOT, "%.1f", radius);
    }

    private static String failure(CommandBook book, ModerationResult result) {
        LOGGER.warn("Moderation action did not complete: {}", result.message());
        return book.text(FAILED);
    }

    /**
     * Kicks a player without the user protection check on behalf of the console or RCON.
     * <p>
     * The stock action refuses slots with {@link Capability#CantBeKickedByUser}, so the console and
     * RCON use this unchecked path instead. The audit trail of the stock action is preserved, and
     * {@code false} is reported when the server is inactive or the player has no connection, because
     * no session can be terminated then.
     *
     * @param target   online player to disconnect
     * @param reason   reason shown to the player, possibly empty
     * @param issuedBy sender name of the console or RCON command, recorded in the audit trail
     * @return {@code true} if the kick was dispatched to the connection
     */
    private static boolean kickFromConsole(IsoPlayer target, String reason, String issuedBy) {
        if (!GameServer.server) {
            return false;
        }
        UdpConnection connection = PlayerLookupUtils.getConnection(target).orElse(null);
        if (connection == null) {
            return false;
        }
        String username = target.getUsername();
        auditKick(username, reason, issuedBy);
        GameServer.kick(connection, reason.isEmpty() ? "UI_Policy_Kick" : "UI_Policy_KickReason",
                reason.isEmpty() ? null : reason);
        ServerConnectionEventDispatcher.requestKick(connection, username,
                () -> connection.forceDisconnect("avrix-kick"));
        return true;
    }

    /**
     * Records an unchecked console kick in the server log and the world user log.
     * <p>
     * A failing user log is logged and never cancels the kick, because the session is already
     * allowed to be terminated.
     *
     * @param username account name of the kicked player
     * @param reason   reason shown to the player, possibly empty
     * @param issuedBy sender name of the console or RCON command
     */
    private static void auditKick(String username, String reason, String issuedBy) {
        LOGGER.info("Kicked '{}' by '{}': {}", username, issuedBy, reason.isEmpty() ? "no reason" : reason);
        try {
            if (ServerWorldDatabase.instance != null) {
                ServerWorldDatabase.instance.addUserlog(username, Userlog.UserlogType.Kicked, reason,
                        issuedBy, 1);
            }
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not write the kick audit log for '{}'", username, ex);
        }
    }

    private static boolean isKickProtected(IsoPlayer target) {
        Role role = target.getRole();
        if (role != null && role.hasCapability(Capability.CantBeKickedByUser)) {
            return true;
        }
        Role connectionRole = PlayerLookupUtils.getConnection(target)
                .map(connection -> connection.getRole())
                .orElse(null);
        return connectionRole != null && connectionRole.hasCapability(Capability.CantBeKickedByUser);
    }

    private static String resolveUsername(String input) {
        IsoPlayer online = Accounts.online(input).orElse(null);
        return online == null ? input : online.getUsername();
    }

    private static OptionalLong expiresAt(Duration duration) {
        try {
            return OptionalLong.of(Math.addExact(System.currentTimeMillis(), duration.toMillis()));
        } catch (ArithmeticException ex) {
            return OptionalLong.empty();
        }
    }

    private static Duration maximumDuration(CommandBook book) {
        Object raw;
        try {
            raw = book.root().node(CONFIG_SECTION, CONFIG_MAX_DURATION).raw();
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not read {}.{}, using {}", CONFIG_SECTION, CONFIG_MAX_DURATION,
                    SanctionDuration.DEFAULT_MAXIMUM, ex);
            return SanctionDuration.DEFAULT_MAXIMUM;
        }
        if (raw == null) {
            return SanctionDuration.DEFAULT_MAXIMUM;
        }
        Duration maximum = readMaximum(raw);
        if (maximum == null) {
            LOGGER.warn("Invalid {}.{} value '{}', using {}", CONFIG_SECTION, CONFIG_MAX_DURATION, raw,
                    SanctionDuration.DEFAULT_MAXIMUM);
            return SanctionDuration.DEFAULT_MAXIMUM;
        }
        return maximum;
    }

    private static Duration readMaximum(Object raw) {
        if (raw instanceof Number number) {
            long seconds = number.longValue();
            if (seconds <= 0L || seconds > CONFIG_MAXIMUM.getSeconds()) {
                return null;
            }
            return Duration.ofSeconds(seconds);
        }
        return SanctionDuration.parse(String.valueOf(raw), CONFIG_MAXIMUM).orElse(null);
    }

    private static String activeStatus(boolean active) {
        return active ? MSG_MUTE_STATUS_ACTIVE : MSG_MUTE_STATUS_INACTIVE;
    }

    private static String gagStatus(boolean active) {
        return active ? MSG_GAG_STATUS_ACTIVE : MSG_GAG_STATUS_INACTIVE;
    }
}
