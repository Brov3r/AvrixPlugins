package io.github.brov3r.chatx;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class PluginResourcesTest {
    @Test
    void metadataIsProcessedAndDeclaresAClientPlugin() throws IOException {
        String metadata = readResource("/metadata.yml");

        assertThat(metadata).contains("environment: \"client\"");
        assertThat(metadata).contains("io.github.brov3r.chatx.Main");
        assertThat(metadata).doesNotContain("%VERSION%");
    }

    @Test
    void defaultConfigurationIsPackaged() throws IOException {
        String config = readResource("/config.yml");

        assertThat(config).contains("historyLimit: 500");
        assertThat(config).contains("fadeSeconds: 10");
        assertThat(config).contains("levelAll:");
    }

    @Test
    void vanillaChatOverrideIsPackaged() throws IOException {
        String script = readResource("/lua/chatx/disable_vanilla_chat.lua");

        assertThat(script).contains("ISChat.createChat = noop");
        assertThat(script).contains("OnAddMessage");
        assertThat(script).contains("OnGameStart");
        assertThat(script).contains("isMultiplayerClient()");
        assertThat(script).contains("ChatXRestoreVanillaChat");
        assertThat(script).contains("restoreVanillaFunctions");
    }

    private static String readResource(String path) throws IOException {
        try (InputStream stream = PluginResourcesTest.class.getResourceAsStream(path)) {
            assertThat(stream).as("classpath resource %s", path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
