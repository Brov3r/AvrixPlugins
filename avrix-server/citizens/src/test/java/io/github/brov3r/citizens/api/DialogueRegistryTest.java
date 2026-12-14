package io.github.brov3r.citizens.api;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DialogueRegistryTest {

    @Test
    void registerStoresProviderAndConditionForNamespacedLowerCaseIds() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        DialogueProvider provider = provider("trade");
        DialogueProvider openProvider = provider("trade-open");
        Predicate<DialogueContext> condition = context -> true;

        registry.register(owner, "market:trade", provider);
        registry.register(owner, "market:trade.open", openProvider);
        registry.register(owner, "a:b", provider("short"));
        registry.registerCondition(owner, "market:trade", condition);

        assertSame(provider, registry.find("market:trade").orElseThrow());
        assertSame(openProvider, registry.find("market:trade.open").orElseThrow());
        assertTrue(registry.find("a:b").isPresent());
        assertSame(condition, registry.condition("market:trade").orElseThrow());
    }

    @Test
    void registerAndBindRejectInvalidIdentifiers() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        DialogueProvider provider = provider("test");
        Predicate<DialogueContext> condition = context -> true;
        DialogueAction action = (context, input) -> true;
        UUID npcId = UUID.randomUUID();

        assertThrows(NullPointerException.class, () -> registry.register(null, "market:trade", provider));
        assertThrows(NullPointerException.class, () -> registry.register(owner, null, provider));
        assertThrows(NullPointerException.class, () -> registry.register(owner, "market:trade", null));
        assertThrows(NullPointerException.class,
                () -> registry.registerCondition(null, "market:trade", condition));
        assertThrows(NullPointerException.class,
                () -> registry.registerCondition(owner, null, condition));
        assertThrows(NullPointerException.class,
                () -> registry.registerCondition(owner, "market:trade", null));
        assertThrows(NullPointerException.class,
                () -> registry.registerAction(null, "example:action", action));
        assertThrows(NullPointerException.class,
                () -> registry.registerAction(owner, null, action));
        assertThrows(NullPointerException.class,
                () -> registry.registerAction(owner, "example:action", null));

        List<String> invalidIds = List.of("", "trade", "Market:trade", "market:", ":trade",
                "market:Trade", "market: trade", "market:trade:extra", "market/trade", " market:trade");
        for (String invalid : invalidIds) {
            assertThrows(IllegalArgumentException.class,
                    () -> registry.register(owner, invalid, provider), invalid);
            assertThrows(IllegalArgumentException.class,
                    () -> registry.registerCondition(owner, invalid, condition), invalid);
            assertThrows(IllegalArgumentException.class,
                    () -> registry.registerAction(owner, invalid, action), invalid);
            assertThrows(IllegalArgumentException.class,
                    () -> registry.bind(owner, npcId, invalid), invalid);
        }
    }

    @Test
    void duplicateRegistrationDoesNotReplaceOwnerProviderOrCondition() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        DialogueProvider first = provider("first");
        DialogueProvider second = provider("second");
        Predicate<DialogueContext> firstCondition = context -> true;
        Predicate<DialogueContext> secondCondition = context -> false;

        registry.register(owner, "market:trade", first);
        assertThrows(IllegalStateException.class,
                () -> registry.register(owner, "market:trade", second));
        assertSame(first, registry.find("market:trade").orElseThrow());

        assertThrows(IllegalStateException.class,
                () -> registry.register(otherOwner, "market:trade", second));
        assertSame(first, registry.find("market:trade").orElseThrow());
        assertThrows(IllegalStateException.class,
                () -> registry.registerCondition(otherOwner, "market:trade", firstCondition));

        registry.registerCondition(owner, "market:trade", firstCondition);
        assertThrows(IllegalStateException.class,
                () -> registry.registerCondition(owner, "market:trade", secondCondition));
        assertThrows(IllegalStateException.class,
                () -> registry.register(owner, "market:trade", first));
        assertSame(firstCondition, registry.condition("market:trade").orElseThrow());
    }

    @Test
    void conditionOnlyRegistrationDoesNotExposeProvider() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        Predicate<DialogueContext> condition = context -> true;

        registry.registerCondition(owner, "market:trade", condition);

        assertTrue(registry.find("market:trade").isEmpty());
        assertSame(condition, registry.condition("market:trade").orElseThrow());
        assertThrows(IllegalStateException.class,
                () -> registry.bind(owner, UUID.randomUUID(), "market:trade"));
    }

    @Test
    void lookupsReturnEmptyForNullInvalidAndUnknownIds() {
        DialogueRegistry registry = new DialogueRegistry();

        assertTrue(registry.find(null).isEmpty());
        assertTrue(registry.find("").isEmpty());
        assertTrue(registry.find("Missing").isEmpty());
        assertTrue(registry.find("market:missing").isEmpty());
        assertTrue(registry.condition(null).isEmpty());
        assertTrue(registry.condition("not-namespaced").isEmpty());
        assertTrue(registry.condition("market:missing").isEmpty());
        assertTrue(registry.action(null).isEmpty());
        assertTrue(registry.action("not-namespaced").isEmpty());
        assertTrue(registry.action("market:missing").isEmpty());
    }

    @Test
    void registerActionStoresActionAndRejectsReplacementOrForeignOwner() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        DialogueAction first = (context, input) -> true;
        DialogueAction second = (context, input) -> false;

        registry.registerAction(owner, "example:action", first);

        assertSame(first, registry.action("example:action").orElseThrow());
        assertTrue(registry.find("example:action").isEmpty());
        assertTrue(registry.condition("example:action").isEmpty());
        assertTrue(registry.action("example:action").orElseThrow().execute(null, "input"));
        assertThrows(IllegalStateException.class,
                () -> registry.registerAction(owner, "example:action", second));
        assertThrows(IllegalStateException.class,
                () -> registry.registerAction(otherOwner, "example:action", second));
        assertSame(first, registry.action("example:action").orElseThrow());
    }

    @Test
    void actionSharesIdentifierOwnershipAndCleanupWithProviderAndCondition() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        DialogueAction action = (context, input) -> true;

        registry.register(owner, "example:dialogue", provider("dialogue"));
        registry.registerAction(owner, "example:dialogue", action);

        assertSame(action, registry.action("example:dialogue").orElseThrow());
        assertThrows(IllegalStateException.class,
                () -> registry.registerAction(otherOwner, "example:dialogue", action));

        registry.unregisterAll(otherOwner);
        assertSame(action, registry.action("example:dialogue").orElseThrow());

        registry.unregisterAll(owner);
        assertTrue(registry.action("example:dialogue").isEmpty());
        assertTrue(registry.find("example:dialogue").isEmpty());
    }

    @Test
    void ownershipUsesObjectIdentity() {
        DialogueRegistry registry = new DialogueRegistry();
        String owner = new String("shared-owner");
        String equalOwner = new String("shared-owner");
        assertNotSame(owner, equalOwner);
        assertEquals(owner, equalOwner);

        registry.register(owner, "market:trade", provider("trade"));

        assertThrows(IllegalStateException.class,
                () -> registry.register(equalOwner, "market:trade", provider("other")));
        registry.unregisterAll(equalOwner);
        assertTrue(registry.find("market:trade").isPresent());

        registry.unregisterAll(owner);
        assertTrue(registry.find("market:trade").isEmpty());
    }

    @Test
    void ownerEqualsAndHashCodeAreNotInvoked() {
        DialogueRegistry registry = new DialogueRegistry();
        HostileOwner owner = new HostileOwner();
        HostileOwner other = new HostileOwner();
        UUID npcId = UUID.randomUUID();

        registry.register(owner, "market:trade", provider("trade"));
        registry.registerCondition(owner, "market:trade", context -> true);
        registry.registerAction(owner, "example:action", (context, input) -> true);
        registry.bind(owner, npcId, "market:trade");

        assertTrue(registry.find("market:trade").isPresent());
        assertTrue(registry.condition("market:trade").isPresent());
        assertTrue(registry.action("example:action").isPresent());
        assertEquals(Optional.of("market:trade"), registry.bound(npcId));

        registry.unregisterAll(owner);
        assertTrue(registry.find("market:trade").isEmpty());
        assertTrue(registry.action("example:action").isEmpty());
        assertTrue(registry.bound(npcId).isEmpty());
        registry.unregisterAll(other);
    }

    @Test
    void unregisterAllRemovesOnlyMatchingOwnerEntriesAndBindings() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        UUID npcId = UUID.randomUUID();
        UUID otherNpcId = UUID.randomUUID();

        registry.register(owner, "market:trade", provider("trade"));
        registry.registerCondition(owner, "market:trade", context -> true);
        registry.registerAction(owner, "market:trade", (context, input) -> true);
        registry.register(owner, "market:shop", provider("shop"));
        registry.bind(owner, npcId, "market:trade");

        DialogueProvider otherProvider = provider("other");
        Predicate<DialogueContext> otherCondition = context -> false;
        DialogueAction otherAction = (context, input) -> false;
        registry.register(otherOwner, "other:talk", otherProvider);
        registry.registerCondition(otherOwner, "other:talk", otherCondition);
        registry.registerAction(otherOwner, "other:talk", otherAction);
        registry.bind(otherOwner, otherNpcId, "other:talk");

        registry.unregisterAll(owner);

        assertTrue(registry.find("market:trade").isEmpty());
        assertTrue(registry.condition("market:trade").isEmpty());
        assertTrue(registry.action("market:trade").isEmpty());
        assertTrue(registry.find("market:shop").isEmpty());
        assertTrue(registry.bound(npcId).isEmpty());
        assertEquals(Optional.of("other:talk"), registry.bound(otherNpcId));
        assertSame(otherProvider, registry.find("other:talk").orElseThrow());
        assertSame(otherCondition, registry.condition("other:talk").orElseThrow());
        assertSame(otherAction, registry.action("other:talk").orElseThrow());

        registry.unregisterAll(owner);
        registry.unregisterAll(new Object());
        assertThrows(NullPointerException.class, () -> registry.unregisterAll(null));
        assertSame(otherProvider, registry.find("other:talk").orElseThrow());
    }

    @Test
    void clearRemovesAllEntriesConditionsAndBindings() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        UUID npcId = UUID.randomUUID();
        registry.register(owner, "market:trade", provider("trade"));
        registry.registerCondition(owner, "market:trade", context -> true);
        registry.registerAction(owner, "market:trade", (context, input) -> true);
        registry.bind(owner, npcId, "market:trade");

        registry.clear();

        assertTrue(registry.find("market:trade").isEmpty());
        assertTrue(registry.condition("market:trade").isEmpty());
        assertTrue(registry.action("market:trade").isEmpty());
        assertTrue(registry.bound(npcId).isEmpty());
    }

    @Test
    void bindRequiresIdOwnedBySameObjectAndValidArguments() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        UUID npcId = UUID.randomUUID();

        assertThrows(NullPointerException.class, () -> registry.bind(null, npcId, "market:trade"));
        assertThrows(NullPointerException.class, () -> registry.bind(owner, null, "market:trade"));
        assertThrows(NullPointerException.class, () -> registry.bind(owner, npcId, null));
        assertThrows(IllegalStateException.class, () -> registry.bind(owner, npcId, "market:trade"));

        registry.register(owner, "market:trade", provider("trade"));
        assertThrows(IllegalStateException.class,
                () -> registry.bind(otherOwner, npcId, "market:trade"));
        assertTrue(registry.bound(npcId).isEmpty());

        registry.bind(owner, npcId, "market:trade");
        assertEquals(Optional.of("market:trade"), registry.bound(npcId));
    }

    @Test
    void ownerCanRebindNpcButAnotherOwnerCannotTakeItOver() {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        Object otherOwner = new Object();
        UUID npcId = UUID.randomUUID();
        registry.register(owner, "market:trade", provider("trade"));
        registry.register(owner, "market:shop", provider("shop"));
        registry.register(otherOwner, "other:talk", provider("other"));

        registry.bind(owner, npcId, "market:trade");
        registry.bind(owner, npcId, "market:shop");
        assertEquals(Optional.of("market:shop"), registry.bound(npcId));

        assertThrows(IllegalStateException.class,
                () -> registry.bind(otherOwner, npcId, "other:talk"));
        assertEquals(Optional.of("market:shop"), registry.bound(npcId));

        registry.unregisterAll(owner);
        assertTrue(registry.bound(npcId).isEmpty());
        registry.bind(otherOwner, npcId, "other:talk");
        assertEquals(Optional.of("other:talk"), registry.bound(npcId));
    }

    @Test
    void boundReturnsEmptyForNullAndUnknownNpcIds() {
        DialogueRegistry registry = new DialogueRegistry();

        assertTrue(registry.bound(null).isEmpty());
        assertTrue(registry.bound(UUID.randomUUID()).isEmpty());
    }

    @Test
    void concurrentRegistrationsOfDistinctIdsAreAllVisible() throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        int threads = 8;
        int perThread = 25;
        List<Future<?>> futures = new ArrayList<>();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        try {
            for (int thread = 0; thread < threads; thread++) {
                int group = thread;
                futures.add(executor.submit(() -> {
                    start.await();
                    Object owner = new Object();
                    for (int index = 0; index < perThread; index++) {
                        String id = "group" + group + ":dialogue-" + index;
                        registry.register(owner, id, provider(id));
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
        }

        for (int thread = 0; thread < threads; thread++) {
            for (int index = 0; index < perThread; index++) {
                String id = "group" + thread + ":dialogue-" + index;
                assertTrue(registry.find(id).isPresent(), id);
            }
        }
    }

    @Test
    void concurrentDuplicateRegistrationAllowsExactlyOneOwner() throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        Object firstOwner = new Object();
        Object secondOwner = new Object();
        DialogueProvider first = provider("first");
        DialogueProvider second = provider("second");
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> firstResult = executor.submit(
                    () -> raceRegister(registry, firstOwner, first, ready, start));
            Future<Boolean> secondResult = executor.submit(
                    () -> raceRegister(registry, secondOwner, second, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            boolean firstWon = firstResult.get(10, TimeUnit.SECONDS);
            boolean secondWon = secondResult.get(10, TimeUnit.SECONDS);
            assertTrue(firstWon ^ secondWon);
        } finally {
            executor.shutdownNow();
        }

        DialogueProvider registered = registry.find("market:trade").orElseThrow();
        assertTrue(registered == first || registered == second);
    }

    private static boolean raceRegister(DialogueRegistry registry, Object owner,
                                        DialogueProvider provider, CountDownLatch ready,
                                        CountDownLatch start) throws InterruptedException {
        ready.countDown();
        start.await();
        try {
            registry.register(owner, "market:trade", provider);
            return true;
        } catch (IllegalStateException expected) {
            return false;
        }
    }

    private static DialogueProvider provider(String marker) {
        return (context, key, input) -> DialoguePage.terminal(marker);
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
