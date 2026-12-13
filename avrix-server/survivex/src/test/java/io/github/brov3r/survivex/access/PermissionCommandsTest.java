package io.github.brov3r.survivex.access;

import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.permissions.PermissionsManager;
import com.avrix.api.permissions.PlayerPermission;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static io.github.brov3r.survivex.command.PlainMessages.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the personal permission command against the in-memory permissions service.
 * <p>
 * The command is registered through the real command manager and executed from the server
 * console, so argument validation, message selection and permission bookkeeping are covered
 * without a game client or a world database.
 */
class PermissionCommandsTest {

    private static final CommandSource CONSOLE = CommandSource.serverConsole();
    private static final String ACCOUNT = "perm-test-account";
    private static final String NODE = "survivex.test.node";

    private Object owner;
    private CommandBook book;

    @BeforeEach
    void registerCommand() {
        PermissionsManager.clearPlayerPermissions(ACCOUNT);
        owner = new Object();
        book = new CommandBook(owner, CommentedConfigurationNode.root());
        PermissionCommands.register(book);
    }

    @AfterEach
    void releaseRegistry() {
        PermissionsManager.clearPlayerPermissions(ACCOUNT);
        if (owner != null) {
            CommandManager.unregisterAll(owner);
            owner = null;
        }
    }

    @Test
    @DisplayName("Registers the command with the perms alias and the survivex.perm permission")
    void registersCommandWithAliasAndPermission() {
        CommandDescriptor descriptor = CommandManager.getDescriptor("perm");
        assertNotNull(descriptor, "The perm command was not registered");
        assertEquals(List.of("survivex.perm"), descriptor.permissions());
        assertEquals(0L, descriptor.cooldown());
        assertNotNull(CommandManager.getDescriptor("perms"), "The perms alias was not registered");
        assertEquals("perm", CommandManager.getDescriptor("perms").name());
    }

    @Test
    @DisplayName("Reports an empty permission list for an account without personal grants")
    void listsEmptyPermissions() {
        assertEquals(plain(book.text("perm-list-empty", ACCOUNT)), dispatch("perm list " + ACCOUNT));
    }

    @Test
    @DisplayName("Grants a permanent node and lists it with its permanent marker")
    void grantsPermanentPermissionAndListsIt() {
        assertEquals(plain(book.text("perm-grant-permanent", ACCOUNT, NODE)),
                dispatch("perm grant " + ACCOUNT + " " + NODE));
        assertTrue(PermissionsManager.getPlayerPermissions(ACCOUNT).contains(NODE));

        String listed = dispatch("perms list " + ACCOUNT);
        assertTrue(listed.contains(plain(book.text("perm-list-header", ACCOUNT, 1))), listed);
        assertTrue(listed.contains(plain(book.text("perm-list-entry-permanent", NODE))), listed);
    }

    @Test
    @DisplayName("Grants a timed node with the requested duration and lists its expiration")
    void grantsTimedPermissionAndListsExpiration() {
        Instant before = Instant.now();
        String granted = dispatch("perm grant " + ACCOUNT + " " + NODE + " 1h30m");
        Instant after = Instant.now();
        assertTrue(granted.contains("until"), granted);

        PlayerPermission entry = PermissionsManager.getPlayerPermissionEntries(ACCOUNT).stream()
                .filter(permission -> permission.node().equals(NODE))
                .findFirst()
                .orElseThrow();
        assertTrue(entry.isTemporary());
        assertFalse(entry.expiration().isBefore(before.plus(Duration.ofMinutes(90L))));
        assertFalse(entry.expiration().isAfter(after.plus(Duration.ofMinutes(90L))));

        String listed = dispatch("perm list " + ACCOUNT);
        assertTrue(listed.contains(plain(book.text("perm-list-entry", NODE,
                DateTimeFormatter.ISO_INSTANT.format(entry.expiration())))), listed);
    }

    @Test
    @DisplayName("Rejects a malformed duration without granting the node")
    void rejectsMalformedDuration() {
        assertEquals(plain(book.text("perm-duration-invalid", "1x")),
                dispatch("perm grant " + ACCOUNT + " " + NODE + " 1x"));
        assertTrue(PermissionsManager.getPlayerPermissions(ACCOUNT).isEmpty());
    }

    @Test
    @DisplayName("Rejects malformed nodes and accounts before touching the permissions service")
    void rejectsMalformedInput() {
        assertEquals(plain(book.text("perm-node-invalid", "bad/node")),
                dispatch("perm grant " + ACCOUNT + " bad/node"));
        assertEquals(plain(book.text("perm-node-invalid", "-")),
                dispatch("perm revoke " + ACCOUNT + " -"));

        String tooLong = "a".repeat(65);
        assertEquals(plain(book.text("perm-account-invalid", tooLong)),
                dispatch("perm list " + tooLong));
        assertTrue(PermissionsManager.getPlayerPermissions(ACCOUNT).isEmpty());
    }

    @Test
    @DisplayName("Revokes an existing node and reports that a missing node was not revoked")
    void revokesOnlyExistingPersonalGrants() {
        dispatch("perm grant " + ACCOUNT + " " + NODE);

        assertEquals(plain(book.text("perm-revoke-success", ACCOUNT, NODE)),
                dispatch("perm revoke " + ACCOUNT + " " + NODE));
        assertFalse(PermissionsManager.getPlayerPermissions(ACCOUNT).contains(NODE));

        // A YAML-only or already removed grant must not be reported as a successful revocation.
        assertEquals(plain(book.text("perm-revoke-none", ACCOUNT, NODE)),
                dispatch("perm revoke " + ACCOUNT + " " + NODE));
    }

    @Test
    @DisplayName("Checks permissions only for online players")
    void checksPermissionsForOnlinePlayersOnly() {
        assertEquals(plain(book.text("not-found", "perm-test-offline")),
                dispatch("perm check perm-test-offline " + NODE));
    }

    @Test
    @DisplayName("Returns clear usage for missing operations and malformed arguments")
    void returnsUsageForInvalidInvocations() {
        String usage = book.usage("perm");

        assertEquals(usage, dispatch("perm"));
        assertEquals(usage, dispatch("perm explode"));
        assertEquals(usage, dispatch("perm list"));
        assertEquals(usage, dispatch("perm grant " + ACCOUNT));
        assertEquals(usage, dispatch("perm revoke " + ACCOUNT));
        assertEquals(usage, dispatch("perm check " + ACCOUNT));
        assertEquals(usage, dispatch("perm grant " + ACCOUNT + " " + NODE + " 1h extra"));
    }

    private static String dispatch(String input) {
        return CommandManager.dispatchCommand(input, CONSOLE);
    }
}
