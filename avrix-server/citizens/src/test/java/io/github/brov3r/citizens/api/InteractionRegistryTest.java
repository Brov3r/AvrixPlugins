package io.github.brov3r.citizens.api;

import org.junit.jupiter.api.Test;
import zombie.network.PacketTypes;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InteractionRegistryTest {

    private static final PacketTypes.PacketType EQUIP = PacketTypes.PacketType.Equip;
    private static final PacketTypes.PacketType PLAYER_XP = PacketTypes.PacketType.PlayerXp;

    @Test
    void specificHandlerTakesPrecedenceOverCommonFallback() {
        InteractionRegistry registry = new InteractionRegistry();
        Object specificOwner = new Object();
        Object commonOwner = new Object();
        UUID npcId = UUID.randomUUID();
        UUID otherNpcId = UUID.randomUUID();
        AtomicInteger specificCalls = new AtomicInteger();
        AtomicInteger commonCalls = new AtomicInteger();

        registry.register(commonOwner, EQUIP, interaction -> {
            commonCalls.incrementAndGet();
            return false;
        });
        registry.register(specificOwner, npcId, EQUIP, interaction -> {
            specificCalls.incrementAndGet();
            return true;
        });

        assertTrue(registry.hasHandler(npcId, EQUIP));
        assertTrue(registry.hasHandler(otherNpcId, EQUIP));
        assertTrue(registry.hasHandler(null, EQUIP));
        assertTrue(registry.dispatchTo(npcId, EQUIP, null));
        assertEquals(1, specificCalls.get());
        assertEquals(0, commonCalls.get());

        assertFalse(registry.dispatchTo(otherNpcId, EQUIP, null));
        assertEquals(1, specificCalls.get());
        assertEquals(1, commonCalls.get());

        registry.unregisterAll(specificOwner);
        assertTrue(registry.hasHandler(npcId, EQUIP));
        assertFalse(registry.dispatchTo(npcId, EQUIP, null));
        assertEquals(2, commonCalls.get());

        registry.unregisterAll(commonOwner);
        assertFalse(registry.hasHandler(npcId, EQUIP));
        assertFalse(registry.dispatchTo(npcId, EQUIP, null));
        assertEquals(2, commonCalls.get());
    }

    @Test
    void dispatchReturnsFalseWhenHandlerReturnsFalseOrThrows() {
        InteractionRegistry registry = new InteractionRegistry();
        Object owner = new Object();
        UUID npcId = UUID.randomUUID();

        registry.register(owner, npcId, EQUIP, interaction -> false);
        assertFalse(registry.dispatchTo(npcId, EQUIP, null));

        registry.register(owner, npcId, PLAYER_XP, interaction -> {
            throw new IllegalStateException("handler failure");
        });
        assertFalse(registry.dispatchTo(npcId, PLAYER_XP, null));
        assertTrue(registry.hasHandler(npcId, PLAYER_XP));
        assertFalse(registry.dispatchTo(npcId, PLAYER_XP, null));
    }

    @Test
    void duplicateRegistrationIsRejectedWithoutReplacingHandler() {
        InteractionRegistry registry = new InteractionRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        UUID npcId = UUID.randomUUID();
        AtomicInteger calls = new AtomicInteger();

        registry.register(owner, EQUIP, interaction -> {
            calls.incrementAndGet();
            return true;
        });
        assertThrows(IllegalStateException.class,
                () -> registry.register(owner, EQUIP, interaction -> false));
        assertThrows(IllegalStateException.class,
                () -> registry.register(otherOwner, EQUIP, interaction -> false));
        assertTrue(registry.dispatchTo(UUID.randomUUID(), EQUIP, null));
        assertEquals(1, calls.get());

        registry.register(owner, npcId, PLAYER_XP, interaction -> {
            calls.incrementAndGet();
            return true;
        });
        assertThrows(IllegalStateException.class,
                () -> registry.register(owner, npcId, PLAYER_XP, interaction -> false));
        assertThrows(IllegalStateException.class,
                () -> registry.register(otherOwner, npcId, PLAYER_XP, interaction -> false));
        assertTrue(registry.dispatchTo(npcId, PLAYER_XP, null));
        assertEquals(2, calls.get());
    }

    @Test
    void unregisterAllUsesIdentityAndClearRemovesEverything() {
        InteractionRegistry registry = new InteractionRegistry();
        String owner = new String("shared-owner");
        String equalOwner = new String("shared-owner");
        assertNotSame(owner, equalOwner);
        assertEquals(owner, equalOwner);
        UUID npcId = UUID.randomUUID();

        registry.register(owner, npcId, EQUIP, interaction -> true);
        registry.register(owner, PLAYER_XP, interaction -> true);

        registry.unregisterAll(equalOwner);
        assertTrue(registry.hasHandler(npcId, EQUIP));
        assertTrue(registry.hasHandler(null, PLAYER_XP));

        registry.unregisterAll(owner);
        assertFalse(registry.hasHandler(npcId, EQUIP));
        assertFalse(registry.hasHandler(null, PLAYER_XP));

        Object otherOwner = new Object();
        registry.register(otherOwner, npcId, EQUIP, interaction -> true);
        registry.register(otherOwner, PLAYER_XP, interaction -> true);
        registry.clear();
        assertFalse(registry.hasHandler(npcId, EQUIP));
        assertFalse(registry.hasHandler(null, PLAYER_XP));
        assertFalse(registry.dispatchTo(npcId, EQUIP, null));
    }

    @Test
    void handlerIsInvokedOutsideRegistryLock() throws Exception {
        InteractionRegistry registry = new InteractionRegistry();
        Object owner = new Object();
        UUID npcId = UUID.randomUUID();
        CountDownLatch handlerEntered = new CountDownLatch(1);
        CountDownLatch releaseHandler = new CountDownLatch(1);
        CountDownLatch clearDone = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            registry.register(owner, npcId, EQUIP, interaction -> {
                handlerEntered.countDown();
                try {
                    releaseHandler.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
                return true;
            });

            Future<Boolean> dispatch = executor.submit(
                    () -> registry.dispatchTo(npcId, EQUIP, null));
            assertTrue(handlerEntered.await(5, TimeUnit.SECONDS));

            Future<?> clear = executor.submit(() -> {
                registry.clear();
                clearDone.countDown();
            });
            assertTrue(clearDone.await(1, TimeUnit.SECONDS),
                    "Registry lock must not be held while a handler is running");

            releaseHandler.countDown();
            assertTrue(dispatch.get(5, TimeUnit.SECONDS));
            clear.get(5, TimeUnit.SECONDS);
        } finally {
            releaseHandler.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentDuplicateSpecificRegistrationAllowsExactlyOneHandler() throws Exception {
        InteractionRegistry registry = new InteractionRegistry();
        UUID npcId = UUID.randomUUID();
        Object firstOwner = new Object();
        Object secondOwner = new Object();
        AtomicInteger firstCalls = new AtomicInteger();
        AtomicInteger secondCalls = new AtomicInteger();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            Future<Boolean> first = executor.submit(() -> raceRegister(registry, firstOwner,
                    npcId, interaction -> {
                        firstCalls.incrementAndGet();
                        return true;
                    }, ready, start));
            Future<Boolean> second = executor.submit(() -> raceRegister(registry, secondOwner,
                    npcId, interaction -> {
                        secondCalls.incrementAndGet();
                        return true;
                    }, ready, start));

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            boolean firstWon = first.get(5, TimeUnit.SECONDS);
            boolean secondWon = second.get(5, TimeUnit.SECONDS);

            assertTrue(firstWon ^ secondWon);
            assertTrue(registry.dispatchTo(npcId, EQUIP, null));
            assertEquals(firstWon ? 1 : 0, firstCalls.get());
            assertEquals(secondWon ? 1 : 0, secondCalls.get());
        } finally {
            executor.shutdownNow();
        }
    }

    private static boolean raceRegister(InteractionRegistry registry, Object owner, UUID npcId,
                                        InteractionHandler handler, CountDownLatch ready,
                                        CountDownLatch start) throws InterruptedException {
        ready.countDown();
        start.await();
        try {
            registry.register(owner, npcId, EQUIP, handler);
            return true;
        } catch (IllegalStateException expected) {
            return false;
        }
    }
}
