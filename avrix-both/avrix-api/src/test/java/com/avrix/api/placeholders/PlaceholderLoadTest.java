package com.avrix.api.placeholders;

import com.avrix.core.Metadata;
import com.avrix.plugins.PluginData;
import com.avrix.utils.Constants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

class PlaceholderLoadTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(PlaceholderLoadTest.class);

    private static final int CONTEXTS = 500;
    private static final int WARMUP_RENDERS = 1_000_000;
    private static final int RENDERS = 1_000_000;
    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final String TEMPLATE_TEXT = "%player_name%|%server_online%|%economy_balance%";

    @AfterEach
    void resetRegistry() {
        Placeholders.shutdown();
    }

    @Test
    void rendersOneMillionTemplatesThroughPreparedContexts() {
        PluginData owner = plugin("placeholder-load");
        Placeholders.register(owner, "economy_balance", context -> context.value("balance"));

        PlaceholderContext[] contexts = new PlaceholderContext[CONTEXTS];
        String[] expected = new String[CONTEXTS];
        for (int index = 0; index < CONTEXTS; index++) {
            String playerName = "Survivor" + index;
            String online = Integer.toString(7 + index % 29);
            String balance = Long.toString(1_000L + index * 37L);
            contexts[index] = PlaceholderContext.empty()
                    .with("player_name", playerName)
                    .with("server_online", online)
                    .with("balance", balance);
            expected[index] = playerName + "|" + online + "|" + balance;
        }

        PlaceholderTemplate template = Placeholders.compile(TEMPLATE_TEXT);

        long warmupSink = 0L;
        for (int index = 0; index < WARMUP_RENDERS; index++) {
            warmupSink += template.resolve(contexts[index % CONTEXTS]).length();
        }
        assertThat(warmupSink).isPositive();

        long checksum = 0L;
        long start = System.nanoTime();
        for (int index = 0; index < RENDERS; index++) {
            String rendered = template.resolve(contexts[index % CONTEXTS]);
            checksum = checksum * 31L + rendered.hashCode();
        }
        long elapsedMs = (System.nanoTime() - start) / NANOS_PER_MILLI;

        LOGGER.info("PLACEHOLDER_LOAD renders={} elapsedMs={}", RENDERS, elapsedMs);

        long expectedChecksum = 0L;
        for (int index = 0; index < RENDERS; index++) {
            expectedChecksum = expectedChecksum * 31L + expected[index % CONTEXTS].hashCode();
        }

        assertThat(checksum).isEqualTo(expectedChecksum);
        for (int index = 0; index < CONTEXTS; index++) {
            assertThat(template.resolve(contexts[index]))
                    .as("context %d", index)
                    .isEqualTo(expected[index]);
        }
        assertThat(Placeholders.unregisterAll(owner)).isEqualTo(1);
    }

    private static PluginData plugin(String id) {
        Metadata metadata = new Metadata.Builder()
                .schema(Constants.METADATA_SCHEMA)
                .id(id)
                .name("Placeholder Load Test")
                .version("1.0.0")
                .build();
        return new PluginData(metadata);
    }
}
