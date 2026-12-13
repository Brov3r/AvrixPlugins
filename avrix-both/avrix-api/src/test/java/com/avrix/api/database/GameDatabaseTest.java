package com.avrix.api.database;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GameDatabaseTest {
    private static final String CREATE_PROBE = "CREATE TABLE probe (id INTEGER PRIMARY KEY, label TEXT)";
    private static final String INSERT_PROBE = "INSERT INTO probe (id, label) VALUES (?, ?)";
    private static final long TIMEOUT_SECONDS = 10;
    private static final int BUSY_TIMEOUT_MILLIS = 5_000;

    @TempDir
    Path directory;

    private Path serverFile;
    private Path playersFile;
    private Connection nativeConnection;

    @BeforeEach
    void createVanillaFiles() throws Exception {
        Path save = directory.resolve("Zomboid Save #1 100% мир");
        Files.createDirectories(save);
        serverFile = save.resolve("server.db");
        playersFile = save.resolve("players.db");

        nativeConnection = DriverManager.getConnection("jdbc:sqlite:" + serverFile);
        try (Statement statement = nativeConnection.createStatement()) {
            statement.execute("CREATE TABLE role (id INTEGER PRIMARY KEY, name TEXT)");
            statement.execute("CREATE TABLE whitelist (id INTEGER PRIMARY KEY, world TEXT, username TEXT, "
                    + "displayName TEXT, steamid TEXT, role INTEGER)");
            statement.execute(CREATE_PROBE);
            statement.execute("INSERT INTO probe (id, label) VALUES (0, 'native')");
        }

        try (Connection players = DriverManager.getConnection("jdbc:sqlite:" + playersFile);
             Statement statement = players.createStatement()) {
            statement.execute(CREATE_PROBE);
        }
    }

    @AfterEach
    void cleanUp() throws SQLException {
        try {
            DatabaseRuntime.shutdown();
        } finally {
            if (nativeConnection != null) {
                nativeConnection.close();
            }
        }
    }

    @Test
    void opensGameHandlesLazilyAndCachesThem() {
        DatabaseException unreadyServer = assertThrows(DatabaseException.class, Databases::game);
        assertThat(unreadyServer.error()).isEqualTo(DatabaseError.UNAVAILABLE);
        assertThatThrownBy(Databases::players).isInstanceOf(DatabaseException.class);

        DatabaseRuntime.serverReady(serverFile, () -> "world-a");
        DatabaseRuntime.playersReady(playersFile);

        GameDatabase game = Databases.game();
        GameDatabase players = Databases.players();

        assertThat(Databases.game()).isSameAs(game);
        assertThat(Databases.players()).isSameAs(players);
        assertThat(game.isOpen()).isTrue();
        assertThat(players.isOpen()).isTrue();

        DatabaseRuntime.closePlayers();

        assertThat(players.isOpen()).isFalse();
        assertThat(game.isOpen()).isTrue();
    }

    @Test
    void rejectsMissingFilesWithoutCreatingThem() {
        Path missingServer = directory.resolve("Zomboid Save #1 100% мир").resolve("missing-server.db");
        Path missingPlayers = directory.resolve("Zomboid Save #1 100% мир").resolve("missing-players.db");

        DatabaseRuntime.serverReady(missingServer, () -> "world-a");
        DatabaseRuntime.playersReady(missingPlayers);

        DatabaseException serverFailure = assertThrows(DatabaseException.class, Databases::game);
        DatabaseException playersFailure = assertThrows(DatabaseException.class, Databases::players);

        assertThat(serverFailure.error()).isEqualTo(DatabaseError.UNAVAILABLE);
        assertThat(playersFailure.error()).isEqualTo(DatabaseError.UNAVAILABLE);
        assertThat(missingServer).doesNotExist();
        assertThat(missingPlayers).doesNotExist();
    }

    @Test
    void delegatesDatabaseOperationsAndKeepsTheJournalMode() throws Exception {
        DatabaseRuntime.serverReady(serverFile, () -> "world-a");
        GameDatabase game = Databases.game();

        assertThat(game.execute("INSERT INTO probe (id, label) VALUES (?, ?)", 1, "api")).isEqualTo(1);
        assertThat(game.exists("SELECT 1 FROM probe WHERE label = ?", "api")).isTrue();
        assertThat(game.queryValue("SELECT label FROM probe WHERE id = ?", String.class, 1)).contains("api");
        assertThat(game.queryOne("SELECT label FROM probe WHERE id = ?", row -> row.getString(1), 1))
                .contains("api");

        assertThat(game.batch(INSERT_PROBE, List.<Object[]>of(new Object[]{2, "batched"})))
                .containsExactly(1);
        assertThat(game.executeAsync(INSERT_PROBE, 3, "async").get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .isEqualTo(1);

        Integer submitted = game.submit(connection -> 5).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Integer transactionResult = game.transaction(connection -> 6);
        Integer sessionCount = game.inTransaction(session -> session.queryValue(
                "SELECT COUNT(*) FROM probe", Integer.class).orElse(-1));
        Integer asyncSessionCount = game.transactionAsync(session -> session.queryValue(
                "SELECT COUNT(*) FROM probe", Integer.class).orElse(-1))
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertThat(submitted).isEqualTo(5);
        assertThat(transactionResult).isEqualTo(6);
        assertThat(sessionCount).isEqualTo(4);
        assertThat(asyncSessionCount).isEqualTo(4);

        executeNative(INSERT_PROBE, 4, "native-later");

        assertThat(game.query("SELECT label FROM probe", row -> row.getString(1))).containsExactlyInAnyOrder(
                "native", "api", "batched", "async", "native-later");
        assertThat(pragmaText(nativeConnection, "journal_mode")).isNotEqualToIgnoringCase("wal");
    }

    @Test
    void keepsServerAndPlayersDataSeparate() {
        DatabaseRuntime.serverReady(serverFile, () -> "world-a");
        DatabaseRuntime.playersReady(playersFile);

        GameDatabase game = Databases.game();
        GameDatabase players = Databases.players();
        game.execute(INSERT_PROBE, 1, "server");
        players.execute(INSERT_PROBE, 1, "players");

        assertThat(game.query("SELECT label FROM probe", row -> row.getString(1)))
                .contains("native")
                .doesNotContain("players");
        assertThat(players.query("SELECT label FROM probe", row -> row.getString(1)))
                .containsExactly("players");
    }

    @Test
    void replacesTheStaleFacadeAndIsolatesTheNewFile() throws Exception {
        DatabaseRuntime.serverReady(serverFile, () -> "world-a");
        GameDatabase stale = Databases.game();
        stale.execute(INSERT_PROBE, 10, "old-world");

        DatabaseRuntime.closeServer();

        assertThat(stale.isOpen()).isFalse();
        assertThatThrownBy(() -> stale.exists("SELECT 1 FROM probe"))
                .isInstanceOf(IllegalStateException.class);

        Path replacement = createServerFile("Zomboid Save #2 50% другой мир", "new-world");
        DatabaseRuntime.serverReady(replacement, () -> "world-b");
        GameDatabase fresh = Databases.game();

        assertThat(fresh).isNotSameAs(stale);
        assertThat(fresh.exists("SELECT 1 FROM probe WHERE label = ?", "new-world")).isTrue();
        assertThat(fresh.exists("SELECT 1 FROM probe WHERE label = ?", "old-world")).isFalse();
    }

    @Test
    void failsAccountLookupsOnThePlayersHandle() {
        DatabaseRuntime.playersReady(playersFile);
        GameDatabase players = Databases.players();

        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> players.findAccountAsync("Alice").get(TIMEOUT_SECONDS, TimeUnit.SECONDS));

        assertThat(failure.getCause()).isInstanceOfSatisfying(DatabaseException.class,
                exception -> assertThat(exception.error()).isEqualTo(DatabaseError.UNAVAILABLE));
    }

    @Test
    void findsWorldScopedAccountsWithRolesAndSteamIds() throws Exception {
        executeNative("INSERT INTO role (id, name) VALUES (?, ?)", 1, "user");
        executeNative("INSERT INTO role (id, name) VALUES (?, ?)", 2, "admin");
        executeNative("INSERT INTO whitelist (id, world, username, displayName, steamid, role) "
                + "VALUES (?, ?, ?, ?, ?, ?)", 1, "world-a", "Alice", "Alice Display", "7656", 2);
        executeNative("INSERT INTO whitelist (id, world, username, displayName, steamid, role) "
                + "VALUES (?, ?, ?, ?, ?, ?)", 2, "world-a", "Bob", "Bob Display", "7656", 1);
        executeNative("INSERT INTO whitelist (id, world, username, displayName, steamid, role) "
                + "VALUES (?, ?, ?, ?, ?, ?)", 3, "world-b", "Alice", "Other World", "9999", 1);
        executeNative("INSERT INTO whitelist (id, world, username, displayName, steamid, role) "
                + "VALUES (?, ?, ?, ?, ?, ?)", 4, "world-a", "alice", "Lower Case", "8888", 1);

        DatabaseRuntime.serverReady(serverFile, () -> "world-a");
        GameDatabase game = Databases.game();

        GameAccount alice = game.findAccountAsync("Alice").get(TIMEOUT_SECONDS, TimeUnit.SECONDS).orElseThrow();
        GameAccount lowerCase = game.findAccountAsync("alice").get(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .orElseThrow();

        assertAll(
                () -> assertThat(alice.id()).isEqualTo(1),
                () -> assertThat(alice.username()).isEqualTo("Alice"),
                () -> assertThat(alice.displayName()).isEqualTo("Alice Display"),
                () -> assertThat(alice.steamId()).isEqualTo("7656"),
                () -> assertThat(alice.roleId()).isEqualTo(2),
                () -> assertThat(alice.roleName()).isEqualTo("admin"),
                () -> assertThat(lowerCase.id()).isEqualTo(4)
        );
        assertThat(game.findAccountAsync("Nobody").get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEmpty();
        assertThat(game.accountExistsAsync("Alice").get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(game.accountExistsAsync("Nobody").get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isFalse();

        List<GameAccount> sharedSteamId = game.findAccountsBySteamIdAsync("7656")
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        assertThat(sharedSteamId).extracting(GameAccount::username).containsExactlyInAnyOrder("Alice", "Bob");
        assertThat(game.findAccountsBySteamIdAsync("0000").get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEmpty();
    }

    @Test
    void opensExistingFilesWithOnlyABusyTimeout() throws SQLException {
        try (Connection connection = DatabaseRuntime.openExisting(serverFile, BUSY_TIMEOUT_MILLIS)) {
            assertThat(pragmaValue(connection, "busy_timeout")).isEqualTo(BUSY_TIMEOUT_MILLIS);
            assertThat(pragmaText(connection, "journal_mode")).isNotEqualToIgnoringCase("wal");
        }

        Path missing = directory.resolve("Zomboid Save #1 100% мир").resolve("missing.db");
        assertThatThrownBy(() -> DatabaseRuntime.openExisting(missing, BUSY_TIMEOUT_MILLIS))
                .isInstanceOf(SQLException.class);
        assertThat(missing).doesNotExist();
    }

    @Test
    void rejectsReplacedFileUntilTheOriginalHandleDrains() throws Exception {
        Path replacement = createServerFile("Zomboid Save #2 50% другой мир", "b-world");
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        ExecutorService threads = Executors.newSingleThreadExecutor();

        DatabaseRuntime.serverReady(serverFile, () -> "world-a");
        GameDatabase original = Databases.game();
        CompletableFuture<Void> accepted;
        try {
            accepted = original.submit(connection -> {
                workerStarted.countDown();
                awaitLatch(releaseWorker);
                return null;
            });
            assertThat(workerStarted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            CompletableFuture<Void> replaced = CompletableFuture.runAsync(
                    () -> DatabaseRuntime.serverReady(replacement, () -> "world-b"), threads);
            replaced.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

            GameDatabase second = Databases.game();
            assertThat(second).isNotSameAs(original);
            assertThat(second.exists("SELECT 1 FROM probe WHERE label = ?", "b-world")).isTrue();

            DatabaseRuntime.serverReady(serverFile, () -> "world-a");

            DatabaseException failure = assertThrows(DatabaseException.class, Databases::game);
            assertThat(failure.error()).isEqualTo(DatabaseError.UNAVAILABLE);
        } finally {
            releaseWorker.countDown();
            threads.shutdownNow();
        }

        accepted.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        DatabaseRuntime.shutdown();
    }

    @Test
    void ignoresReadinessWhileTheServerIsStopping() throws Exception {
        Path nextWorld = createServerFile("Zomboid Save #2 50% другой мир", "new-world");

        DatabaseRuntime.serverReady(serverFile, () -> "world-a");
        DatabaseRuntime.beginServerStop();
        try {
            DatabaseRuntime.playersReady(playersFile);

            DatabaseException playersFailure = assertThrows(DatabaseException.class, Databases::players);
            DatabaseException gameFailure = assertThrows(DatabaseException.class, Databases::game);

            assertThat(playersFailure.error()).isEqualTo(DatabaseError.UNAVAILABLE);
            assertThat(gameFailure.error()).isEqualTo(DatabaseError.UNAVAILABLE);
        } finally {
            DatabaseRuntime.serverReady(nextWorld, () -> "world-b");
            DatabaseRuntime.playersReady(playersFile);
        }

        assertThat(Databases.game().isOpen()).isTrue();
        assertThat(Databases.players().isOpen()).isTrue();
    }

    @Test
    void rejectsHandlesAfterShutdown() {
        DatabaseRuntime.serverReady(serverFile, () -> "world-a");
        DatabaseRuntime.playersReady(playersFile);
        GameDatabase game = Databases.game();
        GameDatabase players = Databases.players();

        DatabaseRuntime.shutdown();

        assertThat(game.isOpen()).isFalse();
        assertThat(players.isOpen()).isFalse();
        assertThatThrownBy(Databases::game).isInstanceOf(DatabaseException.class);
        assertThatThrownBy(Databases::players).isInstanceOf(DatabaseException.class);
    }

    private Path createServerFile(String saveName, String label) throws Exception {
        Path file = directory.resolve(saveName).resolve("server.db");
        Files.createDirectories(file.getParent());
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement create = connection.createStatement()) {
            create.execute(CREATE_PROBE);
            try (PreparedStatement insert = connection.prepareStatement(INSERT_PROBE)) {
                insert.setInt(1, 1);
                insert.setString(2, label);
                insert.executeUpdate();
            }
        }
        return file;
    }

    private void executeNative(String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = nativeConnection.prepareStatement(sql)) {
            for (int index = 0; index < parameters.length; index++) {
                statement.setObject(index + 1, parameters[index]);
            }
            statement.executeUpdate();
        }
    }

    private static int pragmaValue(Connection connection, String pragma) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("PRAGMA " + pragma)) {
            if (!resultSet.next()) {
                throw new IllegalStateException("PRAGMA " + pragma + " returned no row");
            }
            return resultSet.getInt(1);
        }
    }

    private static String pragmaText(Connection connection, String pragma) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("PRAGMA " + pragma)) {
            if (!resultSet.next()) {
                throw new IllegalStateException("PRAGMA " + pragma + " returned no row");
            }
            return resultSet.getString(1);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Latch was never released");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a latch", exception);
        }
    }
}
