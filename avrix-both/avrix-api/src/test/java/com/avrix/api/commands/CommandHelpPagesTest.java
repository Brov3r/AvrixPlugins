package com.avrix.api.commands;

import com.avrix.api.permissions.ExtendedRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import zombie.characters.Capability;
import zombie.characters.IsoPlayer;
import zombie.commands.CommandHelp;
import zombie.commands.CommandName;
import zombie.commands.DisabledCommand;
import zombie.commands.RequiredCapability;
import zombie.core.Color;
import zombie.core.raknet.UdpConnection;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CommandHelpPagesTest {

    private static final Object OWNER = new Object();
    private static final String CHAT_SEPARATOR = " <LINE> ";
    private static final String PAGE_ERROR = "Page must be between 1 and 2.";

    @AfterEach
    void tearDown() {
        CommandManager.unregisterAll(OWNER);
    }

    @Test
    void paginatesVanillaThenAvrixCommandsAtTheBoundary() {
        for (int index = 1; index <= 12; index++) {
            register("a%02d".formatted(index), null, "d-a%02d".formatted(index), null, CommandScope.BOTH);
        }

        String pageOne = render(null, CommandSource.serverConsole(),
                NativeGamma.class, NativeAlpha.class, NativeBeta.class);

        assertThat(pageOne).startsWith("Commands (page 1/2)");
        assertThat(pageOne).contains("* /alpha : alpha-help");
        assertThat(pageOne).contains("* /a01 : d-a01");
        assertThat(pageOne).contains("* /a07 : d-a07");
        assertThat(pageOne).doesNotContain("* /a08");
        assertThat(pageOne.indexOf("* /alpha")).isLessThan(pageOne.indexOf("* /beta"));
        assertThat(pageOne.indexOf("* /beta")).isLessThan(pageOne.indexOf("* /gamma"));
        assertThat(pageOne.indexOf("* /gamma")).isLessThan(pageOne.indexOf("* /a01"));
        assertThat(pageOne.indexOf("* /a01")).isLessThan(pageOne.indexOf("* /a07"));
        assertThat(pageOne).contains("\n");

        String pageTwo = render("2", CommandSource.serverConsole(),
                NativeGamma.class, NativeAlpha.class, NativeBeta.class);

        assertThat(pageTwo).startsWith("Commands (page 2/2)");
        assertThat(pageTwo).contains("* /a08 : d-a08");
        assertThat(pageTwo).contains("* /a12 : d-a12");
        assertThat(pageTwo).doesNotContain("* /a07");
        assertThat(pageTwo).doesNotContain("* /alpha");
        assertThat(pageTwo.indexOf("* /a08")).isLessThan(pageTwo.indexOf("* /a12"));

        UdpConnection chat = connection("ChatUser", role());
        String chatPage = render("1", CommandSource.of(chat),
                NativeGamma.class, NativeAlpha.class, NativeBeta.class);

        assertThat(chatPage).contains(CHAT_SEPARATOR);
        assertThat(chatPage).doesNotContain("\n");
    }

    @Test
    void hidesAnOverriddenVanillaCommandInsteadOfDuplicatingIt() {
        register("save", null, "plugin-save", null, CommandScope.BOTH);

        String page = render(null, CommandSource.serverConsole(), NativeSave.class);

        assertThat(page).contains("* /save : plugin-save");
        assertThat(page).doesNotContain("native-save");
        assertThat(count(page, "* /save")).isEqualTo(1);
    }

    @Test
    void filtersScopePermissionsAndNativeCapabilities() {
        ExtendedRole role = role();
        role.addCapability(Capability.AddItem);
        role.addPermission("help.allowed");
        UdpConnection player = connection("HelpUser", role);

        register("save", null, "plugin-save", null, CommandScope.BOTH);
        register("granted", null, "granted-help", "help.allowed", CommandScope.BOTH);
        register("denied", null, "denied-help", "help.secret", CommandScope.BOTH);
        register("consoleonly", null, "console-help", null, CommandScope.CONSOLE);
        register("chatonly", null, "chat-help", null, CommandScope.CHAT);

        String page = render(null, CommandSource.of(player),
                NativeSave.class, NativeAllowed.class, NativeDenied.class, NativeDisabled.class);

        assertThat(page).contains("* /save : plugin-save");
        assertThat(page).contains("* /granted : granted-help");
        assertThat(page).contains("* /chatonly : chat-help");
        assertThat(page).contains("* /native-allowed : native-allowed-help");
        assertThat(page).doesNotContain("native-save");
        assertThat(page).doesNotContain("denied-help");
        assertThat(page).doesNotContain("console-help");
        assertThat(page).doesNotContain("native-denied-help");
        assertThat(page).doesNotContain("native-disabled-help");

        role.addPermission("help.secret");

        assertThat(render(null, CommandSource.of(player))).contains("* /denied : denied-help");

        role.cleanCapability();

        assertThat(render(null, CommandSource.of(player), NativeAllowed.class))
                .doesNotContain("native-allowed-help");

        String console = render(null, CommandSource.serverConsole(),
                NativeDisabled.class, NativeAllowed.class);

        assertThat(console).contains("* /consoleonly : console-help");
        assertThat(console).contains("* /native-allowed : native-allowed-help");
        assertThat(console).doesNotContain("chat-help");
        assertThat(console).doesNotContain("native-disabled-help");
    }

    @Test
    void filtersDeniedCommandsBeforeCountingPagesAndFollowsRoleChanges() {
        ExtendedRole role = role();
        UdpConnection player = connection("PageUser", role);

        for (int index = 0; index < 10; index++) {
            register("v%02d".formatted(index), null, "visible-help", null, CommandScope.BOTH);
        }
        register("zz-secret", null, "secret-help", "help.secret", CommandScope.BOTH);

        String firstPage = render(null, CommandSource.of(player));

        assertThat(firstPage).startsWith("Commands (page 1/1)");
        assertThat(firstPage).doesNotContain("secret-help");
        assertThat(render("2", CommandSource.of(player)))
                .isEqualTo("Page must be between 1 and 1.");

        role.addPermission("help.secret");

        assertThat(render(null, CommandSource.of(player)))
                .startsWith("Commands (page 1/2)");
        assertThat(render("2", CommandSource.of(player)))
                .startsWith("Commands (page 2/2)")
                .contains("* /zz-secret : secret-help");
    }

    @Test
    void rendersCustomPrefixesAndUsesChatOrConsoleSeparators() {
        register("special", "!", "special-help", null, CommandScope.BOTH);

        UdpConnection player = connection("ChatUser", role());

        String chatPage = render(null, CommandSource.of(player));

        assertThat(chatPage).contains("* !special : special-help");
        assertThat(chatPage).contains(CHAT_SEPARATOR);
        assertThat(chatPage).doesNotContain("\n");

        String consolePage = render(null, CommandSource.serverConsole());

        assertThat(consolePage).contains("* !special : special-help");
        assertThat(consolePage).contains("\n");
        assertThat(consolePage).doesNotContain(CHAT_SEPARATOR);

        String rconPage = render("1", CommandSource.rcon());

        assertThat(rconPage).contains("\n");
        assertThat(rconPage).doesNotContain(CHAT_SEPARATOR);
    }

    @Test
    void rejectsInvalidPagesAndDoesNotTreatNamesAsPages() {
        for (int index = 1; index <= 12; index++) {
            register("p%02d".formatted(index), null, "page-help", null, CommandScope.BOTH);
        }

        assertThat(render(null, CommandSource.serverConsole()))
                .startsWith("Commands (page 1/2)");
        assertThat(render("2", CommandSource.serverConsole()))
                .startsWith("Commands (page 2/2)");
        assertThat(render("0", CommandSource.serverConsole())).isEqualTo(PAGE_ERROR);
        assertThat(render("3", CommandSource.serverConsole())).isEqualTo(PAGE_ERROR);
        assertThat(render("99999999999999999999", CommandSource.serverConsole()))
                .isEqualTo(PAGE_ERROR);
        assertThat(render("save", CommandSource.serverConsole())).isNull();
        assertThat(render("abc", CommandSource.serverConsole())).isNull();
        assertThat(render("\uFF12", CommandSource.serverConsole())).isNull();
    }

    @Test
    void rendersAnEmptyPage() {
        String page = render(null, CommandSource.serverConsole());

        assertThat(page).startsWith("Commands (page 1/");
        assertThat(page).doesNotContain("* ");
    }

    @Test
    void keepsNumericArgumentsOutOfTargetedHelp() {
        register("2", null, "numeric-help", null, CommandScope.BOTH);

        assertThat(CommandManager.describeTargetedHelp("/help 2", CommandSource.serverConsole())).isNull();

        String targeted = CommandManager.describeTargetedHelp("/help /2", CommandSource.serverConsole());

        assertThat(targeted).isNotNull().contains("/2").contains("numeric-help");
    }

    @Test
    void shadowsANativeCommandEvenWhenTheOverridingSlashCommandIsHidden() {
        String nativeOnly = render(null, CommandSource.serverConsole(), NativeSave.class);
        assertThat(nativeOnly).contains("* /save : native-save");

        register("save", "!", "custom-save", null, CommandScope.BOTH);

        String both = render(null, CommandSource.serverConsole(), NativeSave.class);
        assertThat(both).contains("* /save : native-save");
        assertThat(both).contains("* !save : custom-save");

        CommandManager.register(OWNER, context -> "ok", CommandMetadata.builder()
                .name("store")
                .aliases("save")
                .description("hidden-store")
                .scope(CommandScope.CHAT)
                .overrideVanilla(true)
                .build());

        String shadowed = render(null, CommandSource.serverConsole(), NativeSave.class);
        assertThat(shadowed).contains("* !save : custom-save");
        assertThat(shadowed).doesNotContain("* /save :");
        assertThat(shadowed).doesNotContain("native-save");
        assertThat(shadowed).doesNotContain("hidden-store");
    }

    @Test
    void filtersNativeCommandsByPlayerRoleWithoutAConnection() {
        ExtendedRole role = role();
        IsoPlayer player = player("ClientUser", role);
        List<CommandSource> sources = List.of(
                CommandSource.client(player),
                new CommandSource(CommandSource.Type.PLAYER, "ClientUser", player, null, "Client"));

        for (CommandSource source : sources) {
            assertThat(render(null, source, NativeAllowed.class)).doesNotContain("native-allowed-help");

            role.addCapability(Capability.AddItem);
            assertThat(render(null, source, NativeAllowed.class))
                    .contains("* /native-allowed : native-allowed-help");
            role.cleanCapability();
        }
    }

    private static String render(String argument, CommandSource source, Class<?>... nativeCommands) {
        return CommandHelpPages.render(argument, source, List.of(nativeCommands));
    }

    private static void register(String name, String prefix, String description, String permission,
                                 CommandScope scope) {
        CommandMetadata.Builder builder = CommandMetadata.builder()
                .name(name)
                .description(description)
                .scope(scope)
                .overrideVanilla(true);
        if (prefix != null) {
            builder.prefix(prefix);
        }
        if (permission != null) {
            builder.permission(permission);
        }
        CommandManager.register(OWNER, context -> "ok", builder.build());
    }

    private static int count(String text, String needle) {
        int count = 0;
        int index = text.indexOf(needle);
        while (index >= 0) {
            count++;
            index = text.indexOf(needle, index + needle.length());
        }
        return count;
    }

    private static UdpConnection connection(String username, ExtendedRole role) {
        UdpConnection connection = mock(UdpConnection.class);
        IsoPlayer player = player(username, role);
        when(connection.getUserName()).thenReturn(username);
        when(connection.getRole()).thenReturn(role);
        connection.players = new IsoPlayer[]{player};
        return connection;
    }

    private static IsoPlayer player(String username, ExtendedRole role) {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn(username);
        when(player.getRole()).thenReturn(role);
        return player;
    }

    private static ExtendedRole role() {
        return new ExtendedRole("HelpRole", "HelpRole", Color.white);
    }

    @CommandName(name = "alpha")
    @CommandHelp(helpText = "alpha-help", shouldTranslated = false)
    private static final class NativeAlpha {
    }

    @CommandName(name = "beta")
    @CommandHelp(helpText = "beta-help", shouldTranslated = false)
    private static final class NativeBeta {
    }

    @CommandName(name = "gamma")
    @CommandHelp(helpText = "gamma-help", shouldTranslated = false)
    private static final class NativeGamma {
    }

    @CommandName(name = "save")
    @CommandHelp(helpText = "native-save", shouldTranslated = false)
    private static final class NativeSave {
    }

    @CommandName(name = "native-allowed")
    @CommandHelp(helpText = "native-allowed-help", shouldTranslated = false)
    @RequiredCapability(requiredCapability = Capability.AddItem)
    private static final class NativeAllowed {
    }

    @CommandName(name = "native-denied")
    @CommandHelp(helpText = "native-denied-help", shouldTranslated = false)
    @RequiredCapability(requiredCapability = Capability.BanUnbanUser)
    private static final class NativeDenied {
    }

    @CommandName(name = "native-disabled")
    @CommandHelp(helpText = "native-disabled-help", shouldTranslated = false)
    @DisabledCommand
    private static final class NativeDisabled {
    }
}
