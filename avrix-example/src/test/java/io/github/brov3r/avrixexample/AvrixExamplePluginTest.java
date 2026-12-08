package io.github.brov3r.avrixexample;

import com.avrix.plugins.Plugin;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AvrixExamplePluginTest {

    @Test
    void metadataIsPackagedAndVersionIsResolved() throws Exception {
        try (InputStream stream = getClass().getResourceAsStream("/metadata.yml")) {
            assertNotNull(stream, "metadata.yml must be packaged");
            String metadata = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(metadata.contains("schema: 2"), metadata);
            assertTrue(metadata.contains("id: \"avrix-example\""), metadata);
            assertTrue(metadata.contains(
                    "io.github.brov3r.avrixexample.AvrixExamplePlugin"), metadata);
            assertTrue(metadata.contains(
                    "io.github.brov3r.avrixexample.mixin.LuaEventManagerMixin"), metadata);
            assertFalse(metadata.contains("%PLUGIN_VERSION%"), metadata);
        }
    }

    @Test
    void pluginImplementsAvrixContract() {
        assertTrue(Plugin.class.isAssignableFrom(AvrixExamplePlugin.class));
    }
}
