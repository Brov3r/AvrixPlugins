package io.github.brov3r.richmessages.text;

import io.github.brov3r.richmessages.config.MessageTemplate;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Selects message variants without immediately repeating the previous text.
 */
public final class VariantSelector {
    private final Map<String, IdentityHashMap<List<MessageTemplate>, String>> lastRandom = new HashMap<>();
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
     * Picks a random variant, avoiding the previous text when more than one distinct text exists.
     * <p>
     * The previous selection is remembered per resolved variant list, so changing an override
     * or a role-specific list does not accidentally suppress a valid choice.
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

        IdentityHashMap<List<MessageTemplate>, String> previousByList =
                lastRandom.computeIfAbsent(key, ignored -> new IdentityHashMap<>());
        String previousText = previousByList.get(messages);
        List<MessageTemplate> candidates = messages;
        if (previousText != null) {
            List<MessageTemplate> filtered = messages.stream()
                    .filter(message -> !message.text().equals(previousText))
                    .toList();
            if (!filtered.isEmpty()) {
                candidates = filtered;
            }
        }

        MessageTemplate selected = candidates.get(random.nextInt(candidates.size()));
        previousByList.put(messages, selected.text());
        return selected;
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
