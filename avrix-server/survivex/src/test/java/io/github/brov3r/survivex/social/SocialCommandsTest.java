package io.github.brov3r.survivex.social;

import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static io.github.brov3r.survivex.command.PlainMessages.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Registers the social commands through the real Avrix command manager and exercises the console
 * paths that do not need a live player or game world.
 */
@DisplayName("Social command registration")
class SocialCommandsTest {

    private static final CommandSource CONSOLE = CommandSource.serverConsole();

    private Object owner;
    private CommandBook book;

    @BeforeEach
    void registerCommands() {
        owner = new Object();
        book = new CommandBook(owner, CommentedConfigurationNode.root());
        SocialCommands.register(book);
    }

    @AfterEach
    void releaseCommands() {
        CommandManager.unregisterAll(owner);
    }

    @Test
    @DisplayName("Registers commands, aliases, permissions, cooldowns and help")
    void registersCommandsWithMetadata() {
        assertDescriptor("staff", "staffonline", "survivex.staff", 5L,
                "Lists visible staff members who are online.");
        assertDescriptor("helpop", "staffhelp", "survivex.helpop", 60L,
                "Sends a help request to every online staff member.");
        assertDescriptor("vote", "castvote", "survivex.vote", 5L,
                "Casts your yes or no vote in the active poll.");
        assertDescriptor("poll", "voting", "survivex.poll", 0L,
                "Shows, starts or cancels the server poll.");

        assertEquals("poll [start <seconds> <question>|cancel]",
                book.root().node("commands", "poll", "usage").raw());
        assertFalse(book.root().node("messages", "social-vote-none").virtual());
        assertFalse(book.root().node("messages", "social-poll-alert-closed").virtual());
        assertEquals("<color:#FFD479>Vote with /vote yes or /vote no.</color>",
                book.root().node("messages", "social-poll-vote-hint").getString());
    }

    @Test
    @DisplayName("Reports idle poll status and an idle cancellation")
    void reportsIdlePollState() {
        assertEquals(plain(book.text("social-poll-idle")),
                CommandManager.dispatchCommand("poll", CONSOLE));
        assertEquals(plain(book.text("social-poll-idle")),
                CommandManager.dispatchCommand("poll status", CONSOLE));
        assertEquals(plain(book.text("social-poll-cancel-idle")),
                CommandManager.dispatchCommand("poll cancel", CONSOLE));
    }

    @Test
    @DisplayName("Rejects malformed poll starts without creating a poll")
    void rejectsMalformedPollStarts() {
        String usage = plain(book.text("social-poll-usage", book.syntax("poll")));
        assertEquals(usage, CommandManager.dispatchCommand("poll start 30", CONSOLE));
        assertEquals(plain(book.text("social-poll-invalid-seconds", Poll.MIN_SECONDS, Poll.MAX_SECONDS)),
                CommandManager.dispatchCommand("poll start 5 question", CONSOLE));
        assertEquals(plain(book.text("social-poll-invalid-question", Poll.MIN_QUESTION_LENGTH,
                        Poll.MAX_QUESTION_LENGTH)),
                CommandManager.dispatchCommand("poll start 30 hi", CONSOLE));
        assertEquals(usage, CommandManager.dispatchCommand("poll restart", CONSOLE));
        assertEquals(plain(book.text("social-poll-idle")), CommandManager.dispatchCommand("poll", CONSOLE));
    }

    @Test
    @DisplayName("Appends the vote hint to legacy poll start templates")
    void appendsVoteHintToLegacyPollStartTemplates() {
        String hint = "<color:#FFD479>Vote with /vote yes or /vote no.</color>";
        book.root().node("messages", "social-poll-alert-start").raw("Legacy alert {0}s: {1}");
        book.root().node("messages", "social-poll-started").raw("Legacy reply {0}s: {1}");

        assertEquals("Legacy alert 30s: \uFF1Cb\uFF1EQuestion?\n" + hint,
                SocialCommands.pollStartMessage(book, "social-poll-alert-start", 30, "<b>Question?"));
        assertEquals("Legacy reply 30s: \uFF1Cb\uFF1EQuestion?\n" + hint,
                SocialCommands.pollStartMessage(book, "social-poll-started", 30, "<b>Question?"));
    }

    @Test
    @DisplayName("Refuses to start a poll when voting is disabled")
    void refusesPollStartWhenVotingIsDisabled() {
        CommandManager.unregisterAll(owner);
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("commands", "vote", "enabled").raw(false);
        CommandBook disabledBook = new CommandBook(owner, root);
        SocialCommands.register(disabledBook);

        assertEquals("The /vote command is disabled, so a poll cannot be started.",
                CommandManager.dispatchCommand("poll start 30 Is this allowed?", CONSOLE));
        assertEquals(plain(disabledBook.text("social-poll-idle")),
                CommandManager.dispatchCommand("poll", CONSOLE));
    }

    @Test
    @DisplayName("Requires a player for help requests and votes")
    void requiresPlayerForHelpAndVotes() {
        String helpUsage = plain(book.text("social-helpop-usage", book.syntax("helpop")));
        assertEquals(helpUsage, CommandManager.dispatchCommand("helpop", CONSOLE));
        assertEquals(plain(book.text("player-only")),
                CommandManager.dispatchCommand("helpop hello", CONSOLE));

        String voteUsage = plain(book.text("social-vote-usage", book.syntax("vote")));
        assertEquals(voteUsage, CommandManager.dispatchCommand("vote", CONSOLE));
        assertEquals(voteUsage, CommandManager.dispatchCommand("vote maybe", CONSOLE));
        assertEquals(plain(book.text("player-only")),
                CommandManager.dispatchCommand("vote yes", CONSOLE));
    }

    @Test
    @DisplayName("Keeps the staff listing usage guarded")
    void keepsStaffUsageGuarded() {
        assertEquals(plain(book.text("social-staff-usage", book.syntax("staff"))),
                CommandManager.dispatchCommand("staff extra", CONSOLE));
    }

    @Test
    @DisplayName("Formats the visible staff list and escapes untrusted names")
    void formatsAndEscapesStaffNames() {
        assertEquals(book.text("social-staff-empty"), SocialCommands.staffList(book, List.of()));

        String listing = SocialCommands.staffList(book, List.of("Alice", "<Admin>"));
        assertTrue(listing.startsWith(book.text("social-staff-header", 2)), listing);
        assertTrue(listing.contains(book.text("social-staff-entry", "Alice")), listing);
        assertTrue(listing.contains("\uFF1CAdmin\uFF1E"), listing);
        assertFalse(listing.contains("<Admin>"), listing);
    }

    @Test
    @DisplayName("Normalizes help requests and enforces their length")
    void normalizesHelpRequests() {
        assertTrue(SocialCommands.normalizeHelpRequest(null).isEmpty());
        assertTrue(SocialCommands.normalizeHelpRequest("   ").isEmpty());
        assertEquals(Optional.of("I need help"),
                SocialCommands.normalizeHelpRequest("  I need help  "));
        assertTrue(SocialCommands.normalizeHelpRequest(
                "x".repeat(SocialCommands.MAX_HELP_LENGTH + 1)).isEmpty());
        assertEquals(SocialCommands.MAX_HELP_LENGTH,
                SocialCommands.normalizeHelpRequest("x".repeat(SocialCommands.MAX_HELP_LENGTH))
                        .orElseThrow().length());
    }

    private static void assertDescriptor(String name, String alias, String permission, long cooldown,
                                         String help) {
        CommandDescriptor descriptor = CommandManager.getDescriptor(name);
        assertNotNull(descriptor, "Command is not registered: " + name);
        assertEquals(Set.of(alias), descriptor.aliases(), "Unexpected aliases for: " + name);
        assertEquals(List.of(permission), descriptor.permissions(), "Unexpected permissions for: " + name);
        assertEquals(cooldown, descriptor.cooldown(), "Unexpected cooldown for: " + name);
        assertEquals(TimeUnit.SECONDS, descriptor.cooldownUnit(), "Unexpected cooldown unit for: " + name);
        assertEquals(help, descriptor.description(), "Unexpected help for: " + name);
        CommandDescriptor aliasDescriptor = CommandManager.getDescriptor(alias);
        assertNotNull(aliasDescriptor, "Alias is not registered: " + alias);
        assertEquals(name, aliasDescriptor.name(), "Alias belongs to another command: " + alias);
    }
}
