package com.avrix.api;

import com.avrix.core.Environment;
import com.avrix.core.Metadata;
import com.avrix.plugins.PluginManifestParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PluginMetadataTest {

    private static final List<String> COMMON_MIXINS = List.of(
            "com.avrix.api.mixins.common.LuaManagerMixin",
            "com.avrix.api.mixins.common.LuaEventManagerMixin",
            "com.avrix.api.mixins.common.LuaRequireMixin",
            "com.avrix.api.mixins.common.PacketReceiveMixin",
            "com.avrix.api.mixins.common.TranslatorMixin",
            "com.avrix.api.mixins.common.IsoGameCharacterDeathMixin",
            "com.avrix.api.mixins.common.VehicleEngineStateMixin",
            "com.avrix.api.mixins.common.ZombiePopulationLifecycleMixin"
    );

    private static final List<String> CLIENT_MIXINS = List.of(
            "com.avrix.api.mixins.client.ChatManagerCommandsMixin",
            "com.avrix.api.mixins.client.CoreTextInputMixin",
            "com.avrix.api.mixins.client.DisplayMixin",
            "com.avrix.api.mixins.client.GameClientCommandsMixin",
            "com.avrix.api.mixins.client.GameKeyboardMixin",
            "com.avrix.api.mixins.client.GameWindowMixin",
            "com.avrix.api.mixins.client.GlfwInputMixin",
            "com.avrix.api.mixins.client.KeyboardStateMixin",
            "com.avrix.api.mixins.client.MouseMixin",
            "com.avrix.api.mixins.client.RenderThreadMixin",
            "com.avrix.api.mixins.client.UIManagerMixin",
            "com.avrix.api.mixins.client.WidgetManagerMixin",
            "com.avrix.api.mixins.client.ContainerItemRemovalMixin",
            "com.avrix.api.mixins.client.FactionSyncPacketMixin"
    );

    private static final List<String> SERVER_MIXINS = List.of(
            "com.avrix.api.mixins.server.ChatServerCommandsMixin",
            "com.avrix.api.mixins.server.CommandBaseAccessor",
            "com.avrix.api.mixins.server.GameServerEventsMixin",
            "com.avrix.api.mixins.server.GameServerCommandsMixin",
            "com.avrix.api.mixins.server.GameServerPermissionsMixin",
            "com.avrix.api.mixins.server.HelpCommandMixin",
            "com.avrix.api.mixins.server.RolesMixin",
            "com.avrix.api.mixins.server.ServerWorldDatabaseMixin",
            "com.avrix.api.mixins.server.ServerPlayerDBMixin",
            "com.avrix.api.mixins.server.ServerMapLifecycleMixin",
            "com.avrix.api.mixins.server.ReloadOptionsCommandMixin",
            "com.avrix.api.mixins.server.KickUserCommandMixin",
            "com.avrix.api.mixins.server.BanUserCommandMixin",
            "com.avrix.api.mixins.server.AccountIpBanCommandMixin",
            "com.avrix.api.mixins.server.SteamIdBanCommandMixin",
            "com.avrix.api.mixins.server.IpBanCommandMixin",
            "com.avrix.api.mixins.server.BanUnbanUserActionMixin",
            "com.avrix.api.mixins.server.LoginPacketMixin",
            "com.avrix.api.mixins.server.ChatServerRoutingMixin",
            "com.avrix.api.mixins.server.ChatBaseRoutingMixin",
            "com.avrix.api.mixins.server.TransactionEntryAccessor",
            "com.avrix.api.mixins.server.TransactionTransferMixin",
            "com.avrix.api.mixins.server.ClimatePrecipitationMixin",
            "com.avrix.api.mixins.server.SafehouseMutationMixin",
            "com.avrix.api.mixins.server.SafehouseChatAccessor",
            "com.avrix.api.mixins.server.FactionCreatePacketMixin"
    );

    @Test
    void declaresSchemaTwoWithEnvironmentSpecificMixins(@TempDir Path tempDir) throws IOException {
        Metadata metadata = parsePackagedMetadata(tempDir);

        assertThat(metadata.schema()).isEqualTo(2);
        assertThat(metadata.id()).isEqualTo("avrix-api");
        assertThat(metadata.version())
                .matches("\\d+\\.\\d+\\.\\d+")
                .doesNotContain("%VERSION%");
        assertThat(metadata.mixins()).containsExactlyElementsOf(COMMON_MIXINS);
        assertThat(metadata.clientMixins()).containsExactlyElementsOf(CLIENT_MIXINS);
        assertThat(metadata.serverMixins()).containsExactlyElementsOf(SERVER_MIXINS);
        assertThat(metadata.mainEntrypoints()).containsExactly("com.avrix.api.AvrixApiPlugin");
        assertThat(metadata.clientEntrypoints()).isEmpty();
        assertThat(metadata.serverEntrypoints()).isEmpty();
        assertThat(metadata.entrypointsFor(Environment.CLIENT)).containsExactly("com.avrix.api.AvrixApiPlugin");
        assertThat(metadata.entrypointsFor(Environment.SERVER)).containsExactly("com.avrix.api.AvrixApiPlugin");
    }

    @Test
    void composesMixinsForEachEnvironment(@TempDir Path tempDir) throws IOException {
        Metadata metadata = parsePackagedMetadata(tempDir);

        assertThat(metadata.mixinsFor(Environment.CLIENT))
                .containsAll(COMMON_MIXINS)
                .containsAll(CLIENT_MIXINS)
                .hasSize(COMMON_MIXINS.size() + CLIENT_MIXINS.size())
                .doesNotContainAnyElementsOf(SERVER_MIXINS);
        assertThat(metadata.mixinsFor(Environment.SERVER))
                .containsAll(COMMON_MIXINS)
                .containsAll(SERVER_MIXINS)
                .hasSize(COMMON_MIXINS.size() + SERVER_MIXINS.size())
                .doesNotContainAnyElementsOf(CLIENT_MIXINS);
    }

    private Metadata parsePackagedMetadata(Path tempDir) throws IOException {
        Path metadataFile = tempDir.resolve("metadata.yml");
        try (InputStream stream = getClass().getResourceAsStream("/metadata.yml")) {
            assertThat(stream).isNotNull();
            Files.copy(stream, metadataFile);
        }
        return new PluginManifestParser().fromYaml(metadataFile);
    }
}
