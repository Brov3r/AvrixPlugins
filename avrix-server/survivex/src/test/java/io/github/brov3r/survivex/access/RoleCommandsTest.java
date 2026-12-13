package io.github.brov3r.survivex.access;

import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import io.github.brov3r.survivex.command.CommandBook;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;
import zombie.characters.Role;
import zombie.characters.Roles;

import java.util.Collection;

import static io.github.brov3r.survivex.command.PlainMessages.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for the {@code /role} command against the real command manager.
 * <p>
 * The tests inject a read-only system role into the live registry so that listing and temporary
 * assignment can be checked without a running server or database. The injected role is removed by
 * identity and every command registered by this test is unregistered afterwards.
 */
class RoleCommandsTest {

    @Test
    @DisplayName("Lists system roles and validates the temp duration instead of rejecting admin")
    void listsSystemRolesAndValidatesTempDuration() {
        Object owner = new Object();
        Role systemAdmin = new Role("admin");
        systemAdmin.setReadOnly();
        Collection<Role> roles = Roles.getRoles();
        roles.add(systemAdmin);
        try {
            CommandBook book = new CommandBook(owner, CommentedConfigurationNode.root());
            RoleCommands.register(book);

            String listed = CommandManager.dispatchCommand("role list", CommandSource.serverConsole());
            assertTrue(listed.contains(plain(book.text("role-list-entry", "admin",
                            book.fragment("role-info-none")))),
                    listed);
            assertFalse(listed.contains("<color:"), listed);
            assertFalse(listed.contains("\uFF1Ccolor:"), listed);

            assertEquals(plain(book.text("role-duration-invalid", "invalid")),
                    CommandManager.dispatchCommand("role temp Brov3r admin invalid", CommandSource.rcon()));

            assertEquals(plain(book.text("role-not-found", "missing-role")),
                    CommandManager.dispatchCommand("role give Brov3r missing-role", CommandSource.rcon()));
        } finally {
            roles.removeIf(candidate -> candidate == systemAdmin);
            CommandManager.unregisterAll(owner);
        }
    }
}
