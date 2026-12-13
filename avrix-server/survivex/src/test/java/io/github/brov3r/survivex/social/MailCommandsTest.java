package io.github.brov3r.survivex.social;

import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.config.Config;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.EventManager;
import io.github.brov3r.survivex.DatabaseTest;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static io.github.brov3r.survivex.command.PlainMessages.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers mailbox registration, storage isolation, page size, the per-recipient limit, read state
 * and persistence across a reopened database.
 */
@DisplayName("Personal mailbox")
class MailCommandsTest extends DatabaseTest {

    private static final CommandSource CONSOLE = CommandSource.serverConsole();
    private static final String HELP =
            "Sends, reads and deletes personal mail, including offline deliveries.";

    @TempDir
    Path directory;

    private Object owner;
    private CommandBook book;
    private SqliteDatabase database;

    @BeforeEach
    void registerCommands() throws IOException {
        owner = new Object();
        database = open(directory.resolve("mail.db"));
        book = new CommandBook(owner, packagedConfig());
        MailCommands.register(book, database);
    }

    @AfterEach
    void releaseCommands() {
        CommandManager.unregisterAll(owner);
        EventManager.unregisterAll(owner);
    }

    @Test
    @DisplayName("Registers /mail with its alias, permission, cooldown and help")
    void registersCommandWithMetadata() {
        CommandDescriptor descriptor = CommandManager.getDescriptor("mail");
        assertNotNull(descriptor, "Mail command is not registered");
        assertEquals(Set.of("inbox"), descriptor.aliases());
        assertEquals(List.of("survivex.mail"), descriptor.permissions());
        assertEquals(0L, descriptor.cooldown());
        assertEquals(TimeUnit.SECONDS, descriptor.cooldownUnit());
        assertEquals(HELP, descriptor.description());
        assertEquals("mail", CommandManager.getDescriptor("inbox").name());
        assertEquals(MailCommands.MAIL_USAGE,
                book.root().node("commands", "mail", "usage").raw());
        assertFalse(book.root().node("messages", "mail-empty").virtual());
        assertEquals(plain(book.text("player-only")),
                CommandManager.dispatchCommand("mail", CONSOLE));
        assertEquals(plain(book.text("player-only")),
                CommandManager.dispatchCommand("mail extra invalid arguments", CONSOLE));
    }

    @Test
    @DisplayName("Returns five messages per page and reports a following page")
    void pagesFiveMessagesAtATime() {
        for (int index = 1; index <= 12; index++) {
            MailCommands.insert(database, "sender", "alice", "message " + index).orElseThrow();
        }

        MailCommands.Page first = MailCommands.page(database, "alice", 1);
        assertEquals(5, first.messages().size());
        assertTrue(first.more());
        assertEquals(List.of(12L, 11L, 10L, 9L, 8L), ids(first));

        MailCommands.Page second = MailCommands.page(database, "alice", 2);
        assertEquals(List.of(7L, 6L, 5L, 4L, 3L), ids(second));
        assertTrue(second.more());

        MailCommands.Page third = MailCommands.page(database, "alice", 3);
        assertEquals(List.of(2L, 1L), ids(third));
        assertFalse(third.more());

        MailCommands.Page fourth = MailCommands.page(database, "alice", 4);
        assertTrue(fourth.messages().isEmpty());
        assertFalse(fourth.more());
    }

    @Test
    @DisplayName("Accepts only positive whole page numbers")
    void validatesPageNumbersStrictly() {
        assertEquals(OptionalInt.of(1), MailCommands.parsePage("1"));
        assertEquals(OptionalInt.of(42), MailCommands.parsePage("42"));
        assertTrue(MailCommands.parsePage(null).isEmpty());
        assertTrue(MailCommands.parsePage("").isEmpty());
        assertTrue(MailCommands.parsePage(" 2 ").isEmpty());
        assertTrue(MailCommands.parsePage("0").isEmpty());
        assertTrue(MailCommands.parsePage("-1").isEmpty());
        assertTrue(MailCommands.parsePage("1.5").isEmpty());
        assertTrue(MailCommands.parsePage("page").isEmpty());
        assertTrue(MailCommands.parsePage("999999999999999999999").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> MailCommands.page(database, "alice", 0));
    }

    @Test
    @DisplayName("Keeps each mailbox private and limits reads and deletes to the owner")
    void isolatesMailboxesAndOwnerActions() {
        long aliceId = MailCommands.insert(database, "carol", "alice", "for alice").orElseThrow();
        long bobId = MailCommands.insert(database, "dave", "bob", "for bob").orElseThrow();

        assertEquals(List.of(aliceId), ids(MailCommands.page(database, "alice", 1)));
        assertEquals(List.of(bobId), ids(MailCommands.page(database, "bob", 1)));
        assertEquals(List.of(aliceId), ids(MailCommands.page(database, "ALICE", 1)));

        assertTrue(MailCommands.read(database, "bob", aliceId).isEmpty());
        assertFalse(MailCommands.delete(database, "bob", aliceId));
        assertEquals(List.of(aliceId), ids(MailCommands.page(database, "alice", 1)));

        MailCommands.Mail mail = MailCommands.read(database, "alice", aliceId).orElseThrow();
        assertEquals("carol", mail.sender());
        assertEquals("for alice", mail.body());
        assertTrue(mail.read());
        assertEquals(0, MailCommands.unreadCount(database, "alice"));
        assertEquals(1, MailCommands.unreadCount(database, "bob"));

        assertTrue(MailCommands.delete(database, "alice", aliceId));
        assertTrue(MailCommands.page(database, "alice", 1).messages().isEmpty());
        assertEquals(List.of(bobId), ids(MailCommands.page(database, "bob", 1)));
    }

    @Test
    @DisplayName("Stops at one hundred stored messages per recipient")
    void enforcesMailboxLimit() {
        for (int index = 1; index <= MailCommands.MAX_MAILBOX_SIZE; index++) {
            MailCommands.insert(database, "sender", "bob", "message " + index).orElseThrow();
        }

        assertTrue(MailCommands.insert(database, "sender", "bob", "overflow").isEmpty());
        assertEquals(MailCommands.MAX_MAILBOX_SIZE, MailCommands.unreadCount(database, "bob"));
        assertEquals(5, MailCommands.page(database, "bob", 20).messages().size());
        assertFalse(MailCommands.page(database, "bob", 20).more());
        assertTrue(MailCommands.page(database, "bob", 21).messages().isEmpty());
    }

    @Test
    @DisplayName("Marks mail as read and keeps it after reopening the database")
    void marksReadAndPersistsAcrossReopen() {
        long id = MailCommands.insert(database, "sender", "Alice", "  hello  ").orElseThrow();
        assertEquals(1, MailCommands.unreadCount(database, "alice"));

        database.close();
        SqliteDatabase reopened = open(directory.resolve("mail.db"));

        MailCommands.Mail mail = MailCommands.read(reopened, "ALICE", id).orElseThrow();
        assertEquals("hello", mail.body());
        assertTrue(mail.read());
        assertEquals(0, MailCommands.unreadCount(reopened, "alice"));

        long changes = totalChanges(reopened);
        assertTrue(MailCommands.read(reopened, "alice", id).orElseThrow().read());
        assertEquals(changes, totalChanges(reopened), "Re-reading a read message must not write");

        MailCommands.Page page = MailCommands.page(reopened, "alice", 1);
        assertEquals(List.of(id), ids(page));
        assertTrue(page.messages().getFirst().read());
    }

    @Test
    @DisplayName("Trims mail text and enforces the five hundred character limit")
    void normalizesMailText() {
        assertTrue(MailCommands.normalizeBody(null).isEmpty());
        assertTrue(MailCommands.normalizeBody("   ").isEmpty());
        assertEquals("hello", MailCommands.normalizeBody("  hello  ").orElseThrow());

        String maximum = "x".repeat(MailCommands.MAX_BODY_LENGTH);
        assertEquals(maximum, MailCommands.normalizeBody(maximum).orElseThrow());
        assertTrue(MailCommands.normalizeBody(maximum + "x").isEmpty());
    }

    private CommentedConfigurationNode packagedConfig() throws IOException {
        Path file = directory.resolve("config.yml");
        try (InputStream input = MailCommandsTest.class.getResourceAsStream("/config.yml")) {
            assertNotNull(input, "Packaged config.yml is missing");
            Files.copy(input, file, StandardCopyOption.REPLACE_EXISTING);
        }
        return new Config<>(file, CommentedConfigurationNode.class).load().node();
    }

    private static List<Long> ids(MailCommands.Page page) {
        return page.messages().stream().map(MailCommands.Mail::id).toList();
    }

    private static long totalChanges(SqliteDatabase database) {
        return database.queryValue("SELECT total_changes()", Long.class).orElseThrow();
    }
}
