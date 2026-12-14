package io.github.brov3r.citizens.api;

import io.github.brov3r.citizens.npc.Citizen;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoutineRegistryTest {

    @Test
    void conditionAndActionAreEvaluatedForNamespacedIds() {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Citizen alice = citizen("Alice");
        Citizen bob = citizen("Bob");

        registry.registerCondition(owner, "example:is-alice", npc -> npc.name().equals("Alice"));
        registry.registerCondition(owner, "example:guard.patrol-1", npc -> true);
        registry.registerAction(owner, "a:b", npc -> npc.name().equals("Alice"));

        assertTrue(registry.test("example:is-alice", alice));
        assertFalse(registry.test("example:is-alice", bob));
        assertTrue(registry.test("example:guard.patrol-1", bob));
        assertFalse(registry.test("a:b", alice));
        assertTrue(registry.execute("a:b", alice));
        assertFalse(registry.execute("a:b", bob));
        assertFalse(registry.execute("example:is-alice", alice));
    }

    @Test
    void conditionAndActionShareIdentifierOwnership() {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        Citizen alice = citizen("Alice");

        registry.registerCondition(owner, "example:routine", npc -> true);
        registry.registerAction(owner, "example:routine", npc -> true);

        assertTrue(registry.test("example:routine", alice));
        assertTrue(registry.execute("example:routine", alice));

        assertThrows(IllegalStateException.class,
                () -> registry.registerCondition(otherOwner, "example:routine", npc -> false));
        assertThrows(IllegalStateException.class,
                () -> registry.registerAction(otherOwner, "example:routine", npc -> false));
        assertTrue(registry.test("example:routine", alice));
        assertTrue(registry.execute("example:routine", alice));
    }

    @Test
    void invalidArgumentsAndIdentifiersAreRejected() {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Predicate<Citizen> predicate = npc -> true;

        assertThrows(NullPointerException.class,
                () -> registry.registerCondition(null, "example:routine", predicate));
        assertThrows(NullPointerException.class,
                () -> registry.registerCondition(owner, null, predicate));
        assertThrows(NullPointerException.class,
                () -> registry.registerCondition(owner, "example:routine", null));
        assertThrows(NullPointerException.class,
                () -> registry.registerAction(null, "example:routine", predicate));
        assertThrows(NullPointerException.class,
                () -> registry.registerAction(owner, null, predicate));
        assertThrows(NullPointerException.class,
                () -> registry.registerAction(owner, "example:routine", null));
        assertThrows(NullPointerException.class, () -> registry.unregisterAll(null));

        List<String> invalidIds = List.of("", "routine", "Example:routine", "example:",
                ":routine", "example:Routine", "example: routine", "example:routine:extra",
                "example/routine", " example:routine");
        for (String invalid : invalidIds) {
            assertThrows(IllegalArgumentException.class,
                    () -> registry.registerCondition(owner, invalid, predicate), invalid);
            assertThrows(IllegalArgumentException.class,
                    () -> registry.registerAction(owner, invalid, predicate), invalid);
        }
    }

    @Test
    void unknownInvalidAndNullCitizenRoutinesReturnFalseWithoutInvokingCallbacks() {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Citizen alice = citizen("Alice");
        AtomicInteger calls = new AtomicInteger();

        registry.registerCondition(owner, "example:condition", npc -> {
            calls.incrementAndGet();
            return true;
        });
        registry.registerAction(owner, "example:action", npc -> {
            calls.incrementAndGet();
            return true;
        });

        assertFalse(registry.test(null, alice));
        assertFalse(registry.test("", alice));
        assertFalse(registry.test("Missing", alice));
        assertFalse(registry.test("example:missing", alice));
        assertFalse(registry.execute(null, alice));
        assertFalse(registry.execute("invalid", alice));
        assertFalse(registry.execute("example:missing", alice));
        assertFalse(registry.test("example:condition", null));
        assertFalse(registry.execute("example:action", null));
        assertEquals(0, calls.get());
    }

    @Test
    void revokedRoutinesReturnFalse() {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Citizen alice = citizen("Alice");
        AtomicInteger calls = new AtomicInteger();

        registry.registerCondition(owner, "example:condition", npc -> {
            calls.incrementAndGet();
            return true;
        });
        registry.registerAction(owner, "example:action", npc -> {
            calls.incrementAndGet();
            return true;
        });
        assertTrue(registry.test("example:condition", alice));
        assertTrue(registry.execute("example:action", alice));
        assertEquals(2, calls.get());

        registry.unregisterAll(owner);
        assertFalse(registry.test("example:condition", alice));
        assertFalse(registry.execute("example:action", alice));
        assertEquals(2, calls.get());

        registry.registerCondition(owner, "example:condition", npc -> true);
        registry.registerAction(owner, "example:action", npc -> true);
        registry.clear();
        assertFalse(registry.test("example:condition", alice));
        assertFalse(registry.execute("example:action", alice));
    }

    @Test
    void duplicateRegistrationIsRejectedWithoutReplacingPredicateOrOwner() {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        Citizen alice = citizen("Alice");
        Citizen bob = citizen("Bob");
        AtomicInteger conditionCalls = new AtomicInteger();
        AtomicInteger actionCalls = new AtomicInteger();

        registry.registerCondition(owner, "example:check", npc -> {
            conditionCalls.incrementAndGet();
            return npc == alice;
        });
        assertThrows(IllegalStateException.class,
                () -> registry.registerCondition(owner, "example:check", npc -> false));
        assertThrows(IllegalStateException.class,
                () -> registry.registerCondition(otherOwner, "example:check", npc -> false));
        assertThrows(IllegalStateException.class,
                () -> registry.registerAction(otherOwner, "example:check", npc -> false));
        assertTrue(registry.test("example:check", alice));
        assertFalse(registry.test("example:check", bob));
        assertEquals(2, conditionCalls.get());

        registry.registerAction(owner, "example:run", npc -> {
            actionCalls.incrementAndGet();
            return npc == alice;
        });
        assertThrows(IllegalStateException.class,
                () -> registry.registerAction(owner, "example:run", npc -> false));
        assertThrows(IllegalStateException.class,
                () -> registry.registerAction(otherOwner, "example:run", npc -> false));
        assertThrows(IllegalStateException.class,
                () -> registry.registerCondition(otherOwner, "example:run", npc -> false));
        assertTrue(registry.execute("example:run", alice));
        assertFalse(registry.execute("example:run", bob));
        assertEquals(2, actionCalls.get());
    }

    @Test
    void ownershipUsesObjectIdentityAndIgnoresEqualsAndHashCode() {
        RoutineRegistry registry = new RoutineRegistry();
        String owner = new String("shared-owner");
        String equalOwner = new String("shared-owner");
        assertNotSame(owner, equalOwner);
        assertEquals(owner, equalOwner);
        Citizen alice = citizen("Alice");

        registry.registerCondition(owner, "example:guard", npc -> true);
        registry.registerAction(owner, "example:action", npc -> true);

        assertThrows(IllegalStateException.class,
                () -> registry.registerCondition(equalOwner, "example:guard", npc -> false));
        assertThrows(IllegalStateException.class,
                () -> registry.registerAction(equalOwner, "example:guard", npc -> false));
        registry.unregisterAll(equalOwner);
        assertTrue(registry.test("example:guard", alice));
        assertTrue(registry.execute("example:action", alice));

        HostileOwner hostileOwner = new HostileOwner();
        HostileOwner otherHostile = new HostileOwner();
        registry.registerCondition(hostileOwner, "example:hostile", npc -> true);
        assertTrue(registry.test("example:hostile", alice));
        assertThrows(IllegalStateException.class,
                () -> registry.registerCondition(otherHostile, "example:hostile", npc -> false));
        registry.unregisterAll(hostileOwner);
        assertFalse(registry.test("example:hostile", alice));
        registry.unregisterAll(otherHostile);
    }

    @Test
    void unregisterAllRemovesOnlyMatchingOwnerAndClearRemovesAll() {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        Citizen alice = citizen("Alice");

        registry.registerCondition(owner, "example:first", npc -> true);
        registry.registerAction(owner, "example:first", npc -> true);
        registry.registerCondition(otherOwner, "example:second", npc -> true);
        registry.registerAction(otherOwner, "example:second", npc -> true);

        registry.unregisterAll(owner);
        registry.unregisterAll(owner);
        registry.unregisterAll(new Object());
        assertFalse(registry.test("example:first", alice));
        assertFalse(registry.execute("example:first", alice));
        assertTrue(registry.test("example:second", alice));
        assertTrue(registry.execute("example:second", alice));

        registry.clear();
        assertFalse(registry.test("example:second", alice));
        assertFalse(registry.execute("example:second", alice));
    }

    @Test
    void predicateFailuresAreLoggedAndReturnFalse() {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Citizen alice = citizen("Alice");
        AtomicInteger conditionCalls = new AtomicInteger();
        AtomicInteger actionCalls = new AtomicInteger();

        registry.registerCondition(owner, "example:condition", npc -> {
            conditionCalls.incrementAndGet();
            throw new IllegalStateException("condition failure");
        });
        registry.registerAction(owner, "example:action", npc -> {
            actionCalls.incrementAndGet();
            throw new IllegalStateException("action failure");
        });

        assertFalse(registry.test("example:condition", alice));
        assertFalse(registry.test("example:condition", alice));
        assertEquals(2, conditionCalls.get());
        assertFalse(registry.execute("example:action", alice));
        assertFalse(registry.execute("example:action", alice));
        assertEquals(2, actionCalls.get());
    }

    @Test
    void callbacksAreInvokedOutsideRegistryLock() throws Exception {
        assertCallbackOutsideLock(true);
        assertCallbackOutsideLock(false);
    }

    @Test
    void concurrentDuplicateRegistrationAllowsExactlyOneOwner() throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        Object firstOwner = new Object();
        Object secondOwner = new Object();
        Citizen alice = citizen("Alice");
        AtomicInteger firstCalls = new AtomicInteger();
        AtomicInteger secondCalls = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Boolean> first = executor.submit(() -> raceRegister(registry, firstOwner,
                    npc -> {
                        firstCalls.incrementAndGet();
                        return true;
                    }, ready, start));
            Future<Boolean> second = executor.submit(() -> raceRegister(registry, secondOwner,
                    npc -> {
                        secondCalls.incrementAndGet();
                        return true;
                    }, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            boolean firstWon = first.get(5, TimeUnit.SECONDS);
            boolean secondWon = second.get(5, TimeUnit.SECONDS);
            assertTrue(firstWon ^ secondWon);
            assertTrue(registry.test("example:race", alice));
            assertEquals(firstWon ? 1 : 0, firstCalls.get());
            assertEquals(secondWon ? 1 : 0, secondCalls.get());
        } finally {
            executor.shutdownNow();
        }
    }

    private static void assertCallbackOutsideLock(boolean condition) throws Exception {
        RoutineRegistry registry = new RoutineRegistry();
        Object owner = new Object();
        Citizen alice = citizen("Alice");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch clearDone = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        Predicate<Citizen> callback = npc -> {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            return true;
        };

        try {
            if (condition) {
                registry.registerCondition(owner, "example:check", callback);
            } else {
                registry.registerAction(owner, "example:check", callback);
            }
            Future<Boolean> call = executor.submit(() -> condition
                    ? registry.test("example:check", alice)
                    : registry.execute("example:check", alice));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Future<?> clear = executor.submit(() -> {
                registry.clear();
                clearDone.countDown();
            });
            assertTrue(clearDone.await(1, TimeUnit.SECONDS),
                    "Registry lock must not be held while a routine callback is running");
            release.countDown();
            assertTrue(call.get(5, TimeUnit.SECONDS));
            clear.get(5, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static boolean raceRegister(RoutineRegistry registry, Object owner,
                                        Predicate<Citizen> condition, CountDownLatch ready,
                                        CountDownLatch start) throws InterruptedException {
        ready.countDown();
        start.await();
        try {
            registry.registerCondition(owner, "example:race", condition);
            return true;
        } catch (IllegalStateException expected) {
            return false;
        }
    }

    private static Citizen citizen(String name) {
        return new Citizen(UUID.randomUUID(), name, false, List.of(), "", 0f, 0f, 0, 0f);
    }

    private static final class HostileOwner {
        @Override
        public int hashCode() {
            throw new AssertionError("Owner hashCode must not be invoked");
        }

        @Override
        public boolean equals(Object other) {
            throw new AssertionError("Owner equals must not be invoked");
        }
    }
}
