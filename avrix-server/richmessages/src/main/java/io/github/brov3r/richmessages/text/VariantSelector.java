package io.github.brov3r.richmessages.text;

import io.github.brov3r.richmessages.config.MessageTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Selects message variants without immediately repeating the previous choice.
 */
public final class VariantSelector {
    private final Map<String, Integer> lastRandomIndex = new HashMap<>();
    private final Map<String, Integer> sequentialIndex = new HashMap<>();
    private final Random random;

    /**
     * Creates a selector backed by the default random source.
     */
    public VariantSelector() {
        this(new Random());
    }

    /**
     * Creates a selector with an explicit random source.
     *
     * @param random random source used for random selection
     */
    public VariantSelector(Random random) {
        this.random = random;
    }

    /**
     * Picks a random variant, avoiding the previous variant when more than one exists.
     *
     * @param key      selection scope, for example {@code death.zombie}
     * @param messages available variants
     * @return selected variant, or {@code null} when the list is empty
     */
    public synchronized MessageTemplate pick(String key, List<MessageTemplate> messages) {
        if (messages == null || messages.isEmpty()) {
            return null;
        }
        if (messages.size() == 1) {
            return messages.getFirst();
        }

        int previous = lastRandomIndex.getOrDefault(key, -1);
        int index;
        do {
            index = random.nextInt(messages.size());
        }
        while (index == previous);
        lastRandomIndex.put(key, index);
        return messages.get(index);
    }

    /**
     * Returns the next variant in sequential order and wraps after the last entry.
     *
     * @param key      selection scope
     * @param messages available variants
     * @return selected variant, or {@code null} when the list is empty
     */
    public synchronized MessageTemplate next(String key, List<MessageTemplate> messages) {
        if (messages == null || messages.isEmpty()) {
            return null;
        }
        int index = Math.floorMod(sequentialIndex.getOrDefault(key, 0), messages.size());
        sequentialIndex.put(key, index + 1);
        return messages.get(index);
    }
}
