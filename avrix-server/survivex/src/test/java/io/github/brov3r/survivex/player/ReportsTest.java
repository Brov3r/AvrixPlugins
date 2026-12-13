package io.github.brov3r.survivex.player;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReportsTest extends DatabaseTest {

    @TempDir
    Path tempDirectory;

    @Test
    void storesSequentialReportsAndReloadsFromDisk() {
        Path file = tempDirectory.resolve("reports.db");
        SqliteDatabase database = open(file);
        Reports.initialize(database);

        long first = Reports.append(database, "alice", "bob", "  griefing the base  ");
        long second = Reports.append(database, "carol", "dave", "spamming chat");

        assertEquals(1L, first);
        assertEquals(2L, second);

        SqliteDatabase reopened = open(file);
        Reports.initialize(reopened);
        List<Reports.Report> reports = Reports.readAll(reopened);
        assertEquals(2, reports.size());

        Reports.Report report = reports.getFirst();
        assertEquals(1L, report.id());
        assertEquals("alice", report.author());
        assertEquals("bob", report.target());
        assertEquals("griefing the base", report.reason());
        assertFalse(report.closed());
        assertTrue(report.timestamp() > 0L);

        assertEquals(3L, Reports.append(reopened, "eve", "frank", "third reason"));
        assertEquals(List.of(1L, 2L, 3L),
                Reports.readAll(open(file)).stream().map(Reports.Report::id).toList());
    }

    @Test
    void closeMarksReportAndSurvivesReopen() {
        Path file = tempDirectory.resolve("reports.db");
        SqliteDatabase database = open(file);
        Reports.initialize(database);
        long id = Reports.append(database, "alice", "bob", "griefing the base");

        assertTrue(Reports.close(database, id, "moderator"));

        Reports.Report closed = Reports.find(database, id).orElseThrow();
        assertTrue(closed.closed());
        assertEquals("moderator", closed.closedBy());
        assertTrue(closed.closedAt() > 0L);
        assertFalse(Reports.close(database, id, "other-moderator"));

        SqliteDatabase reopened = open(file);
        Reports.initialize(reopened);
        Reports.Report persisted = Reports.find(reopened, id).orElseThrow();
        assertTrue(persisted.closed());
        assertEquals("moderator", persisted.closedBy());
        assertEquals(closed.closedAt(), persisted.closedAt());
    }

    @Test
    void normalizeReasonValidatesTrimmedLength() {
        assertTrue(Reports.normalizeReason(null).isEmpty());
        assertTrue(Reports.normalizeReason("   ").isEmpty());
        assertEquals("valid reason", Reports.normalizeReason("  valid reason  ").orElseThrow());
        assertEquals("x", Reports.normalizeReason(" x ").orElseThrow());

        String maximum = "x".repeat(Reports.MAX_REASON_LENGTH);
        assertEquals(Reports.MAX_REASON_LENGTH, Reports.normalizeReason(maximum).orElseThrow().length());
        assertTrue(Reports.normalizeReason(maximum + "x").isEmpty());
    }

    @Test
    void appendRejectsInvalidReasonWithoutWriting() {
        Path file = tempDirectory.resolve("reports.db");
        SqliteDatabase database = open(file);
        Reports.initialize(database);

        assertThrows(IllegalArgumentException.class,
                () -> Reports.append(database, "alice", "bob", "   "));

        assertTrue(Reports.readAll(database).isEmpty());
        assertTrue(Reports.readAll(open(file)).isEmpty());
    }
}
