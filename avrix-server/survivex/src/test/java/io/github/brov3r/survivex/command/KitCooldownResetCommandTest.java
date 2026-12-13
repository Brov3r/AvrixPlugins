package io.github.brov3r.survivex.command;

import com.avrix.api.commands.Command;
import com.avrix.api.commands.CommandContext;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.config.Config;
import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import io.github.brov3r.survivex.kit.KitCommands;
import io.github.brov3r.survivex.player.Accounts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Console dispatch tests for kit claim delay resets through the real Avrix command manager.
 */
@DisplayName("SurviveX kit cooldown reset")
class KitCooldownResetCommandTest extends DatabaseTest {

    private static final CommandSource CONSOLE = CommandSource.serverConsole();

    @TempDir
    Path directory;

    private Object owner;
    private Config<CommentedConfigurationNode> config;
    private CommandBook book;
    private SqliteDatabase database;

    @BeforeEach
    void setUp() {
        owner = new Object();
        config = new Config<>(directory.resolve("config.yml"), CommentedConfigurationNode.class).load();
        kit("starter", 600, "Base.Apple");
        kit("vip", 600, "Base.Bandage");
        kit("free", 0, "Base.WaterBottle");
        kit("disabled", 600, "Base.Axe");
        book = new CommandBook(owner, config.node());
        database = open(directory.resolve("state.db"));
        KitCommands.register(book, database);
        book.registerManagement(config);
        config.save();
    }

    @AfterEach
    void tearDown() {
        CommandManager.unregisterAll(owner);
    }

    @Test
    @DisplayName("Resets only the requested kit of the target player and keeps uses")
    void resetsOnlyRequestedKitAndKeepsUses() {
        Instant now = Instant.now();
        storeClaim("AliceStarter", "starter", 3, now);
        storeClaim("AliceStarter", "vip", 2, now);
        storeClaim("BobStarter", "starter", 4, now);

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-path", "kit starter", "AliceStarter")),
                dispatch("resetcooldowns AliceStarter /KIT Starter"));

        assertNull(lastClaim("AliceStarter", "starter"));
        assertEquals(3, uses("AliceStarter", "starter"));
        assertNotNull(lastClaim("AliceStarter", "vip"), "A non-requested kit was reset");
        assertNotNull(lastClaim("BobStarter", "starter"), "Another player's kit was reset");
    }

    @Test
    @DisplayName("Resets every kit delay of the target player through a configured alias")
    void resetsEveryKitDelayThroughAlias() {
        Instant now = Instant.now();
        storeClaim("AliceLoadout", "starter", 1, now);
        storeClaim("AliceLoadout", "vip", 5, now);
        storeClaim("BobLoadout", "starter", 1, now);

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-path", "loadout", "AliceLoadout")),
                dispatch("resetcooldowns AliceLoadout LOADOUT"));

        assertNull(lastClaim("AliceLoadout", "starter"));
        assertNull(lastClaim("AliceLoadout", "vip"));
        assertEquals(1, uses("AliceLoadout", "starter"));
        assertEquals(5, uses("AliceLoadout", "vip"));
        assertNotNull(lastClaim("BobLoadout", "starter"), "Another player's kit was reset");
    }

    @Test
    @DisplayName("The rcd alias resets every kit delay through the kits alias")
    void resetsEveryKitDelayThroughRcdKitsAlias() {
        Instant now = Instant.now();
        storeClaim("AliceRcd", "starter", 1, now);
        storeClaim("AliceRcd", "vip", 4, now);
        storeClaim("BobRcd", "starter", 1, now);

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-path", "kits", "AliceRcd")),
                dispatch("rcd AliceRcd kits"));

        assertNull(lastClaim("AliceRcd", "starter"));
        assertNull(lastClaim("AliceRcd", "vip"));
        assertEquals(1, uses("AliceRcd", "starter"));
        assertEquals(4, uses("AliceRcd", "vip"));
        assertNotNull(lastClaim("BobRcd", "starter"), "Another player's kit was reset");
    }

    @Test
    @DisplayName("A slash-prefixed kit id is not treated as the kit")
    void slashPrefixedKitIdDoesNotResetKit() {
        Instant now = Instant.now();
        storeClaim("AliceSlash", "starter", 1, now);
        storeClaim("AliceSlash", "vip", 2, now);

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-path-none", "kit /vip", "AliceSlash")),
                dispatch("rcd AliceSlash kit /VIP"));

        assertNotNull(lastClaim("AliceSlash", "starter"), "An unrelated kit was reset");
        assertNotNull(lastClaim("AliceSlash", "vip"), "A slash-prefixed id reset the kit");
        assertEquals(2, uses("AliceSlash", "vip"));
    }

    @Test
    @DisplayName("All resets command and kit delays of the target player only")
    void resetsAllCommandAndKitDelays() {
        Instant now = Instant.now();
        storeClaim("AliceAll", "starter", 2, now);
        storeClaim("AliceAll", "vip", 1, now);
        storeClaim("BobAll", "starter", 1, now);

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-all", 2, "AliceAll")),
                dispatch("resetcoolDowns AliceAll All"));

        assertNull(lastClaim("AliceAll", "starter"));
        assertNull(lastClaim("AliceAll", "vip"));
        assertEquals(2, uses("AliceAll", "starter"));
        assertEquals(1, uses("AliceAll", "vip"));
        assertNotNull(lastClaim("BobAll", "starter"), "Another player's kit was reset");
    }

    @Test
    @DisplayName("Ignores expired, zero-cooldown and disabled kit delays")
    void ignoresInactiveKitDelays() {
        storeClaim("AliceEmpty", "starter", 1, Instant.now().minusSeconds(3600));
        storeClaim("AliceEmpty", "free", 2, Instant.now());
        storeClaim("AliceEmpty", "disabled", 1, Instant.now());
        storeClaim("BobEmpty", "starter", 1, Instant.now());
        assertTrue(dispatch("delkit disabled").contains("disabled"));

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-path-none", "kit", "AliceEmpty")),
                dispatch("resetcooldowns AliceEmpty kit"));

        assertNotNull(lastClaim("AliceEmpty", "starter"), "An expired delay was treated as active");
        assertNotNull(lastClaim("AliceEmpty", "free"), "A zero-cooldown kit was treated as active");
        assertNotNull(lastClaim("AliceEmpty", "disabled"), "A disabled kit was treated as active");
        assertNotNull(lastClaim("BobEmpty", "starter"), "Another player's kit was reset");
    }

    @Test
    @DisplayName("Rejects a blank kit identifier without resetting a delay")
    void rejectsBlankKitIdentifier() throws Exception {
        storeClaim("AliceBlank", "starter", 1, Instant.now());
        Command reset = CommandManager.getCommands().get("resetcooldowns");
        assertNotNull(reset, "The reset command is not registered");
        CommandContext context = new CommandContext("ServerConsole", CONSOLE, null, null,
                "resetcooldowns AliceBlank kit ", new String[]{"AliceBlank", "kit", "   "});

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-usage", book.syntax("resetcooldowns"))),
                reset.execute(context));
        assertNotNull(lastClaim("AliceBlank", "starter"), "A blank kit id reset the claim");
    }

    @Test
    @DisplayName("Uses the reloaded kit aliases and refuses a stale alias")
    void usesReloadedAliasesAndRefusesStaleAlias() {
        Instant now = Instant.now();
        storeClaim("AliceAlias", "starter", 5, now);

        Config<CommentedConfigurationNode> disk =
                new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
        disk.node().node("commands", "kit", "aliases").raw(List.of("mykit"));
        disk.save();
        assertTrue(dispatch("sx reload").contains("reloaded"));

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-path-none", "loadout", "AliceAlias")),
                dispatch("resetcooldowns AliceAlias loadout"));
        assertNotNull(lastClaim("AliceAlias", "starter"), "A stale kit alias reset the claim");

        assertEquals(PlainMessages.plain(book.text("resetcooldowns-path", "mykit starter", "AliceAlias")),
                dispatch("resetcooldowns AliceAlias MYKIT Starter"));
        assertNull(lastClaim("AliceAlias", "starter"));
        assertEquals(5, uses("AliceAlias", "starter"));
    }

    private void kit(String id, int cooldownSeconds, String item) {
        CommentedConfigurationNode kit = config.node().node("kits", id);
        kit.node("permission").raw("");
        kit.node("cooldown-seconds").raw(cooldownSeconds);
        kit.node("max-uses").raw(0);
        kit.node("items", item).raw(1);
    }

    private void storeClaim(String playerName, String kitId, int uses, Instant lastClaim) {
        database.execute("INSERT OR REPLACE INTO kit_claims(account, kit, uses, last_claim) "
                        + "VALUES(?, ?, ?, ?)",
                Accounts.key(playerName), kitId, uses, lastClaim.toEpochMilli());
    }

    private Integer uses(String playerName, String kitId) {
        return database.queryValue("SELECT uses FROM kit_claims WHERE account = ? AND kit = ?",
                Integer.class, Accounts.key(playerName), kitId).orElse(null);
    }

    private Instant lastClaim(String playerName, String kitId) {
        return database.queryValue("SELECT last_claim FROM kit_claims WHERE account = ? AND kit = ?",
                        Long.class, Accounts.key(playerName), kitId)
                .map(Instant::ofEpochMilli)
                .orElse(null);
    }

    private String dispatch(String input) {
        String reply = CommandManager.dispatchCommand(input, CONSOLE);
        assertNotNull(reply, "No reply for: " + input);
        return reply;
    }
}
