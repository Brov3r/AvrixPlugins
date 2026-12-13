package io.github.brov3r.survivex.backup;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Verifies the persisted chunk job format and its input validation.
 */
class ChunkJobTest {

    @Test
    void roundTripsRestoreAndResetJobs() throws IOException {
        UUID restoreId = UUID.randomUUID();
        ChunkJob restore = new ChunkJob(restoreId, true, "period:3",
                List.of(new ChunkPoint(1, 2), new ChunkPoint(3, 4)));
        assertEquals(restore, ChunkJob.decode(restore.encode()));

        UUID resetId = UUID.randomUUID();
        ChunkJob reset = new ChunkJob(resetId, false, "ignored", List.of(new ChunkPoint(7, 8)));
        ChunkJob decoded = ChunkJob.decode(reset.encode());
        assertEquals(resetId, decoded.id());
        assertEquals("", decoded.backupId());
        assertEquals(List.of(new ChunkPoint(7, 8)), decoded.points());
    }

    @Test
    void computesInclusiveBounds() {
        ChunkJob job = new ChunkJob(UUID.randomUUID(), true, "startup:1",
                List.of(new ChunkPoint(9, 4), new ChunkPoint(2, 12)));

        assertEquals(new ChunkArea(2, 4, 9, 12), job.area());
    }

    @Test
    void rejectsInvalidJobDefinitions() {
        assertThrows(IllegalArgumentException.class,
                () -> new ChunkJob(UUID.randomUUID(), true, "", List.of(new ChunkPoint(1, 1))));
        assertThrows(IllegalArgumentException.class,
                () -> new ChunkJob(UUID.randomUUID(), false, "", List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new ChunkJob(UUID.randomUUID(), false, "",
                        List.of(new ChunkPoint(-1, 1))));
    }

    @Test
    void rejectsMalformedMarkerText() {
        assertThrows(IOException.class, () -> ChunkJob.decode("not a key-value file"));
        assertThrows(IOException.class, () -> ChunkJob.decode("version=2\nid=" + UUID.randomUUID()
                + "\ntype=reset\nbackup=\npoints=1,1\n"));
        assertThrows(IOException.class, () -> ChunkJob.decode("version=1\nid=" + UUID.randomUUID()
                + "\ntype=restore\nbackup=\npoints=1,1\n"));
        assertThrows(IOException.class, () -> ChunkJob.decode("version=1\nid=" + UUID.randomUUID()
                + "\ntype=reset\nbackup=\npoints=broken\n"));
    }
}
