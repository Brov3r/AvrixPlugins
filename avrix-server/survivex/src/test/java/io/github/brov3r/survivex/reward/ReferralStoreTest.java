package io.github.brov3r.survivex.reward;

import com.avrix.api.database.SqliteDatabase;
import io.github.brov3r.survivex.DatabaseTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReferralStoreTest extends DatabaseTest {

    @TempDir
    private Path directory;

    @Test
    void bindsOfflineInviterWithinPlaytimeWindow() {
        ReferralStore store = openStore("bind-window.db");
        String code = store.profile("Inviter").code();

        assertEquals(ReferralStore.BindStatus.TOO_LATE,
                store.bind("Late", code, 1800, 1800).status());
        assertEquals(0, store.invites("Inviter"));

        assertEquals(ReferralStore.BindStatus.BOUND,
                store.bind("Invitee", code, 1799, 1800).status());
        assertEquals(1, store.invites("Inviter"));
        assertEquals(ReferralStore.BindStatus.ALREADY_LINKED,
                store.bind("Invitee", code, 0, 1800).status());
    }

    @Test
    void rejectsUnknownSelfAndDuplicateCodes() {
        ReferralStore store = openStore("bind-rules.db");
        assertEquals(ReferralStore.BindStatus.UNKNOWN_CODE,
                store.bind("Alice", "NOPE2345", 0, 1800).status());

        String code = store.profile("Alice").code();
        assertEquals(ReferralStore.BindStatus.SELF,
                store.bind("ALICE", code, 0, 1800).status());
        assertEquals(ReferralStore.BindStatus.BOUND,
                store.bind("Bob", code, 0, 1800).status());
        assertEquals(ReferralStore.BindStatus.ALREADY_LINKED,
                store.bind("Bob", "NOPE2345", 0, 1800).status());
    }

    @Test
    void rejectsDirectAndIndirectCycles() {
        ReferralStore store = openStore("cycles.db");
        String alice = store.profile("Alice").code();
        String bob = store.profile("Bob").code();
        String carol = store.profile("Carol").code();

        assertEquals(ReferralStore.BindStatus.BOUND, store.bind("Bob", alice, 0, 1800).status());
        assertEquals(ReferralStore.BindStatus.BOUND, store.bind("Carol", bob, 0, 1800).status());
        assertEquals(ReferralStore.BindStatus.CYCLE, store.bind("Alice", bob, 0, 1800).status());
        assertEquals(ReferralStore.BindStatus.CYCLE, store.bind("Alice", carol, 0, 1800).status());
        assertEquals(1, store.invites("Alice"));
        assertEquals(1, store.invites("Bob"));
        assertEquals(0, store.invites("Carol"));
    }

    @Test
    void claimSelectionUsesRewardPlaytimeBoundary() {
        ReferralStore store = openStore("claim-boundary.db");
        String code = store.profile("Inviter").code();
        store.bind("Invitee", code, 0, 1800);

        ReferralStore.ClaimSelection locked = store.claimCandidate("Invitee", 3600, name -> 3599L);
        assertNull(locked.candidate());
        assertEquals(1, locked.pending());

        ReferralStore.ClaimSelection ready = store.claimCandidate("INVITEE", 3600, name -> 3600L);
        assertNotNull(ready.candidate());
        assertEquals(ReferralStore.ClaimRole.INVITEE, ready.candidate().role());
        assertEquals("inviter", ready.candidate().inviter());

        ReferralStore.ClaimSelection inviter = store.claimCandidate("Inviter", 3600, name -> 3600L);
        assertNotNull(inviter.candidate());
        assertEquals(ReferralStore.ClaimRole.INVITER, inviter.candidate().role());
        assertEquals("invitee", inviter.candidate().invitee());
    }

    @Test
    void bothSidesClaimIndependentlyAndOnlyOnce() {
        ReferralStore store = openStore("independent.db");
        String code = store.profile("Inviter").code();
        store.bind("Invitee", code, 0, 1800);

        ReferralStore.ClaimCandidate inviteeSide =
                store.claimCandidate("Invitee", 3600, name -> 3600L).candidate();
        ReferralStore.ClaimCandidate inviterSide =
                store.claimCandidate("Inviter", 3600, name -> 3600L).candidate();
        assertNotNull(inviteeSide);
        assertNotNull(inviterSide);

        assertNotNull(store.reserve(inviteeSide, "Invitee"));
        assertNotNull(store.reserve(inviterSide, "Inviter"));
        assertNull(store.reserve(inviteeSide, "Invitee"));
        assertNull(store.reserve(inviterSide, "Inviter"));

        assertNull(store.claimCandidate("Invitee", 3600, name -> 3600L).candidate());
        assertNull(store.claimCandidate("Inviter", 3600, name -> 3600L).candidate());
        assertEquals(new ReferralStore.PlayerStats(0, 1L), store.playerStats("Invitee"));
        assertEquals(new ReferralStore.PlayerStats(1, 1L), store.playerStats("Inviter"));
    }

    @Test
    void releaseOnlyClearsTheMatchingReservation() {
        ReferralStore store = openStore("release.db");
        String code = store.profile("Inviter").code();
        store.bind("Invitee", code, 0, 1800);
        ReferralStore.ClaimCandidate candidate =
                store.claimCandidate("Invitee", 3600, name -> 3600L).candidate();
        assertNotNull(candidate);
        String token = store.reserve(candidate, "Invitee");
        assertNotNull(token);

        store.release(candidate, "stale-token");
        assertNull(store.claimCandidate("Invitee", 3600, name -> 3600L).candidate());

        store.release(candidate, token);
        ReferralStore.ClaimCandidate reopened =
                store.claimCandidate("Invitee", 3600, name -> 3600L).candidate();
        assertNotNull(reopened);
        assertNotNull(store.reserve(reopened, "Invitee"));
    }

    @Test
    void claimSelectionCanFallBackToTheOppositeSide() {
        ReferralStore store = openStore("fallback.db");
        String alice = store.profile("Alice").code();
        String bob = store.profile("Bob").code();
        store.bind("Bob", alice, 0, 1800);
        store.bind("Carol", bob, 0, 1800);

        ReferralStore.ClaimSelection first = store.claimCandidate("Bob", 3600, name -> 3600L);
        assertNotNull(first.candidate());
        assertEquals(ReferralStore.ClaimRole.INVITEE, first.candidate().role());

        ReferralStore.ClaimSelection fallback = store.claimCandidate("Bob", 3600,
                name -> 3600L, ReferralStore.ClaimRole.INVITEE);
        assertNotNull(fallback.candidate());
        assertEquals(ReferralStore.ClaimRole.INVITER, fallback.candidate().role());
        assertEquals("carol", fallback.candidate().invitee());
        assertEquals(2, fallback.pending());
    }

    @Test
    void pendingQueryDoesNotScanTheLinksTable() {
        SqliteDatabase database = open(directory.resolve("plan.db"));
        ReferralStore store = new ReferralStore(database);
        String code = store.profile("Inviter").code();
        store.bind("Invitee", code, 0, 1800);

        List<String> plan = database.query("EXPLAIN QUERY PLAN " + ReferralStore.SELECT_PENDING,
                row -> row.getString(4), "invitee", "invitee");
        assertTrue(plan.stream().noneMatch(detail -> detail.contains("SCAN referral_links")),
                () -> "Referral pending query scans the table: " + plan);
    }

    @Test
    void codesAndInvitationsPersistAcrossReopen() {
        Path file = directory.resolve("persistent.db");
        SqliteDatabase first = open(file);
        ReferralStore store = new ReferralStore(first);
        String code = store.profile("Inviter").code();
        assertEquals(ReferralStore.BindStatus.BOUND,
                store.bind("First", code, 0, 1800).status());
        first.close();

        SqliteDatabase second = open(file);
        ReferralStore reloaded = new ReferralStore(second);
        assertEquals(code, reloaded.profile("Inviter").code());
        assertEquals(1, reloaded.invites("Inviter"));
        assertEquals(ReferralStore.BindStatus.BOUND,
                reloaded.bind("Second", code, 0, 1800).status());
        assertEquals(2, reloaded.invites("Inviter"));
    }

    @Test
    void serverStatsAndLeaderboardAggregateStoredInvitations() {
        ReferralStore store = openStore("stats.db");
        String alice = store.profile("Alice").code();
        String bob = store.profile("Bob").code();
        store.profile("Carol");
        store.profile("Dave");
        store.bind("Bob", alice, 0, 1800);
        store.bind("Carol", alice, 0, 1800);
        store.bind("Dave", bob, 0, 1800);

        assertEquals(new ReferralStore.ServerStats(4L, 3L, 0L, 0L), store.stats());
        assertEquals(List.of(new ReferralStore.TopInviter("alice", 2),
                new ReferralStore.TopInviter("bob", 1)), store.topInviters(5));

        ReferralStore.ClaimCandidate candidate =
                store.claimCandidate("Bob", 3600, name -> 3600L).candidate();
        assertNotNull(candidate);
        assertNotNull(store.reserve(candidate, "Bob"));

        assertEquals(new ReferralStore.ServerStats(4L, 3L, 1L, 0L), store.stats());
        assertEquals(new ReferralStore.PlayerStats(1, 1L), store.playerStats("Bob"));
        assertEquals(new ReferralStore.PlayerStats(2, 0L), store.playerStats("Alice"));
    }

    @Test
    void inviteePageUsesInviteCountAndOrdersStably() {
        SqliteDatabase database = open(directory.resolve("list.db"));
        ReferralStore store = new ReferralStore(database);
        String code = store.profile("Inviter").code();
        for (String invitee : List.of("Carol", "Alice", "Bob", "Dave", "Erin", "Frank", "Grace")) {
            assertEquals(ReferralStore.BindStatus.BOUND,
                    store.bind(invitee, code, 0, 1800).status());
        }
        // Equal binding times make the account the stable tie-breaker across pages.
        database.execute("UPDATE referral_links SET bound_at = 1000");

        ReferralStore.InviteePage first = store.invitees("Inviter", 5, 0);
        assertEquals(7, first.total());
        assertEquals(List.of(
                new ReferralStore.Invitee("alice", false, false),
                new ReferralStore.Invitee("bob", false, false),
                new ReferralStore.Invitee("carol", false, false),
                new ReferralStore.Invitee("dave", false, false),
                new ReferralStore.Invitee("erin", false, false)), first.entries());

        ReferralStore.InviteePage second = store.invitees("Inviter", 5, 5);
        assertEquals(7, second.total());
        assertEquals(List.of(new ReferralStore.Invitee("frank", false, false),
                new ReferralStore.Invitee("grace", false, false)), second.entries());
    }

    @Test
    void inviterInfoReportsTheLinkAndInviteeClaimState() {
        SqliteDatabase database = open(directory.resolve("inviter-info.db"));
        ReferralStore store = new ReferralStore(database);
        String code = store.profile("Inviter").code();
        store.bind("Invitee", code, 0, 1800);

        assertEquals(Optional.of(new ReferralStore.InviterInfo("inviter", false)),
                store.inviter("INVITEE"));

        ReferralStore.ClaimCandidate candidate =
                store.claimCandidate("Invitee", 3600, name -> 3600L).candidate();
        assertNotNull(candidate);
        assertNotNull(store.reserve(candidate, "Invitee"));
        assertEquals(Optional.of(new ReferralStore.InviterInfo("inviter", true)),
                store.inviter("Invitee"));
        assertTrue(store.inviter("Unknown").isEmpty());
    }

    private ReferralStore openStore(String fileName) {
        return new ReferralStore(open(directory.resolve(fileName)));
    }
}
