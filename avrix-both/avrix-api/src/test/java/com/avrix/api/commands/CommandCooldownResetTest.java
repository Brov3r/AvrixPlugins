package com.avrix.api.commands;

import com.avrix.api.permissions.ExtendedRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import zombie.characters.IsoPlayer;
import zombie.core.Color;
import zombie.core.raknet.UdpConnection;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CommandCooldownResetTest {

    private static final Object OWNER = new Object();
    private static final long COOLDOWN_SECONDS = 60;
    private static final String COOLDOWN_TEXT = "on cooldown";

    @AfterEach
    void tearDown() {
        CommandManager.unregisterAll(OWNER);
        CommandManager.resetCooldowns();
    }

    @Test
    void resetsOnlyTheRootTimerOfTheMatchingPlayer() {
        registerShopAndOther();
        UdpConnection alice = connection("AliceUser");
        UdpConnection bob = connection("BobUser");

        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertThat(execute("/shop buy", alice)).isEqualTo("bought");
        assertThat(execute("/other", alice)).isEqualTo("other");
        assertThat(execute("/shop", bob)).isEqualTo("shop");

        assertThat(CommandManager.resetCooldown("/store", "alice")).isZero();
        assertOnCooldown(execute("/shop", alice));
        assertThat(CommandManager.resetCooldown("/store", " ALICEUSER ")).isEqualTo(1);
        assertThat(CommandManager.resetCooldown("/store", "aliceuser")).isZero();

        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertOnCooldown(execute("/shop", bob));
        assertOnCooldown(execute("/shop buy", alice));
        assertOnCooldown(execute("/other", alice));

        assertThat(CommandManager.resetCooldown(null, "aliceuser")).isZero();
        assertThat(CommandManager.resetCooldown("", "aliceuser")).isZero();
        assertThat(CommandManager.resetCooldown("   ", "aliceuser")).isZero();
        assertThat(CommandManager.resetCooldown("missing", "aliceuser")).isZero();
        assertThat(CommandManager.resetCooldown("shop missing", "aliceuser")).isZero();
        assertOnCooldown(execute("/shop", alice));
        assertThat(CommandManager.resetCooldown("shop buy extra", "aliceuser")).isZero();
        assertOnCooldown(execute("/shop buy", alice));
    }

    @Test
    void resetsOnlyTheSelectedSubcommandAcrossAliases() {
        registerShopAndOther();
        UdpConnection alice = connection("AliceUser");

        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertThat(execute("/shop buy", alice)).isEqualTo("bought");
        assertThat(execute("/shop sell", alice)).isEqualTo("sold");
        assertThat(execute("/other", alice)).isEqualTo("other");

        assertThat(CommandManager.resetCooldown("  /STORE PURCHASE  ", "aliceuser")).isEqualTo(1);
        assertThat(CommandManager.resetCooldown("/store purchase", "aliceuser")).isZero();

        assertThat(execute("/shop buy", alice)).isEqualTo("bought");
        assertOnCooldown(execute("/shop sell", alice));
        assertOnCooldown(execute("/shop", alice));
        assertOnCooldown(execute("/other", alice));

        assertThat(CommandManager.resetCooldown("shop missing", "aliceuser")).isZero();
        assertOnCooldown(execute("/shop", alice));
        assertThat(CommandManager.resetCooldown("shop buy extra", "aliceuser")).isZero();
        assertOnCooldown(execute("/shop buy", alice));
    }

    @Test
    void resolvesPrefixesAndRejectsAmbiguousPaths() {
        registerVault("!");
        registerVault("?");
        CommandManager.register(OWNER, _ -> "forge", CommandMetadata.builder()
                .name("forge")
                .prefix("!")
                .cooldown(COOLDOWN_SECONDS)
                .overrideVanilla(true)
                .build());
        UdpConnection alice = connection("AliceUser");

        assertThat(execute("!vault", alice)).isEqualTo("vault");
        assertThat(execute("?vault", alice)).isEqualTo("vault");
        assertThat(execute("!vault store", alice)).isEqualTo("stored");
        assertThat(execute("!forge", alice)).isEqualTo("forge");

        assertThat(CommandManager.resetCooldown("vault", "aliceuser")).isZero();
        assertOnCooldown(execute("!vault", alice));
        assertOnCooldown(execute("?vault", alice));

        assertThat(CommandManager.resetCooldown("!v", "aliceuser")).isEqualTo(1);
        assertThat(CommandManager.resetCooldown("!v", "aliceuser")).isZero();
        assertThat(execute("!vault", alice)).isEqualTo("vault");
        assertOnCooldown(execute("?vault", alice));

        assertThat(CommandManager.resetCooldown("!v s", "aliceuser")).isEqualTo(1);
        assertThat(execute("!vault store", alice)).isEqualTo("stored");
        assertThat(CommandManager.resetCooldown("!vault store", "aliceuser")).isEqualTo(1);
        assertThat(execute("!vault store", alice)).isEqualTo("stored");

        assertThat(CommandManager.resetCooldown("forge", "aliceuser")).isEqualTo(1);
        assertThat(execute("!forge", alice)).isEqualTo("forge");

        assertThat(CommandManager.resetCooldown("@vault", "aliceuser")).isZero();
        assertThat(CommandManager.resetCooldown("/vault", "aliceuser")).isZero();
    }

    @Test
    void resetsAllPathsAndSupportsPlayerInstances() {
        registerShopAndOther();
        UdpConnection alice = connection("AliceUser");
        UdpConnection bob = connection("BobUser");
        IsoPlayer alicePlayer = player("AliceUser");

        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertThat(execute("/shop buy", alice)).isEqualTo("bought");
        assertThat(execute("/other", alice)).isEqualTo("other");
        assertThat(execute("/shop", bob)).isEqualTo("shop");

        assertThat(CommandManager.resetCooldown("shop")).isEqualTo(2);
        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertThat(execute("/shop", bob)).isEqualTo("shop");
        assertOnCooldown(execute("/shop buy", alice));
        assertOnCooldown(execute("/other", alice));

        assertThat(CommandManager.resetCooldowns(" ALICEUSER ")).isEqualTo(3);
        assertOnCooldown(execute("/shop", bob));
        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertThat(execute("/shop buy", alice)).isEqualTo("bought");
        assertThat(execute("/other", alice)).isEqualTo("other");

        assertThat(CommandManager.resetCooldowns()).isEqualTo(4);
        assertThat(CommandManager.resetCooldowns()).isZero();

        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertThat(execute("/shop", bob)).isEqualTo("shop");

        assertThat(CommandManager.resetCooldown("/shop", alicePlayer)).isEqualTo(1);
        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertOnCooldown(execute("/shop", bob));

        assertThat(execute("/shop buy", alice)).isEqualTo("bought");
        assertThat(CommandManager.resetCooldowns(alicePlayer)).isEqualTo(2);
        assertThat(execute("/shop", alice)).isEqualTo("shop");
        assertThat(execute("/shop buy", alice)).isEqualTo("bought");
    }

    private static void registerShopAndOther() {
        CommandManager.register(OWNER, new ShopCommand(), CommandMetadata.builder()
                .name("shop")
                .aliases("store")
                .permission("shop.use")
                .cooldown(COOLDOWN_SECONDS)
                .overrideVanilla(true)
                .build());
        CommandManager.register(OWNER, _ -> "other", CommandMetadata.builder()
                .name("other")
                .cooldown(COOLDOWN_SECONDS)
                .overrideVanilla(true)
                .build());
    }

    private static void registerVault(String prefix) {
        CommandManager.register(OWNER, new VaultCommand(), CommandMetadata.builder()
                .name("vault")
                .prefix(prefix)
                .aliases("v")
                .permission("vault.use")
                .cooldown(COOLDOWN_SECONDS)
                .overrideVanilla(true)
                .build());
    }

    private static String execute(String input, UdpConnection connection) {
        return CommandManager.handleCommand(input, connection);
    }

    private static void assertOnCooldown(String result) {
        assertThat(result).contains(COOLDOWN_TEXT);
    }

    private static UdpConnection connection(String username) {
        UdpConnection connection = mock(UdpConnection.class);
        ExtendedRole role = role();
        IsoPlayer player = player(username, role);
        when(connection.getUserName()).thenReturn(username);
        connection.players = new IsoPlayer[]{player};
        return connection;
    }

    private static IsoPlayer player(String username) {
        return player(username, role());
    }

    private static IsoPlayer player(String username, ExtendedRole role) {
        IsoPlayer player = mock(IsoPlayer.class);
        when(player.getUsername()).thenReturn(username);
        when(player.getRole()).thenReturn(role);
        return player;
    }

    private static ExtendedRole role() {
        ExtendedRole role = new ExtendedRole("CooldownRole", "CooldownRole", Color.white);
        role.addPermission("shop.use");
        role.addPermission("shop.buy");
        role.addPermission("shop.sell");
        role.addPermission("vault.use");
        role.addPermission("vault.store");
        return role;
    }

    private static final class ShopCommand implements Command {

        @Override
        public Map<String, Subcommand> subcommands() {
            return Map.of("buy", new BuySubcommand(), "sell", new SellSubcommand());
        }

        @Override
        public String execute(CommandContext context) {
            return "shop";
        }
    }

    private static final class BuySubcommand implements Subcommand {

        @Override
        public String[] aliases() {
            return new String[]{"purchase"};
        }

        @Override
        public String[] permission() {
            return new String[]{"shop.buy"};
        }

        @Override
        public long cooldown() {
            return COOLDOWN_SECONDS;
        }

        @Override
        public String execute(CommandContext context) {
            return "bought";
        }
    }

    private static final class SellSubcommand implements Subcommand {

        @Override
        public String[] permission() {
            return new String[]{"shop.sell"};
        }

        @Override
        public long cooldown() {
            return COOLDOWN_SECONDS;
        }

        @Override
        public String execute(CommandContext context) {
            return "sold";
        }
    }

    private static final class VaultCommand implements Command {

        @Override
        public Map<String, Subcommand> subcommands() {
            return Map.of("store", new VaultStoreSubcommand());
        }

        @Override
        public String execute(CommandContext context) {
            return "vault";
        }
    }

    private static final class VaultStoreSubcommand implements Subcommand {

        @Override
        public String[] aliases() {
            return new String[]{"s"};
        }

        @Override
        public String[] permission() {
            return new String[]{"vault.store"};
        }

        @Override
        public long cooldown() {
            return COOLDOWN_SECONDS;
        }

        @Override
        public String execute(CommandContext context) {
            return "stored";
        }
    }
}
