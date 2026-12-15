package io.github.brov3r.richmessages.message;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DisconnectTrackerTest {
    private static final int SLOTS = 4;

    @Test
    void recognizesExactKickAndBanDescriptions() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object gameKick = new Object();
        Object apiKick = new Object();
        Object gameBan = new Object();
        Object apiBan = new Object();

        tracker.record(singlePlayerSlot(gameKick), singleUsernameSlot("Alice"), "command-kick");
        tracker.record(singlePlayerSlot(apiKick), singleUsernameSlot("Bob"), "avrix-kick");
        tracker.record(singlePlayerSlot(gameBan), singleUsernameSlot("Carol"), "command-banid");
        tracker.record(singlePlayerSlot(apiBan), singleUsernameSlot("Dave"), "avrix-ban");

        assertThat(tracker.consume(gameKick)).isEqualTo(DisconnectTracker.Cause.KICK);
        assertThat(tracker.consume(apiKick)).isEqualTo(DisconnectTracker.Cause.KICK);
        assertThat(tracker.consume(gameBan)).isEqualTo(DisconnectTracker.Cause.BAN);
        assertThat(tracker.consume(apiBan)).isEqualTo(DisconnectTracker.Cause.BAN);
    }

    @Test
    void ignoresMissingUnknownAndTechnicalDescriptions() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object player = new Object();

        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), null);
        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.LEAVE);

        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), "unknown-command");
        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.LEAVE);

        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), "avrix-temporary-ban");
        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.LEAVE);

        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), "login-rejected");
        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.LEAVE);
    }

    @Test
    void unrelatedLaterRequestsDoNotEraseRecognizedCause() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object player = new Object();

        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), "command-kick");
        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), null);
        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), "login-rejected");

        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.KICK);
    }

    @Test
    void keepsFirstRecognizedCauseForPlayer() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object player = new Object();

        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), "avrix-kick");
        tracker.record(singlePlayerSlot(player), singleUsernameSlot("Alice"), "avrix-ban");

        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.KICK);
        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.LEAVE);
    }

    @Test
    void consumptionIsOneShotAndIsolatedByPlayer() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object kicked = new Object();
        Object banned = new Object();

        tracker.record(singlePlayerSlot(kicked), singleUsernameSlot("Alice"), "command-kick");
        tracker.record(singlePlayerSlot(banned), singleUsernameSlot("Bob"), "command-banid");

        assertThat(tracker.consume(kicked)).isEqualTo(DisconnectTracker.Cause.KICK);
        assertThat(tracker.consume(kicked)).isEqualTo(DisconnectTracker.Cause.LEAVE);
        assertThat(tracker.consume(banned)).isEqualTo(DisconnectTracker.Cause.BAN);
    }

    @Test
    void skipsSplitScreenEvenWhenSecondSlotOnlyHasUsername() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object player = new Object();
        Object[] players = new Object[SLOTS];
        String[] usernames = new String[SLOTS];
        players[0] = player;
        usernames[0] = "Alice";
        usernames[1] = "Bob";

        tracker.record(players, usernames, "command-kick");

        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.LEAVE);
    }

    @Test
    void ignoresSessionWithoutPlayerAndSharedSplitScreen() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object[] players = new Object[SLOTS];
        String[] usernames = new String[SLOTS];
        usernames[0] = "Alice";

        tracker.record(players, usernames, "command-banid");
        assertThat(tracker.consume(null)).isEqualTo(DisconnectTracker.Cause.LEAVE);

        Object first = new Object();
        Object second = new Object();
        Object[] sharedPlayers = new Object[SLOTS];
        String[] sharedUsernames = new String[SLOTS];
        sharedPlayers[0] = first;
        sharedPlayers[1] = second;
        sharedUsernames[0] = "Alice";
        sharedUsernames[1] = "Bob";

        tracker.record(sharedPlayers, sharedUsernames, "command-kick");

        assertThat(tracker.consume(first)).isEqualTo(DisconnectTracker.Cause.LEAVE);
        assertThat(tracker.consume(second)).isEqualTo(DisconnectTracker.Cause.LEAVE);
    }

    @Test
    void guardsNullAndMismatchedArrays() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object player = new Object();

        tracker.record(null, singleUsernameSlot("Alice"), "command-kick");
        tracker.record(singlePlayerSlot(player), null, "command-kick");
        tracker.record(singlePlayerSlot(player), new String[]{"Alice", "Bob"}, "command-kick");

        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.LEAVE);
    }

    @Test
    void ignoresBlankUsernamesWhenCountingOccupiedSlots() {
        DisconnectTracker<Object> tracker = new DisconnectTracker<>();
        Object player = new Object();
        Object[] players = new Object[SLOTS];
        String[] usernames = new String[SLOTS];
        players[1] = player;
        usernames[0] = "   ";
        usernames[1] = "Alice";

        tracker.record(players, usernames, "avrix-ban");

        assertThat(tracker.consume(player)).isEqualTo(DisconnectTracker.Cause.BAN);
    }

    private static Object[] singlePlayerSlot(Object player) {
        Object[] players = new Object[SLOTS];
        players[0] = player;
        return players;
    }

    private static String[] singleUsernameSlot(String username) {
        String[] usernames = new String[SLOTS];
        usernames[0] = username;
        return usernames;
    }
}
