package io.github.brov3r.survivex;

import com.avrix.api.config.ConfigManager;
import com.avrix.core.Metadata;
import com.avrix.plugins.PluginData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies that initialization loads the bundled configuration and keeps an already edited file.
 * <p>
 * The Avrix plugins root is redirected to a temporary directory through a system property, so the
 * real installation is never touched. Only initialization and shutdown run here; the world-scoped
 * services start on the game event and are outside the scope of this test.
 */
@DisplayName("SurviveX early configuration")
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class SurviveXPluginTest {

    private static final String PLUGINS_ROOT = "avrix.plugins.root";
    private static final String PLUGIN_ID = "survivex";
    private static final String CONFIG_FILE = "config.yml";

    @TempDir
    Path directory;

    @Test
    @DisplayName("Creates the bundled config once and reloads the edited file")
    void loadsBundledConfigOnceAndReloadsEdits() throws IOException {
        Path configFile = directory.resolve(PLUGIN_ID).resolve(CONFIG_FILE);
        String previousRoot = System.getProperty(PLUGINS_ROOT);
        System.setProperty(PLUGINS_ROOT, directory.toString());
        try {
            PluginData data = virtualPlugin();
            assertEquals(300, loadCooldown(data, configFile), "The bundled cooldown must be loaded");

            String edited = "# Edited for the test; the plugin must not overwrite this file.\n"
                    + "commands:\n"
                    + "    tpr:\n"
                    + "        cooldown-seconds: 17\n";
            Files.writeString(configFile, edited, StandardCharsets.UTF_8);

            assertEquals(17, loadCooldown(data, configFile), "The edited cooldown must be loaded");
            assertEquals(edited, Files.readString(configFile, StandardCharsets.UTF_8),
                    "Initialization must not overwrite an existing config.yml");
        } finally {
            restoreProperty(PLUGINS_ROOT, previousRoot);
        }
    }

    /**
     * Initializes a fresh plugin instance, checks that the configuration file exists and reads its cooldown.
     *
     * @param data plugin data of the virtual plugin
     * @param configFile expected configuration location inside the temporary plugins root
     * @return configured cooldown of the {@code /tpr} command
     */
    private static int loadCooldown(PluginData data, Path configFile) {
        SurviveXPlugin plugin = new SurviveXPlugin();
        try {
            plugin.onInitialize(data);
            assertTrue(Files.isRegularFile(configFile), "Initialization must create " + configFile);
            return ConfigManager.get(PLUGIN_ID, CONFIG_FILE).node()
                    .node("commands", "tpr", "cooldown-seconds").getInt();
        } finally {
            plugin.onShutdown();
        }
    }

    /**
     * Creates the plugin data of a virtual plugin whose bundled configuration is read from the classpath.
     *
     * @return plugin data accepted by the real Avrix configuration manager
     */
    private static PluginData virtualPlugin() {
        Metadata metadata = new Metadata.Builder()
                .schema(2)
                .id(PLUGIN_ID)
                .name("SurviveX")
                .version("1.0.0")
                .mainEntrypoints(List.of(SurviveXPlugin.class.getName()))
                .build();
        return new PluginData(metadata);
    }

    /**
     * Restores a system property to its previous value.
     *
     * @param key property name
     * @param value previous value, or {@code null} when the property was absent
     */
    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }
}
