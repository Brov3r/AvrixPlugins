package io.github.brov3r.citizens.npc;

import com.avrix.api.events.EventManager;
import io.github.brov3r.citizens.npc.LeaderDefense.Snapshot;
import io.github.brov3r.citizens.npc.LeaderDefense.Store;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeaderDefenseTest {

    @Test
    void damageConfirmationRequiresPositiveFiniteNumber() {
        assertTrue(LeaderDefense.isConfirmedDamage(1));
        assertTrue(LeaderDefense.isConfirmedDamage(1L));
        assertTrue(LeaderDefense.isConfirmedDamage(0.5f));
        assertTrue(LeaderDefense.isConfirmedDamage(2.5d));

        assertFalse(LeaderDefense.isConfirmedDamage(null));
        assertFalse(LeaderDefense.isConfirmedDamage("1"));
        assertFalse(LeaderDefense.isConfirmedDamage(Boolean.TRUE));
        assertFalse(LeaderDefense.isConfirmedDamage(0));
        assertFalse(LeaderDefense.isConfirmedDamage(-0.0d));
        assertFalse(LeaderDefense.isConfirmedDamage(-1.5f));
        assertFalse(LeaderDefense.isConfirmedDamage(Float.NaN));
        assertFalse(LeaderDefense.isConfirmedDamage(Double.NaN));
        assertFalse(LeaderDefense.isConfirmedDamage(Float.POSITIVE_INFINITY));
        assertFalse(LeaderDefense.isConfirmedDamage(Double.NEGATIVE_INFINITY));
    }

    @Test
    void countConfirmationRequiresExactlyOne() {
        assertTrue(LeaderDefense.isConfirmedCount(1));
        assertTrue(LeaderDefense.isConfirmedCount(1L));
        assertTrue(LeaderDefense.isConfirmedCount(1.0f));
        assertTrue(LeaderDefense.isConfirmedCount(1.0d));

        assertFalse(LeaderDefense.isConfirmedCount(null));
        assertFalse(LeaderDefense.isConfirmedCount("1"));
        assertFalse(LeaderDefense.isConfirmedCount(Boolean.TRUE));
        assertFalse(LeaderDefense.isConfirmedCount(0));
        assertFalse(LeaderDefense.isConfirmedCount(2));
        assertFalse(LeaderDefense.isConfirmedCount(0.5d));
        assertFalse(LeaderDefense.isConfirmedCount(1.0001d));
        assertFalse(LeaderDefense.isConfirmedCount(Float.NaN));
        assertFalse(LeaderDefense.isConfirmedCount(Double.POSITIVE_INFINITY));
    }

    @Test
    void freshnessUsesTenSecondTtlBoundary() {
        assertEquals(10_000L, LeaderDefense.TTL_MILLIS);
        assertTrue(LeaderDefense.isFresh(1_000L, 1_000L));
        assertTrue(LeaderDefense.isFresh(1_000L, 999L));
        assertTrue(LeaderDefense.isFresh(1_000L, 10_999L));
        assertFalse(LeaderDefense.isFresh(1_000L, 11_000L));
        assertFalse(LeaderDefense.isFresh(1_000L, 11_001L));
        assertFalse(LeaderDefense.isFresh(0L, Long.MAX_VALUE));
        assertFalse(LeaderDefense.isFresh(Long.MIN_VALUE, Long.MAX_VALUE));
    }

    @Test
    void storeRejectsMissingAndSelfAggressors() {
        Store<Object> store = new Store<>();
        Object leader = new Object();
        Object attacker = new Object();

        assertFalse(store.record(null, 1L, (short) 1, attacker, 2L, (short) 2, 1_000L));
        assertFalse(store.record(leader, 1L, (short) 1, null, 2L, (short) 2, 1_000L));
        assertFalse(store.record(leader, 1L, (short) 1, leader, 2L, (short) 2, 1_000L));
        assertEquals(0, store.size());
        assertNull(store.lookup(null, 1L, (short) 1, 1_000L));
        assertNull(store.lookup(leader, 1L, (short) 1, 1_000L));
    }

    @Test
    void storeLookupReturnsAggressorUntilTtlExpires() {
        Store<Object> store = new Store<>();
        Object leader = new Object();
        Object attacker = new Object();
        assertTrue(store.record(leader, 7L, (short) 3, attacker, 9L, (short) 4, 1_000L));

        Snapshot<Object> snapshot = store.lookup(leader, 7L, (short) 3, 10_999L);
        assertNotNull(snapshot);
        assertSame(attacker, snapshot.player());
        assertEquals(9L, snapshot.connectionGuid());
        assertEquals((short) 4, snapshot.onlineId());
        assertEquals(1_000L, snapshot.recordedAtMillis());

        assertNull(store.lookup(leader, 7L, (short) 3, 11_000L));
        assertEquals(0, store.size());
    }

    @Test
    void storeLookupRequiresExactLeaderIdentityAndConnectionIdentity() {
        Store<Object> store = new Store<>();
        Object leader = new Object();
        Object impostor = new Object();
        Object attacker = new Object();
        assertTrue(store.record(leader, 7L, (short) 3, attacker, 9L, (short) 4, 1_000L));

        assertNull(store.lookup(leader, 8L, (short) 3, 1_000L));
        assertNull(store.lookup(leader, 7L, (short) 5, 1_000L));
        assertNotNull(store.lookup(leader, 7L, (short) 3, 1_000L));
        assertEquals(1, store.size());

        assertNull(store.lookup(impostor, 7L, (short) 3, 1_000L));
        assertEquals(0, store.size());
        assertNull(store.lookup(leader, 7L, (short) 3, 1_000L));
    }

    @Test
    void storeBoundsEntriesAndDiscardsOldestRecord() {
        Store<Object> store = new Store<>();
        int total = LeaderDefense.MAX_ENTRIES + 5;
        List<Object> leaders = new ArrayList<>();
        List<Object> attackers = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            Object leader = new Object();
            Object attacker = new Object();
            leaders.add(leader);
            attackers.add(attacker);
            assertTrue(store.record(leader, i + 1L, (short) i,
                    attacker, i + 100L, (short) (i + 10), 1_000L));
        }

        assertEquals(LeaderDefense.MAX_ENTRIES, store.size());
        int evicted = total - LeaderDefense.MAX_ENTRIES;
        for (int i = 0; i < evicted; i++) {
            assertNull(store.lookup(leaders.get(i), i + 1L, (short) i, 1_000L));
        }
        for (int i = evicted; i < total; i++) {
            Snapshot<Object> snapshot = store.lookup(leaders.get(i), i + 1L, (short) i, 1_000L);
            assertNotNull(snapshot);
            assertSame(attackers.get(i), snapshot.player());
        }
        assertEquals(LeaderDefense.MAX_ENTRIES, store.size());
    }

    @Test
    void storeReplacesRecordForSameLeaderAndKeepsBound() {
        Store<Object> store = new Store<>();
        Object leader = new Object();
        Object first = new Object();
        Object second = new Object();
        assertTrue(store.record(leader, 1L, (short) 2, first, 3L, (short) 4, 1_000L));
        assertTrue(store.record(leader, 1L, (short) 2, second, 5L, (short) 6, 2_000L));

        assertEquals(1, store.size());
        Snapshot<Object> snapshot = store.lookup(leader, 1L, (short) 2, 2_500L);
        assertNotNull(snapshot);
        assertSame(second, snapshot.player());
        assertEquals(5L, snapshot.connectionGuid());
        assertEquals((short) 6, snapshot.onlineId());
        assertEquals(2_000L, snapshot.recordedAtMillis());

        assertNull(store.lookup(leader, 1L, (short) 2, 12_000L));
        assertEquals(0, store.size());
    }

    @Test
    void storeClearRemovesAllRecords() {
        Store<Object> store = new Store<>();
        Object leader = new Object();
        Object attacker = new Object();
        assertTrue(store.record(leader, 1L, (short) 2, attacker, 3L, (short) 4, 1_000L));
        assertEquals(1, store.size());

        store.clear();
        assertEquals(0, store.size());
        assertNull(store.lookup(leader, 1L, (short) 2, 1_000L));
    }

    @Test
    void constructorRegistersListenerAndCloseUnregistersIdempotently() {
        String event = "OnWeaponHitXp";
        int before = EventManager.getSubscriberCount(event);
        LeaderDefense defense = new LeaderDefense(new Followers(null));
        try {
            assertEquals(before + 1, EventManager.getSubscriberCount(event));
            EventManager.publish(event, null, null, null, null, null);
        } finally {
            defense.close();
        }

        assertEquals(before, EventManager.getSubscriberCount(event));
        defense.close();
        assertEquals(before, EventManager.getSubscriberCount(event));
    }
}
