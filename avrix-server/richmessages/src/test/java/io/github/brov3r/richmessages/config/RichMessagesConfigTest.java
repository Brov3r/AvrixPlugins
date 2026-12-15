package io.github.brov3r.richmessages.config;

import com.avrix.api.config.Config;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class RichMessagesConfigTest {

    @TempDir
    Path tempDirectory;

    @Test
    void loadsBundledConfiguration() throws IOException {
        Path file = copyBundledConfig();

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.general().colorsEnabled()).isTrue();
        assertThat(config.general().defaultColor()).isEqualTo("#D6D6D6");
        assertThat(config.general().distanceFormat()).isEqualTo("%.1f");
        assertThat(config.join().enabled()).isTrue();
        assertThat(config.join().messages()).hasSize(5);
        assertThat(config.join().messages().getFirst().color()).isEmpty();
        assertThat(config.join().overrides()).hasSize(2);
        MessageOverride adminJoin = config.join().overrides().getFirst();
        assertThat(adminJoin.roles()).containsExactly("admin");
        assertThat(adminJoin.players()).isEmpty();
        assertThat(adminJoin.messages()).hasSize(1);
        assertThat(adminJoin.messages().getFirst().text().replaceAll("<COLOR:[^>]*>|</COLOR>", ""))
                .isEqualTo("[+] Admin <PLAYER> has joined the server.");
        MessageOverride moderatorJoin = config.join().overrides().get(1);
        assertThat(moderatorJoin.roles()).containsExactly("moderator");
        assertThat(moderatorJoin.players()).isEmpty();
        assertThat(moderatorJoin.messages()).hasSize(1);
        assertThat(moderatorJoin.messages().getFirst().text().replaceAll("<COLOR:[^>]*>|</COLOR>", ""))
                .isEqualTo("[+] Moderator <PLAYER> has joined the server.");
        assertThat(config.leave().enabled()).isTrue();
        assertThat(config.leave().messages()).hasSize(5);
        assertThat(config.leave().overrides()).isEmpty();
        assertThat(config.death().skipWhenKill()).isTrue();
        assertThat(config.death().zombie()).hasSize(7);
        assertThat(config.death().pvp()).hasSize(2);
        assertThat(config.death().environment()).hasSize(5);
        assertThat(config.death().fire()).hasSize(3);
        assertThat(config.death().fall()).hasSize(3);
        assertThat(config.death().fallback()).hasSize(4);
        assertThat(config.death().overrides()).isEmpty();
        assertThat(config.kill().messages()).hasSize(3);
        assertThat(config.kill().overrides()).isEmpty();
        assertThat(config.motd().messages()).hasSize(1);
        String motdText = config.motd().messages().getFirst().text();
        assertThat(motdText).contains("EMERGENCY BROADCAST", "<SERVERNAME>", "<PLAYER>", "<ONLINE>", "<PING>");
        assertThat(motdText).contains("END OF TRANSMISSION", "\n");
        assertThat(config.motd().overrides()).isEmpty();
        assertThat(config.motd().disableVanilla()).isTrue();
        assertThat(config.motd().sendAll()).isTrue();
        assertThat(config.advertisements().intervalSeconds()).isEqualTo(300);
        assertThat(config.advertisements().initialDelaySeconds()).isEqualTo(60);
        assertThat(config.advertisements().messages()).hasSize(6);
        assertThat(config.advertisements().sequential()).isFalse();
        List<String> advertisements = config.advertisements().messages().stream()
                .map(MessageTemplate::text)
                .toList();
        assertThat(advertisements.stream().filter(text -> text.contains("[SERVER]")).count()).isEqualTo(4);
        assertThat(advertisements.stream().filter(text -> text.contains("[TIP]")).count()).isEqualTo(2);
        assertThat(advertisements.stream()
                .filter(text -> !text.contains("[SERVER]") && !text.contains("[TIP]"))
                .count()).isZero();
        String advertisementText = String.join("\n", advertisements).toLowerCase(Locale.ROOT);
        assertThat(advertisementText).contains("rules", "discord");
    }

    @Test
    void loadsRoleAndPlayerOverrides() throws IOException {
        Path file = tempDirectory.resolve("overrides.yml");
        Files.writeString(file, """
                join:
                  enabled: true
                  messages:
                    - text: "default"
                  overrides:
                    - players: ["Brov3r", "76561198000000000"]
                      messages:
                        - text: "player"
                    - roles: ["vip"]
                      messages:
                        - text: "role"
                death:
                  enabled: true
                  overrides:
                    - roles: ["vip"]
                      pvp:
                        - text: "vip pvp"
                """);

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.join().overrides()).hasSize(2);
        assertThat(config.join().overrides().getFirst().players())
                .containsExactly("Brov3r", "76561198000000000");
        assertThat(config.join().overrides().getFirst().messages().getFirst().text()).isEqualTo("player");
        assertThat(config.join().overrides().get(1).roles()).containsExactly("vip");
        assertThat(config.death().overrides()).hasSize(1);
        assertThat(config.death().overrides().getFirst().roles()).containsExactly("vip");
        assertThat(config.death().overrides().getFirst().pvp()).hasSize(1);
    }

    @Test
    void loadsLegacyDeathConfigurationWithoutFireAndFallVariants() throws IOException {
        Path file = tempDirectory.resolve("legacy.yml");
        Files.writeString(file, """
                general:
                  defaultColor: "#101010"
                death:
                  enabled: true
                  environment:
                    - text: "custom environment"
                      color: "#ABCDEF"
                  fallback:
                    - text: "custom fallback"
                  overrides:
                    - roles: ["vip"]
                      environment:
                        - text: "custom vip environment"
                """);
        byte[] originalBytes = Files.readAllBytes(file);

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.general().defaultColor()).isEqualTo("#101010");
        assertThat(config.death().environment()).hasSize(1);
        assertThat(config.death().environment().getFirst().text()).isEqualTo("custom environment");
        assertThat(config.death().environment().getFirst().color()).isEqualTo("#ABCDEF");
        assertThat(config.death().fallback().getFirst().text()).isEqualTo("custom fallback");
        assertThat(config.death().overrides()).hasSize(1);
        assertThat(config.death().overrides().getFirst().roles()).containsExactly("vip");
        assertThat(config.death().overrides().getFirst().environment().getFirst().text())
                .isEqualTo("custom vip environment");
        assertThat(config.death().fire()).isEmpty();
        assertThat(config.death().fall()).isEmpty();
        assertThat(config.death().overrides().getFirst().fire()).isEmpty();
        assertThat(config.death().overrides().getFirst().fall()).isEmpty();
        assertThat(Files.readAllBytes(file)).isEqualTo(originalBytes);
    }

    @Test
    void loadsFireAndFallVariantsAndOverridesFromConfiguration() throws IOException {
        Path file = tempDirectory.resolve("fire-and-fall.yml");
        Files.writeString(file, """
                death:
                  enabled: true
                  fire:
                    - text: "burned"
                    - text: "consumed by flames"
                  fall:
                    - text: "fell"
                  overrides:
                    - players: ["Brov3r"]
                      fire:
                        - text: "player burned"
                      fall:
                        - text: "player fell"
                        - text: "player fell twice"
                """);

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.death().fire()).extracting(MessageTemplate::text)
                .containsExactly("burned", "consumed by flames");
        assertThat(config.death().fall()).extracting(MessageTemplate::text).containsExactly("fell");
        assertThat(config.death().environment()).isEmpty();
        assertThat(config.death().fallback()).isEmpty();
        DeathOverride override = config.death().overrides().getFirst();
        assertThat(override.players()).containsExactly("Brov3r");
        assertThat(override.fire()).extracting(MessageTemplate::text).containsExactly("player burned");
        assertThat(override.fall()).extracting(MessageTemplate::text)
                .containsExactly("player fell", "player fell twice");
        assertThat(override.environment()).isEmpty();
        assertThat(override.fallback()).isEmpty();
    }

    @Test
    void missingSectionsUseDisabledDefaults() throws IOException {
        Path file = tempDirectory.resolve("minimal.yml");
        Files.writeString(file, "join:\n  enabled: true\n  messages: []\n");

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.general().distanceFormat()).isEqualTo("%.1f");
        assertThat(config.join().enabled()).isTrue();
        assertThat(config.leave().enabled()).isFalse();
        assertThat(config.death().enabled()).isFalse();
        assertThat(config.kill().enabled()).isFalse();
        assertThat(config.motd().enabled()).isFalse();
        assertThat(config.advertisements().enabled()).isFalse();
    }

    @Test
    void loadsOptionalMotdAndAdvertisementSettings() throws IOException {
        Path file = tempDirectory.resolve("optional.yml");
        Files.writeString(file, """
                motd:
                  enabled: true
                  sendAll: true
                  messages:
                    - text: "welcome"
                advertisements:
                  enabled: true
                  intervalSeconds: 15
                  initialDelaySeconds: 5
                  order: "sequential"
                  messages:
                    - text: "advertisement"
                """);

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.motd().sendAll()).isTrue();
        assertThat(config.motd().messages()).hasSize(1);
        assertThat(config.advertisements().intervalSeconds()).isEqualTo(15);
        assertThat(config.advertisements().initialDelaySeconds()).isEqualTo(5);
        assertThat(config.advertisements().sequential()).isTrue();
    }

    @Test
    void omittedInitialAdvertisementDelayUsesInterval() throws IOException {
        Path file = tempDirectory.resolve("advertisements.yml");
        Files.writeString(file, """
                advertisements:
                  enabled: true
                  intervalSeconds: 25
                  messages:
                    - text: "advertisement"
                """);

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.advertisements().intervalSeconds()).isEqualTo(25);
        assertThat(config.advertisements().initialDelaySeconds()).isEqualTo(25);
    }

    @Test
    void loadsBundledKickAndBanSectionsWithPlayerPlaceholder() throws IOException {
        Path file = copyBundledConfig();

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.kick().enabled()).isTrue();
        assertThat(config.kick().messages()).hasSize(1);
        assertThat(config.kick().overrides()).isEmpty();
        assertThat(config.kick().messages().getFirst().text().replaceAll("<COLOR:[^>]*>|</COLOR>", ""))
                .isEqualTo("[KICK] <PLAYER> was kicked from the server.");
        assertThat(config.ban().enabled()).isTrue();
        assertThat(config.ban().messages()).hasSize(1);
        assertThat(config.ban().overrides()).isEmpty();
        assertThat(config.ban().messages().getFirst().text().replaceAll("<COLOR:[^>]*>|</COLOR>", ""))
                .isEqualTo("[BAN] <PLAYER> was banned from the server.");
    }

    @Test
    void loadsLeaveOnlyConfigurationWithoutKickAndBan() throws IOException {
        Path file = tempDirectory.resolve("leave-only.yml");
        Files.writeString(file, """
                leave:
                  enabled: true
                  messages:
                    - text: "leave <PLAYER>"
                """);
        byte[] originalBytes = Files.readAllBytes(file);

        RichMessagesConfig config = new Config<>(file, RichMessagesConfig.class).load().get();

        assertThat(config.leave().enabled()).isTrue();
        assertThat(config.leave().messages()).extracting(MessageTemplate::text)
                .containsExactly("leave <PLAYER>");
        assertThat(config.kick().enabled()).isFalse();
        assertThat(config.kick().messages()).isEmpty();
        assertThat(config.ban().enabled()).isFalse();
        assertThat(config.ban().messages()).isEmpty();
        assertThat(Files.readAllBytes(file)).isEqualTo(originalBytes);
    }

    @Test
    void legacyConstructorCreatesDisabledKickAndBanSections() {
        MessageSection leave = new MessageSection(true, List.of(new MessageTemplate("leave <PLAYER>", "")));

        RichMessagesConfig config = new RichMessagesConfig(null, null, leave, null, null, null, null);

        assertThat(config.leave()).isEqualTo(leave);
        assertThat(config.kick().enabled()).isFalse();
        assertThat(config.kick().messages()).isEmpty();
        assertThat(config.ban().enabled()).isFalse();
        assertThat(config.ban().messages()).isEmpty();
    }

    private Path copyBundledConfig() throws IOException {
        Path file = tempDirectory.resolve("config.yml");
        try (InputStream input = getClass().getResourceAsStream("/config.yml")) {
            if (input == null) {
                throw new IOException("Bundled config.yml is missing from the test classpath");
            }
            Files.copy(input, file);
        }
        return file;
    }
}
