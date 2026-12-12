package com.avrix.api.utils;

import com.avrix.api.utils.TemporarySanctionStore.Entry;
import com.avrix.api.utils.TemporarySanctionStore.Key;
import com.avrix.api.utils.TemporarySanctionStore.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModerationStorageRegressionTest {

    @TempDir
    Path directory;

    @Test
    void addressUnbanRemovesEquivalentLegacyLiteralsWithoutRemovingAccountBans() throws SQLException {
        try (Connection connection = openBanTable(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO bannedip VALUES
                    ('2001:0DB8:0000:0000:0000:0000:0000:0007', '', 'expanded address'),
                    ('2001:db8::7', NULL, 'legacy address without username'),
                    ('2001:db8::7', 'Survivor', 'independent account ban'),
                    ('2001:db8::8', '', 'different address'),
                    ('example.test', '', 'nonliteral legacy string')
                    """);

            assertThat(ModerationDatabase.removeIpBan(connection, "2001:DB8::7")).isTrue();
            assertThat(ModerationDatabase.removeIpBan(connection, "2001:db8::7")).isFalse();
            assertThat(reasons(statement)).containsExactlyInAnyOrder(
                    "independent account ban", "different address", "nonliteral legacy string");
        }
    }

    @Test
    void accountUnbanMatchesAsciiCaseVariantsWithoutMatchingOtherAccounts() throws SQLException {
        try (Connection connection = openBanTable(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO bannedip VALUES
                    ('203.0.113.10', 'SURVIVOR', 'uppercase alias'),
                    ('203.0.113.11', 'survivor', 'lowercase alias'),
                    ('203.0.113.10', '', 'standalone address ban'),
                    ('203.0.113.10', 'SurvivorTwo', 'same address, other account'),
                    ('203.0.113.10', 'ÄLex', 'matched non-ASCII prefix'),
                    ('203.0.113.10', 'älex', 'distinct non-ASCII prefix')
                    """);

            assertThat(ModerationDatabase.removeAccountIpBans(connection, "Survivor")).isTrue();
            assertThat(ModerationDatabase.removeAccountIpBans(connection, "Älex")).isTrue();
            assertThat(reasons(statement)).containsExactlyInAnyOrder(
                    "standalone address ban", "same address, other account", "distinct non-ASCII prefix");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "count=01\n0.kind=MUTE\n0.target=alice\n0.expires=1970-01-01T00:00:00Z\n0.reason=",
            "count=2\n0.kind=MUTE\n0.target=alice\n0.expires=1970-01-01T00:00:00Z\n0.reason=",
            "count=1\n0.kind=MUTE\n0.target=alice\n0.expires=1970-01-01T00:00:00Z\n0.unknown=",
            "count=1\n0.kind=MUTE\n0.target=alice\n0.expires=1970-01-01T00:00:00Z\n0.reason=\n0.reason=duplicate",
            "count=1\n0.kind=MUTE\n0.target=Alice\n0.expires=1970-01-01T00:00:00Z\n0.reason=",
            "count=1\n0.kind=STEAM\n0.target=076561198000000001\n0.expires=1970-01-01T00:00:00Z\n0.reason=",
            "count=1\n0.kind=IP\n0.target=2001:db8::7\n0.expires=1970-01-01T00:00:00Z\n0.reason=",
            "count=1\n0.kind=MUTE\n0.target=alice\n0.expires=1970-01-01T00:00:00.000Z\n0.reason=",
            "count=1\n0.kind=MUTE\n0.target=alice\n0.expires=invalid\n0.reason="
    })
    void aMalformedStateIsRejectedAsAWholeWithoutRewritingIt(String malformed) throws IOException {
        Path file = directory.resolve("temporary.properties");
        String content = "version=1\n" + malformed;
        Files.writeString(file, content);

        assertThatThrownBy(() -> TemporarySanctionStore.read(file)).isInstanceOf(IOException.class);
        assertThat(Files.readString(file)).isEqualTo(content);
    }

    @Test
    void persistenceGuardKeepsTheLastCommittedStateWhenTheNewRecordCannotBeApplied() throws IOException {
        Path file = directory.resolve("temporary.properties");
        Key key = new Key(Kind.MUTE, "alice");
        Entry committed = new Entry(Instant.EPOCH, "");
        TemporarySanctionStore.write(file, Map.of(key, committed));

        assertThat(TemporarySanctionStore.write(file, Map.of(), () -> false)).isFalse();

        assertThat(TemporarySanctionStore.read(file)).containsExactlyEntriesOf(Map.of(key, committed));
        try (var files = Files.list(directory)) {
            assertThat(files.toList()).containsExactly(file);
        }
    }

    @Test
    void stateWithTwoRecordsForOneSanctionIsRejectedInsteadOfTakingTheLastOne() throws IOException {
        Path file = directory.resolve("temporary.properties");
        Files.writeString(file, """
                version=1
                count=2
                0.kind=MUTE
                0.target=alice
                0.expires=1970-01-01T00:00:00Z
                0.reason=
                1.kind=MUTE
                1.target=alice
                1.expires=1970-01-02T00:00:00Z
                1.reason=
                """);

        assertThatThrownBy(() -> TemporarySanctionStore.read(file))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("Duplicate temporary moderation sanction");
    }

    private static Connection openBanTable() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE bannedip (ip TEXT NOT NULL, username TEXT, reason TEXT)");
        } catch (SQLException ex) {
            connection.close();
            throw ex;
        }
        return connection;
    }

    private static List<String> reasons(Statement statement) throws SQLException {
        List<String> reasons = new ArrayList<>();
        try (ResultSet rows = statement.executeQuery("SELECT reason FROM bannedip")) {
            while (rows.next()) {
                reasons.add(rows.getString("reason"));
            }
        }
        return reasons;
    }
}
