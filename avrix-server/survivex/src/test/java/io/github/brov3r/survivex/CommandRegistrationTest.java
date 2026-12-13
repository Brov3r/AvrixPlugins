package io.github.brov3r.survivex;

import com.avrix.api.commands.CommandDescriptor;
import com.avrix.api.commands.CommandManager;
import com.avrix.api.commands.CommandSource;
import com.avrix.api.config.Config;
import com.avrix.api.database.SqliteDatabase;
import com.avrix.api.events.EventManager;
import com.avrix.api.scheduler.Scheduler;
import io.github.brov3r.survivex.access.PermissionCommands;
import io.github.brov3r.survivex.access.RoleCommands;
import io.github.brov3r.survivex.backup.BackupCommands;
import io.github.brov3r.survivex.backup.ChunkCommands;
import io.github.brov3r.survivex.command.CommandBook;
import io.github.brov3r.survivex.kit.KitCommands;
import io.github.brov3r.survivex.moderation.ModerationCommands;
import io.github.brov3r.survivex.moderation.Restrictions;
import io.github.brov3r.survivex.player.HealthCommands;
import io.github.brov3r.survivex.player.InfoCommands;
import io.github.brov3r.survivex.player.InventoryCommands;
import io.github.brov3r.survivex.player.KillCounters;
import io.github.brov3r.survivex.player.PlayerHistory;
import io.github.brov3r.survivex.player.StatsCommands;
import io.github.brov3r.survivex.reward.DailyCommands;
import io.github.brov3r.survivex.reward.PromoCommands;
import io.github.brov3r.survivex.reward.ReferralCommands;
import io.github.brov3r.survivex.social.MailCommands;
import io.github.brov3r.survivex.social.SocialCommands;
import io.github.brov3r.survivex.travel.Places;
import io.github.brov3r.survivex.travel.TravelCommands;
import io.github.brov3r.survivex.vehicle.VehicleCommands;
import io.github.brov3r.survivex.world.CleanupCommands;
import io.github.brov3r.survivex.world.WipeCommands;
import io.github.brov3r.survivex.world.WorldCommands;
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
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static io.github.brov3r.survivex.command.PlainMessages.plain;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Registers every SurviveX command group through the real Avrix command manager.
 * <p>
 * The tests copy the packaged {@code config.yml} into a temporary folder, load and register it as
 * the production input, and cover command roots, aliases and help, permission metadata, configured
 * overrides after a reload, owner-based cleanup and text-only custom commands. A standalone test
 * regenerates the defaults from an empty configuration and compares the full tree with an
 * independent copy of the packaged file.
 * No game runtime, player instance or handler that touches the world is used. Player history and
 * kill counters queue their checkpoint tasks on the in-memory scheduler, which is never ticked here,
 * and the tasks are cancelled during cleanup.
 */
class CommandRegistrationTest extends DatabaseTest {

    private static final CommandSource CONSOLE = CommandSource.serverConsole();

    private static final Map<String, List<String>> GROUPED_COMMANDS = Map.ofEntries(
            Map.entry("travel", List.of(
                    "spawn", "setspawn", "delspawn", "back", "home", "sethome", "delhome",
                    "warp", "setwarp", "delwarp", "tpa", "tpr", "unstuck",
                    "homes", "tphere", "tpahere", "shome",
                    "tpoffline", "homeother", "renamehome", "delhomeother", "warpinfo"
            )),
            Map.entry("moderation", List.of(
                    "ban", "tempban", "unban", "kick", "tempkick", "mute", "gag", "unmute", "ungag",
                    "warn", "unwarn", "warnings", "freeze", "setjail", "jail", "unjail",
                    "mutelist", "gaglist", "banlist"
            )),
            Map.entry("kit", List.of("kit", "createkit", "delkit", "resetkit")),
            Map.entry("inventory", List.of("item", "clearinventory", "repair")),
            Map.entry("health", List.of(
                    "feed", "heal", "infection", "cure", "extinguish", "burn", "kill", "suicide"
            )),
            Map.entry("info", List.of(
                    "broadcast", "whois", "getpos", "ping", "near", "rules", "discord", "report", "reports"
            )),
            Map.entry("history", List.of("lastdeath", "playtime", "seen", "safehouse")),
            Map.entry("access", List.of("role", "perm")),
            Map.entry("reward", List.of(
                    "promo", "createpromo", "ref", "refstats",
                    "daily", "delpromo", "promoinfo", "promos", "promolog"
            )),
            Map.entry("stats", List.of("pstats", "top", "rank", "session")),
            Map.entry("social", List.of("staff", "helpop", "vote", "poll", "mail")),
            Map.entry("world", List.of(
                    "weather", "time", "thunder", "restart",
                    "day", "night", "wipe", "wipeinfo", "uptime", "performance", "countdown",
                    "vehicle", "corpses", "cleanitems", "chunkinfo", "worldinfo"
            )),
            Map.entry("backup", List.of("backup", "resetchunk", "restorechunk")),
            Map.entry("management", List.of("sx", "resetcooldowns"))
    );

    private static final List<String> EXPECTED_COMMANDS = GROUPED_COMMANDS.values().stream()
            .flatMap(List::stream)
            .toList();

    @TempDir
    Path directory;

    private Object owner;
    private Config<CommentedConfigurationNode> config;
    private SqliteDatabase database;
    private PlayerHistory history;
    private KillCounters counters;

    @BeforeEach
    void registerGroups() throws IOException {
        owner = new Object();
        Path configFile = directory.resolve("config.yml");
        copyPackagedConfig(configFile);
        config = new Config<>(configFile, CommentedConfigurationNode.class).load();
        verifyPackagedConfig(config);
        database = open(directory.resolve("state.db"));
        registerAll();
        config.save();
    }

    /**
     * Stops the services and removes every registration of this test even when an assertion fails.
     */
    @AfterEach
    void releaseRegistry() {
        releaseServices();
        owner = null;
    }

    @Test
    @DisplayName("Registers every group and matches generated aliases with the configuration")
    void registersEveryGroupWithConfiguredAliases() {
        for (String name : EXPECTED_COMMANDS) {
            assertNotNull(CommandManager.getDescriptor(name), "Command is not registered: " + name);
        }

        for (Map.Entry<String, List<String>> group : GROUPED_COMMANDS.entrySet()) {
            Set<String> groupAliases = new LinkedHashSet<>();
            for (String name : group.getValue()) {
                CommandDescriptor descriptor = CommandManager.getDescriptor(name);
                String help = configuredHelp(name);
                assertFalse(help.isBlank(), "Command has no generated help text: " + name);
                assertEquals(help, descriptor.description(),
                        "Registered description differs from help of '" + name + "'");
                Set<String> configured = configuredAliases(name);
                assertEquals(configured, descriptor.aliases(),
                        "Aliases of '" + name + "' differ from the generated config.yml defaults");
                groupAliases.addAll(configured);
                for (String alias : configured) {
                    CommandDescriptor resolved = CommandManager.getDescriptor(alias);
                    assertNotNull(resolved, "Alias '" + alias + "' of '" + name + "' is not registered");
                    assertEquals(name, resolved.name(), "Alias '" + alias + "' belongs to another command");
                    assertEquals(descriptor.prefix(), resolved.prefix(),
                            "Alias '" + alias + "' was registered with another prefix");
                }
            }
            assertFalse(groupAliases.isEmpty(), "Command group has no generated aliases: " + group.getKey());
        }

        assertEquals("spawn", CommandManager.getDescriptor("tsp").name());
        assertEquals("item", CommandManager.getDescriptor("give").name());
        assertEquals("discord", CommandManager.getDescriptor("dc").name());
        assertEquals("restart", CommandManager.getDescriptor("reboot").name());
        assertEquals("resetcooldowns", CommandManager.getDescriptor("resetcooldown").name());
    }

    @Test
    @DisplayName("Registers the short aliases, keeps manual alias lists and removes them with a disabled command")
    void registersShortAliasesAndKeepsManualOverrides() {
        Map<String, String> shortAliases = Map.ofEntries(
                Map.entry("b", "back"),
                Map.entry("h", "home"),
                Map.entry("hs", "homes"),
                Map.entry("seth", "sethome"),
                Map.entry("dh", "delhome"),
                Map.entry("ho", "homeother"),
                Map.entry("dho", "delhomeother"),
                Map.entry("rh", "renamehome"),
                Map.entry("sp", "spawn"),
                Map.entry("ssp", "setspawn"),
                Map.entry("dsp", "delspawn"),
                Map.entry("wp", "warp"),
                Map.entry("wpi", "warpinfo"),
                Map.entry("sw", "setwarp"),
                Map.entry("dw", "delwarp"),
                Map.entry("tph", "tphere"),
                Map.entry("tpah", "tpahere"),
                Map.entry("tpo", "tpoffline"),
                Map.entry("ld", "lastdeath"),
                Map.entry("pt", "playtime"),
                Map.entry("ps", "pstats"),
                Map.entry("veh", "vehicle"),
                Map.entry("wi", "worldinfo"),
                Map.entry("chi", "chunkinfo"),
                Map.entry("bl", "banlist"),
                Map.entry("ml", "mutelist"),
                Map.entry("gl", "gaglist"),
                Map.entry("rcd", "resetcooldowns"),
                Map.entry("rk", "resetkit"),
                Map.entry("ck", "createkit"),
                Map.entry("dk", "delkit"),
                Map.entry("cpr", "createpromo"),
                Map.entry("dpr", "delpromo"),
                Map.entry("pi", "promoinfo"),
                Map.entry("rs", "refstats")
        );

        for (Map.Entry<String, String> alias : shortAliases.entrySet()) {
            CommandDescriptor target = CommandManager.getDescriptor(alias.getValue());
            assertNotNull(target, "Command is not registered: " + alias.getValue());
            assertTrue(target.aliases().contains(alias.getKey()),
                    "Command '" + alias.getValue() + "' does not list its short alias");
            CommandDescriptor resolved = CommandManager.getDescriptor(alias.getKey());
            assertNotNull(resolved, "Short alias is not registered: " + alias.getKey());
            assertEquals(alias.getValue(), resolved.name(),
                    "Short alias '" + alias.getKey() + "' belongs to another command");
        }
        assertTrue(CommandManager.getDescriptor("spawn").aliases().contains("tsp"),
                "The previous alias of spawn was lost");
        assertTrue(CommandManager.getDescriptor("lastdeath").aliases().contains("deathpos"),
                "The previous alias of lastdeath was lost");
        assertTrue(CommandManager.getDescriptor("createpromo").aliases().containsAll(
                        List.of("promocreate", "addpromo")),
                "The previous aliases of createpromo were lost");

        CommentedConfigurationNode commands = config.node().node("commands");
        commands.node("vehicle", "aliases").raw(List.of("vehicles"));
        commands.node("lastdeath", "aliases").raw(List.of("deathpos", "wheredied"));
        config.save();

        restartGroups();

        assertEquals("vehicle", CommandManager.getDescriptor("vehicles").name());
        assertNull(CommandManager.getDescriptor("veh"),
                "A manually configured alias list received the new default alias");
        assertEquals(List.of("vehicles"), config.node().node("commands", "vehicle", "aliases").raw(),
                "Registration appended a default alias to a manually configured list");
        assertEquals("lastdeath", CommandManager.getDescriptor("wheredied").name());
        assertEquals("lastdeath", CommandManager.getDescriptor("deathpos").name());
        assertNull(CommandManager.getDescriptor("ld"),
                "A manually configured alias list received the new default alias");
        assertEquals(List.of("deathpos", "wheredied"),
                config.node().node("commands", "lastdeath", "aliases").raw(),
                "Registration changed the order of a manually configured alias list");

        Config<CommentedConfigurationNode> disk =
                new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
        disk.node().node("commands", "back", "enabled").raw(false);
        disk.save();

        String success = plain(commandMessage("sx-reload-success"));
        int placeholder = success.indexOf('{');
        String successPrefix = placeholder < 0 ? success : success.substring(0, placeholder);
        String reload = CommandManager.dispatchCommand("sx reload", CONSOLE);
        assertNotNull(reload, "No reply for /sx reload");
        assertTrue(reload.startsWith(successPrefix), "The reload did not report success: " + reload);

        assertNull(CommandManager.getDescriptor("back"), "The disabled command is still registered");
        assertNull(CommandManager.getDescriptor("b"),
                "The short alias of the disabled command is still registered");
        assertEquals("spawn", CommandManager.getDescriptor("sp").name(),
                "Disabling a command removed the alias of another command");
        assertEquals(List.of("vehicles"), config.node().node("commands", "vehicle", "aliases").raw(),
                "The reload changed a manually configured alias list");
    }

    @Test
    @DisplayName("Migrates only previous default alias lists once and keeps manual or occupied aliases")
    void migratesPreviousDefaultAliasListsOnceOnFirstStart() {
        CommentedConfigurationNode commands = config.node().node("commands");
        commands.node("back", "aliases").raw(List.of("tback"));
        commands.node("vehicle", "aliases").raw(List.of());
        commands.node("home", "aliases").raw(List.of("myhome"));
        commands.node("homeother", "aliases").raw(List.of());
        commands.node("warp", "aliases").raw(List.of("twarp"));
        commands.node("banlist", "aliases").raw(List.of("wp"));
        config.node().node("custom-commands", "ho", "text").raw("Custom ho command");
        config.node().removeChild("alias-version");
        config.save();

        restartGroups();

        assertEquals(1, config.node().node("alias-version").raw(),
                "The migration did not record its version");
        assertEquals(List.of("tback", "b"),
                config.node().node("commands", "back", "aliases").raw(),
                "An untouched default alias list was not extended");
        assertEquals(List.of("veh"),
                config.node().node("commands", "vehicle", "aliases").raw(),
                "An untouched empty alias list was not extended");
        assertEquals(List.of("myhome"),
                config.node().node("commands", "home", "aliases").raw(),
                "A manually changed alias list was modified");
        assertNull(CommandManager.getDescriptor("h"),
                "A short alias was added to a manually changed alias list");

        assertEquals(List.of(),
                config.node().node("commands", "homeother", "aliases").raw(),
                "An occupied short alias was added anyway");
        assertEquals("ho", CommandManager.getDescriptor("ho").name(),
                "The custom command that occupies the short alias was not registered");
        assertEquals(List.of("twarp"),
                config.node().node("commands", "warp", "aliases").raw(),
                "A short alias occupied by another built-in command was added anyway");
        assertEquals("banlist", CommandManager.getDescriptor("wp").name(),
                "The built-in command that occupies the short alias lost its alias");
        assertNull(CommandManager.getDescriptor("bl"),
                "A short alias was added to a manually changed alias list");

        config.node().node("commands", "back", "aliases").raw(List.of("tback"));
        config.save();

        restartGroups();

        assertEquals(1, config.node().node("alias-version").raw(),
                "The second start changed the migration version");
        assertEquals(List.of("tback"),
                config.node().node("commands", "back", "aliases").raw(),
                "The second start restored a short alias removed by hand");
        assertNull(CommandManager.getDescriptor("b"),
                "A short alias removed by hand was registered again on the second start");
    }

    @Test
    @DisplayName("Requires the survivex.<name> permission for every command")
    void requiresPermissionForEveryCommand() {
        for (String name : EXPECTED_COMMANDS) {
            CommandDescriptor descriptor = CommandManager.getDescriptor(name);
            assertNotNull(descriptor, "Missing command: " + name);
            assertEquals(List.of("survivex." + name), descriptor.permissions(),
                    "Unexpected permissions for command: " + name);
        }
    }

    @Test
    @DisplayName("Keeps custom alias, permission, cooldown, message and disabled flag after reload")
    void keepsConfiguredOverridesAfterReloadAndReRegistration() {
        assertTrue(CommandManager.getDescriptor("home").aliases().contains("thome"));
        assertNotNull(CommandManager.getDescriptor("kick"));

        CommentedConfigurationNode commands = config.node().node("commands");
        commands.node("home", "help").raw("Go to your saved home.");
        commands.node("home", "usage").raw("/home custom");
        commands.node("home", "aliases").raw(List.of("myhome"));
        commands.node("home", "cooldown-seconds").raw(42);
        commands.node("whois", "permission").raw("survivex.custom.whois");
        commands.node("discord", "permission").raw("");
        commands.node("kick", "enabled").raw(false);
        config.node().node("messages", "info-discord").raw("Join the test Discord server.");
        config.save();

        restartGroups();

        CommandDescriptor home = CommandManager.getDescriptor("home");
        assertNotNull(home, "Command disappeared after re-registration");
        assertEquals(42L, home.cooldown());
        assertEquals(TimeUnit.SECONDS, home.cooldownUnit());
        assertEquals("home", CommandManager.getDescriptor("myhome").name());
        assertFalse(home.aliases().contains("thome"), "The replaced default alias is still registered");
        assertNull(CommandManager.getDescriptor("thome"));
        assertEquals(List.of("survivex.custom.whois"), CommandManager.getDescriptor("whois").permissions());
        assertNull(CommandManager.getDescriptor("kick"), "Disabled command was registered again");
        assertNotNull(CommandManager.getDescriptor("ban"), "Re-registration dropped an enabled command");
        assertTrue(CommandManager.getDescriptor("discord").permissions().isEmpty(),
                "An explicitly empty permission must keep the command unrestricted");

        assertEquals("/home custom", CommandManager.dispatchCommand("home help", CONSOLE));
        assertEquals("Join the test Discord server.", CommandManager.dispatchCommand("dc", CONSOLE));

        assertEquals("Go to your saved home.", home.description());
        String targetedHelp = CommandManager.describeTargetedHelp("help home", CONSOLE);
        assertNotNull(targetedHelp, "Targeted help for /home was not produced");
        assertTrue(targetedHelp.contains("Go to your saved home."),
                "Targeted help does not contain the configured help text: " + targetedHelp);
        assertEquals(1, countOccurrences(targetedHelp, "/home custom"),
                "Targeted help must show the custom usage once: " + targetedHelp);
    }

    @Test
    @DisplayName("Removes every command of the book when the owner is unregistered")
    void removesAllCommandsOfTheOwner() {
        assertNotNull(CommandManager.getDescriptor("home"));

        CommandManager.unregisterAll(owner);

        for (String name : EXPECTED_COMMANDS) {
            assertNull(CommandManager.getDescriptor(name), "Command leaked after unregistration: " + name);
        }
        assertNull(CommandManager.getDescriptor("tsp"));
        assertNull(CommandManager.getDescriptor("dc"));
        assertNull(CommandManager.getDescriptor("reboot"));
    }

    @Test
    @DisplayName("Removes every disabled command root and its aliases while keeping other options")
    void removesDisabledCommandRootsAndTheirAliases() {
        Map<String, Set<String>> aliases = new LinkedHashMap<>();
        Map<String, Map<String, Object>> options = new LinkedHashMap<>();
        CommentedConfigurationNode commands = config.node().node("commands");
        for (String name : EXPECTED_COMMANDS) {
            CommandDescriptor descriptor = CommandManager.getDescriptor(name);
            assertNotNull(descriptor, "Missing command before disabling: " + name);
            aliases.put(name, descriptor.aliases());
            Map<String, Object> preserved = new LinkedHashMap<>();
            for (String option : List.of("aliases", "help", "usage", "permission", "cooldown-seconds")) {
                preserved.put(option, commands.node(name, option).raw());
            }
            options.put(name, preserved);
            commands.node(name, "enabled").raw(false);
        }
        config.save();

        restartGroups();

        CommentedConfigurationNode reloaded = config.node().node("commands");
        for (String name : EXPECTED_COMMANDS) {
            assertNull(CommandManager.getDescriptor(name), "Disabled command is still registered: " + name);
            for (String alias : aliases.get(name)) {
                assertNull(CommandManager.getDescriptor(alias),
                        "Alias '" + alias + "' of disabled command '" + name + "' is still registered");
            }
            for (Map.Entry<String, Object> option : options.get(name).entrySet()) {
                assertEquals(option.getValue(), reloaded.node(name, option.getKey()).raw(),
                        "Disabling command '" + name + "' changed its " + option.getKey());
            }
        }
    }

    @Test
    @DisplayName("Generates the packaged defaults from an empty configuration")
    void generatesPackagedDefaultsFromEmptyConfiguration() throws IOException {
        Path referenceFile = directory.resolve("reference.yml");
        copyPackagedConfig(referenceFile);
        Config<CommentedConfigurationNode> reference =
                new Config<>(referenceFile, CommentedConfigurationNode.class).load();

        releaseServices();

        config = new Config<>(directory.resolve("empty.yml"), CommentedConfigurationNode.class).load();
        registerAll();
        config.save();
        config.load();

        assertEquals(reference.node().raw(), config.node().raw(),
                "Defaults generated from an empty configuration differ from the packaged config.yml");
        assertTrue(config.node().node("custom-commands").isMap(),
                "Registration must materialize the custom-commands root");
    }

    @Test
    @DisplayName("Registers a text command from a text-only custom-commands entry")
    void registersTextCommandFromTextOnlyEntry() {
        config.node().node("custom-commands", "website", "text").raw("Welcome to the website.");
        config.save();
        restartGroups();

        CommandDescriptor website = CommandManager.getDescriptor("website");
        assertNotNull(website, "Text command was not registered");
        assertEquals(List.of("survivex.website"), website.permissions());

        CommentedConfigurationNode websiteConfig = config.node().node("custom-commands", "website");
        assertEquals("Welcome to the website.", websiteConfig.node("text").raw());
        assertEquals("survivex.website", websiteConfig.node("permission").raw());
        assertEquals(Boolean.TRUE, websiteConfig.node("enabled").raw());
        assertTrue(websiteConfig.node("aliases").isList(), "Default aliases must be a list");
        Object cooldown = websiteConfig.node("cooldown-seconds").raw();
        assertTrue(cooldown instanceof Number, "Default cooldown must be numeric");
        assertEquals(0, ((Number) cooldown).intValue());
        for (String option : List.of("enabled", "aliases", "help", "usage", "permission", "cooldown-seconds")) {
            assertFalse(websiteConfig.node(option).virtual(), "Missing generated option: " + option);
        }
        assertTrue(config.node().node("commands", "website").virtual(),
                "Custom commands must not create built-in command settings");

        assertEquals("Welcome to the website.", CommandManager.dispatchCommand("website", CONSOLE));
    }

    @Test
    @DisplayName("Applies aliases, help, usage, cooldown and empty permission to a text command")
    void appliesCustomTextCommandOverrides() {
        String template = "First line\\nSecond line";
        String rendered = "First line\nSecond line";
        CommentedConfigurationNode website = config.node().node("custom-commands", "website");
        website.node("text").raw(template);
        website.node("aliases").raw(List.of("site"));
        website.node("help").raw("Shows the community website.");
        website.node("usage").raw("/website [page]");
        website.node("cooldown-seconds").raw(7);
        website.node("permission").raw("");
        website.node("enabled").raw(true);
        config.save();
        restartGroups();

        CommandDescriptor descriptor = CommandManager.getDescriptor("website");
        assertNotNull(descriptor, "Text command was not registered");
        assertTrue(descriptor.permissions().isEmpty(), "An explicitly empty permission must stay unrestricted");
        assertEquals(7L, descriptor.cooldown());
        assertEquals(TimeUnit.SECONDS, descriptor.cooldownUnit());
        assertEquals("website", CommandManager.getDescriptor("site").name());
        assertEquals("Shows the community website.", descriptor.description());
        assertEquals(template, config.node().node("custom-commands", "website", "text").raw(),
                "The stored template must keep the literal backslash-n sequence");
        assertEquals(rendered, CommandManager.dispatchCommand("website", CONSOLE));
        assertEquals(rendered, CommandManager.dispatchCommand("site", CONSOLE));
        assertTrue(config.node().node("commands", "website").virtual(),
                "Custom commands must not create built-in command settings");

        String targetedHelp = CommandManager.describeTargetedHelp("help website", CONSOLE);
        assertNotNull(targetedHelp, "Targeted help for the text command was not produced");
        assertTrue(targetedHelp.contains("Shows the community website."),
                "Targeted help does not contain the custom help: " + targetedHelp);
        assertEquals(1, countOccurrences(targetedHelp, "/website [page]"),
                "Targeted help must show the custom usage once: " + targetedHelp);
    }

    @Test
    @DisplayName("Skips disabled, malformed and built-in-conflicting text commands")
    void skipsInvalidAndConflictingTextCommands() {
        CommentedConfigurationNode custom = config.node().node("custom-commands");
        custom.node("broken").raw("not a map");
        custom.node("listy").raw(List.of("not", "a", "map"));
        custom.node("off", "text").raw("Should stay disabled");
        custom.node("off", "enabled").raw(false);
        custom.node("home", "text").raw("Cannot shadow the built-in home");
        custom.node("mine", "text").raw("Alias must not shadow the built-in tsp");
        custom.node("mine", "aliases").raw(List.of("tsp"));
        custom.node("later", "text").raw("Later commands still work");
        config.save();
        restartGroups();

        assertNull(CommandManager.getDescriptor("broken"));
        assertNull(CommandManager.getDescriptor("listy"));
        assertNull(CommandManager.getDescriptor("off"));
        assertTrue(CommandManager.getDescriptor("home").aliases().contains("thome"),
                "A custom command must not shadow the built-in home");
        assertEquals("spawn", CommandManager.getDescriptor("tsp").name(),
                "A custom alias must not shadow a built-in alias");
        assertNotNull(CommandManager.getDescriptor("later"),
                "An invalid entry blocked a later valid command");
        assertEquals("Later commands still work", CommandManager.dispatchCommand("later", CONSOLE));
    }

    @Test
    @DisplayName("Rejects console promo and referral commands without database writes")
    void rejectsConsoleRewardCommandsWithoutDatabaseWrites() {
        String playerOnly = plain(commandMessage("player-only"));
        int changesBefore = totalChanges();

        for (String input : List.of("promo TESTCODE", "redeem TESTCODE", "ref claim", "referral claim")) {
            assertEquals(playerOnly, CommandManager.dispatchCommand(input, CONSOLE),
                    "Unexpected console reply for: " + input);
        }

        assertEquals(changesBefore, totalChanges(),
                "Rejected console commands must not modify the database");
    }

    @Test
    @DisplayName("Rejects invalid console usage of the new world, health, mail, moderation and travel commands")
    void rejectsInvalidConsoleUsageOfNewCommands() {
        String playerOnly = plain(commandMessage("player-only"));
        int changesBefore = totalChanges();
        for (String name : List.of("mail", "mutelist", "gaglist", "banlist",
                "tpoffline", "homeother", "renamehome", "delhomeother", "warpinfo",
                "infection", "cure", "vehicle", "corpses", "cleanitems", "chunkinfo", "worldinfo")) {
            String usage = CommandManager.dispatchCommand(name + " help", CONSOLE);
            assertNotNull(usage, "No usage for command: " + name);
            String reply = CommandManager.dispatchCommand(name + " extra invalid arguments", CONSOLE);
            assertNotNull(reply, "No reply for invalid console usage of: " + name);
            assertTrue(usage.equals(reply) || playerOnly.equals(reply),
                    "Unexpected console reply for '" + name + "': " + reply);
        }

        assertEquals(changesBefore, totalChanges(),
                "Rejected console usage must not modify the database");
    }

    @Test
    @DisplayName("Migrates the legacy cure alias from heal on start and reload without mixing permissions")
    void migratesLegacyCureAliasFromHealOnStartAndReload() {
        CommentedConfigurationNode commands = config.node().node("commands");
        commands.node("heal", "aliases").raw(List.of("medic", "/Cure", " cure "));
        commands.node("cure", "aliases").raw(List.of("knox"));
        commands.node("heal", "permission").raw("survivex.health.heal");
        commands.node("cure", "permission").raw("survivex.health.cure");
        config.save();

        restartGroups();

        assertHealAliasesMigrated(List.of("medic"));
        assertHealAndCurePermissionsAreSeparate();

        Config<CommentedConfigurationNode> disk =
                new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
        disk.node().node("commands", "heal", "aliases").raw(List.of("medic", " cure ", "doctor"));
        disk.save();

        String success = plain(commandMessage("sx-reload-success"));
        int placeholder = success.indexOf('{');
        String successPrefix = placeholder < 0 ? success : success.substring(0, placeholder);
        String reload = CommandManager.dispatchCommand("sx reload", CONSOLE);
        assertNotNull(reload, "No reply for /sx reload");
        assertTrue(reload.startsWith(successPrefix), "The reload did not report success: " + reload);

        assertHealAliasesMigrated(List.of("medic", "doctor"));
        assertHealAndCurePermissionsAreSeparate();
    }

    @Test
    @DisplayName("Creates promo codes from every console alias and persists them without YAML writes")
    void createsPromoCodesFromConsoleAliasesWithoutYamlWrites() {
        Object codesBefore = config.node().node("promo-codes").raw();

        assertReplyContains("createpromo KIT-CODE kit starter uses=0 per-account=1 expires=7d", "kit-code");
        assertReplyContains("promocreate PERM-CODE permission survivex.test.duration per-account=1 duration=30d",
                "perm-code");
        assertReplyContains("addpromo EVENT-CODE event SurviveX_TestEvent uses=10", "event-code");

        assertEquals(3, worldPromoCount(), "Created promo codes must persist in world_promos");
        assertEquals(codesBefore, config.node().node("promo-codes").raw(),
                "Creating a promo code must not write to config.yml");
    }

    @Test
    @DisplayName("Rejects malformed createpromo input and unknown kits without database writes")
    void rejectsMalformedCreatePromoInputAndUnknownKits() {
        String usage = String.valueOf(config.node().node("commands", "createpromo", "usage").raw());

        assertEquals(usage, CommandManager.dispatchCommand("createpromo only-a-code", CONSOLE));
        assertEquals(usage, CommandManager.dispatchCommand("promocreate code kit", CONSOLE));
        assertEquals(0, worldPromoCount(), "Malformed input must not write to the database");

        assertReplyContains("addpromo GHOST kit missing-kit", "missing-kit");
        assertEquals(0, worldPromoCount(), "An unknown kit must not write to the database");
    }

    @Test
    @DisplayName("Refuses to overwrite configured, invalid or existing promo codes")
    void refusesToOverwriteConfiguredInvalidAndExistingPromoCodes() {
        config.node().node("promo-codes", "CONFIGURED", "reward", "kit").raw("starter");
        config.node().node("promo-codes", "LEGACY").raw("not a map");
        config.save();
        restartGroups();
        Object codesBefore = config.node().node("promo-codes").raw();

        assertReplyContains("createpromo configured kit starter", "configured");
        assertReplyContains("promocreate legacy kit starter", "legacy");
        assertEquals(0, worldPromoCount(), "Configured ids must never be written to the database");

        assertReplyContains("addpromo fresh kit starter", "fresh");
        assertReplyContains("createpromo FRESH kit starter", "fresh");
        assertEquals(1, worldPromoCount(), "Only the first runtime creation may be stored");
        assertEquals(codesBefore, config.node().node("promo-codes").raw(),
                "Refused and created codes must not write to config.yml");
    }

    @Test
    @DisplayName("Reloads promo settings from disk and keeps a disabled world code reserved")
    void reloadsPromoSettingsFromDiskAndKeepsDisabledWorldCodeReserved() {
        assertReplyContains("createpromo EXAMPLE kit starter uses=12", "example");
        assertEquals(1, worldPromoCount(), "The world promo code must be stored before the reload");

        Config<CommentedConfigurationNode> disk =
                new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
        CommentedConfigurationNode commands = disk.node().node("commands");
        commands.node("createpromo", "enabled").raw(false);
        commands.node("promoinfo", "aliases").raw(List.of("inspectpromo"));
        disk.save();

        String success = plain(commandMessage("sx-reload-success"));
        int placeholder = success.indexOf('{');
        String successPrefix = placeholder < 0 ? success : success.substring(0, placeholder);
        String reload = CommandManager.dispatchCommand("sx reload", CONSOLE);
        assertNotNull(reload, "No reply for /sx reload");
        assertTrue(reload.startsWith(successPrefix), "The reload did not report success: " + reload);

        assertNull(CommandManager.getDescriptor("createpromo"),
                "The disabled create command is still registered");
        assertNull(CommandManager.getDescriptor("promocreate"),
                "An alias of the disabled create command is still registered");
        assertNull(CommandManager.getDescriptor("addpromo"),
                "An alias of the disabled create command is still registered");
        CommandDescriptor inspect = CommandManager.getDescriptor("inspectpromo");
        assertNotNull(inspect, "The configured alias of /promoinfo was not registered");
        assertEquals("promoinfo", inspect.name(), "The configured alias belongs to another command");

        String info = CommandManager.dispatchCommand("inspectpromo Example", CONSOLE);
        assertNotNull(info, "No reply for /inspectpromo");
        assertTrue(info.toLowerCase(Locale.ROOT).contains("example"),
                "The stored code is not described after the reload: " + info);
        assertTrue(info.contains("12") && info.contains("starter"),
                "The stored limit or kit reward was lost after the reload: " + info);

        assertEquals(plain(commandMessage("promo-delete-disabled")).replace("{0}", "example"),
                CommandManager.dispatchCommand("delpromo EXAMPLE", CONSOLE));
        assertEquals(1, worldPromoCount(), "Disabling a code must keep its stored definition");

        String disabled = CommandManager.dispatchCommand("inspectpromo EXAMPLE", CONSOLE);
        assertNotNull(disabled, "No reply for /inspectpromo after disabling");
        assertTrue(disabled.toLowerCase(Locale.ROOT).contains("example"),
                "The disabled code is no longer described: " + disabled);
        assertTrue(disabled.contains("12") && disabled.contains("starter"),
                "The disabled code lost its definition: " + disabled);

        Config<CommentedConfigurationNode> reenabled =
                new Config<>(config.getFile(), CommentedConfigurationNode.class).load();
        reenabled.node().node("commands", "createpromo", "enabled").raw(true);
        reenabled.save();

        String secondReload = CommandManager.dispatchCommand("sx reload", CONSOLE);
        assertNotNull(secondReload, "No reply for /sx reload after re-enabling");
        assertTrue(secondReload.startsWith(successPrefix),
                "The second reload did not report success: " + secondReload);
        assertNotNull(CommandManager.getDescriptor("createpromo"),
                "The re-enabled create command was not registered");

        assertEquals(plain(commandMessage("createpromo-duplicate")).replace("{0}", "example"),
                CommandManager.dispatchCommand("createpromo EXAMPLE kit starter uses=12", CONSOLE),
                "A disabled code must not be created again under the same key");
        assertEquals(1, worldPromoCount(), "The disabled code must not be reissued under the same key");
    }

    @Test
    @DisplayName("Runs the referrals leaderboard on the fresh database")
    void runsReferralsLeaderboardOnFreshDatabase() {
        String reply = CommandManager.dispatchCommand("leaderboard referrals", CONSOLE);
        assertNotNull(reply, "The leaderboard alias was not dispatched");

        Object emptyMessage = config.node().node("messages", "stats-top-empty").raw();
        if (emptyMessage instanceof String text && !text.isBlank()) {
            assertEquals(plain(text), reply, "Unexpected empty referrals leaderboard reply");
        }
    }

    /**
     * Simulates a plugin restart: stops the services, reloads the saved file and registers again.
     */
    private void restartGroups() {
        releaseServices();
        config.load();
        registerAll();
        config.save();
    }

    /**
     * Registers the groups in the same order as the plugin entrypoint.
     * <p>
     * Player history and kill counters are started because they own commands and repeating tasks;
     * the tasks are queued in memory and never ticked here. Places and restrictions keep their
     * event listeners detached because those listeners need a live server. Configured text-only
     * commands are registered last, after every built-in group.
     */
    private void registerAll() {
        CommandBook book = new CommandBook(owner, config.node());
        Places places = new Places(database);
        TravelCommands.register(book, places);
        Restrictions restrictions = new Restrictions(database);
        ModerationCommands.register(book, restrictions);
        KitCommands.register(book, database);
        InventoryCommands.register(book);
        HealthCommands.register(book);
        InfoCommands.register(book, database);
        history = new PlayerHistory(database);
        history.start(book);
        RoleCommands.register(book);
        PermissionCommands.register(book);
        PromoCommands.register(book, database);
        ReferralCommands.register(book, database, history);
        counters = new KillCounters(database);
        counters.start(book.owner());
        StatsCommands.register(book, database, history, counters);
        WorldCommands.register(book);
        VehicleCommands.register(book);
        CleanupCommands.register(book);
        BackupCommands.register(book, database, () -> history.checkpointForBackup(counters));
        ChunkCommands.register(book);
        DailyCommands.register(book, database);
        SocialCommands.register(book);
        MailCommands.register(book, database);
        WipeCommands wipe = new WipeCommands(book);
        wipe.register();
        book.registerManagement(config);
        book.registerTextCommands();
    }

    /**
     * Stops the plugin services and removes their command, event and scheduler registrations.
     * <p>
     * Kill counters stop before history so the database can be closed by the base class afterwards.
     * The shared scheduler is never shut down; only tasks owned by this test are cancelled. The
     * backup coordinator and the chunk queue are shut down after unregistration so no plugin worker
     * outlives the test.
     */
    private void releaseServices() {
        if (owner == null) {
            return;
        }
        if (counters != null) {
            counters.stop();
            counters = null;
        }
        if (history != null) {
            history.stop();
            history = null;
        }
        Scheduler.get().cancelAll(owner);
        CommandManager.unregisterAll(owner);
        EventManager.unregisterAll(owner);
        BackupCommands.shutdown();
        ChunkCommands.shutdown();
    }

    /**
     * Reads the aliases generated into {@code commands.<name>.aliases} during registration.
     *
     * @param name primary command name
     * @return configured aliases in file order
     */
    private Set<String> configuredAliases(String name) {
        Object raw = config.node().node("commands", name, "aliases").raw();
        assertTrue(raw instanceof List<?>, "Aliases are missing or not a list for command: " + name);
        Set<String> aliases = new LinkedHashSet<>();
        for (Object value : (List<?>) raw) {
            assertTrue(value instanceof String, "Alias is not a string for command: " + name);
            aliases.add((String) value);
        }
        return aliases;
    }

    /**
     * Reads the help text generated into {@code commands.<name>.help} during registration.
     *
     * @param name primary command name
     * @return configured help text
     */
    private String configuredHelp(String name) {
        Object raw = config.node().node("commands", name, "help").raw();
        assertTrue(raw instanceof String, "Help is missing or not a string for command: " + name);
        return (String) raw;
    }

    /**
     * Checks that the packaged configuration retains its header and lists every expected command.
     *
     * @param packaged loaded packaged configuration used by the registration tests
     */
    private void verifyPackagedConfig(Config<CommentedConfigurationNode> packaged) {
        String header = packaged.node().comment();
        assertNotNull(header, "The packaged config.yml header was lost during load");
        assertTrue(header.contains("SurviveX"), "Unexpected config.yml header: " + header);
        CommentedConfigurationNode commands = packaged.node().node("commands");
        assertTrue(commands.isMap(), "config.yml must declare commands as a map");
        assertTrue(packaged.node().node("custom-commands").isMap(),
                "config.yml must declare custom-commands as a map");
        Set<String> names = new LinkedHashSet<>();
        for (Object name : commands.childrenMap().keySet()) {
            names.add(String.valueOf(name));
        }
        assertEquals(new LinkedHashSet<>(EXPECTED_COMMANDS), names,
                "The packaged config.yml must contain all " + EXPECTED_COMMANDS.size() + " commands");
    }

    /**
     * Dispatches a console command and checks that its reply mentions the expected fragment.
     *
     * @param input    command line without the leading slash
     * @param fragment text expected inside the reply
     */
    private void assertReplyContains(String input, String fragment) {
        String reply = CommandManager.dispatchCommand(input, CONSOLE);
        assertNotNull(reply, "No reply for: " + input);
        assertTrue(reply.contains(fragment), "Unexpected reply for '" + input + "': " + reply);
    }

    /**
     * Checks that the heal alias list lost the legacy cure trigger while keeping user aliases.
     *
     * @param expectedAliases aliases that must remain in the configuration and in the registration
     */
    private void assertHealAliasesMigrated(List<String> expectedAliases) {
        assertEquals(expectedAliases, config.node().node("commands", "heal", "aliases").raw(),
                "The legacy cure alias was not removed from heal");
        CommandDescriptor heal = CommandManager.getDescriptor("heal");
        assertNotNull(heal, "The heal command was not registered");
        assertFalse(heal.aliases().contains("cure"), "Heal still owns the cure trigger");
        for (String alias : expectedAliases) {
            CommandDescriptor resolved = CommandManager.getDescriptor(alias);
            assertNotNull(resolved, "The user alias '" + alias + "' of heal was not registered");
            assertEquals("heal", resolved.name(), "Alias '" + alias + "' belongs to another command");
        }
        CommandDescriptor cure = CommandManager.getDescriptor("cure");
        assertNotNull(cure, "The cure command was not registered");
        assertEquals("cure", cure.name(), "The cure trigger belongs to another command");
        assertEquals("cure", CommandManager.getDescriptor("knox").name(),
                "The user alias of cure was not registered");
    }

    /**
     * Checks that healing wounds and curing the Knox infection keep their own permissions.
     */
    private void assertHealAndCurePermissionsAreSeparate() {
        assertEquals(List.of("survivex.health.heal"),
                CommandManager.getDescriptor("heal").permissions(),
                "The heal command does not keep its own permission");
        assertEquals(List.of("survivex.health.cure"),
                CommandManager.getDescriptor("cure").permissions(),
                "The cure command does not keep its own permission");
    }

    /**
     * Counts promotional codes stored in the world database.
     *
     * @return number of rows in {@code world_promos}
     */
    private int worldPromoCount() {
        return database.query("SELECT COUNT(*) FROM world_promos", row -> row.getInt(1)).get(0);
    }

    /**
     * Returns the number of rows changed on the shared connection since it was opened.
     *
     * @return SQLite {@code total_changes()} value
     */
    private int totalChanges() {
        return database.query("SELECT total_changes()", row -> row.getInt(1)).get(0);
    }

    /**
     * Resolves how {@code CommandBook.text} renders a configured message without arguments.
     *
     * @param key message key inside the {@code messages} section
     * @return configured non-blank text, or the key itself when no text is configured
     */
    private String commandMessage(String key) {
        Object raw = config.node().node("messages", key).raw();
        return raw instanceof String text && !text.isBlank() ? text : key;
    }

    /**
     * Counts non-overlapping occurrences of a fragment inside a text.
     *
     * @param text     searched text
     * @param fragment fragment to find
     * @return number of occurrences
     */
    private static int countOccurrences(String text, String fragment) {
        int count = 0;
        int index = text.indexOf(fragment);
        while (index >= 0) {
            count++;
            index = text.indexOf(fragment, index + fragment.length());
        }
        return count;
    }

    /**
     * Copies the packaged {@code config.yml} into the temporary directory.
     *
     * @param target destination inside the JUnit temporary directory
     * @throws IOException if the resource cannot be copied
     */
    private static void copyPackagedConfig(Path target) throws IOException {
        try (InputStream input = CommandRegistrationTest.class.getResourceAsStream("/config.yml")) {
            assertNotNull(input, "Packaged config.yml is missing from the module resources");
            Files.copy(input, target);
        }
    }
}
