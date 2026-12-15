package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.npc.Citizen;

import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Resolves exact-name citizen addressing for the {@code /talk} command.
 * <p>
 * Only the complete trimmed argument is considered a citizen name, possibly using the configured
 * network name prefix. A visible citizen other than the active interlocutor is returned as
 * {@link Kind#OTHER}, the active interlocutor as {@link Kind#CURRENT}, and a known but invisible
 * citizen as {@link Kind#UNAVAILABLE}. Any other text remains available as an ordinary dialogue
 * answer.
 */
final class DialogueCommandTarget {

    /**
     * Classification of an exact command argument.
     */
    enum Kind {
        /**
         * The text is not an exact known citizen name and may be handled as an answer.
         */
        NONE,
        /**
         * The text names the current active dialogue citizen.
         */
        CURRENT,
        /**
         * The text names a different visible citizen.
         */
        OTHER,
        /**
         * The text names an existing citizen that is not visible nearby.
         */
        UNAVAILABLE
    }

    /**
     * Resolution of one exact-name command argument.
     *
     * @param kind classification of the argument
     * @param target resolved visible citizen for {@link Kind#OTHER} or {@link Kind#CURRENT}, or
     *               null for other kinds
     * @param name matched candidate name used for user feedback, empty for {@link Kind#NONE}
     */
    record Selection(Kind kind, Citizen target, String name) {
    }

    private static final Selection NONE = new Selection(Kind.NONE, null, "");

    /**
     * Prevents instantiation of this helper.
     *
     * @throws UnsupportedOperationException always
     */
    private DialogueCommandTarget() {
        throw new UnsupportedOperationException("DialogueCommandTarget is a utility class.");
    }

    /**
     * Resolves whether the complete trimmed argument is an exact citizen name.
     * <p>
     * Each candidate name is looked up once. Visible matches take precedence; when no candidate
     * is visible, the first existing citizen name is reported as unavailable. Names that resolve
     * to no citizen at all leave the argument available as an ordinary answer.
     *
     * @param trimmed stripped command argument text
     * @param prefix configured network name prefix, may be null or empty
     * @param current active dialogue citizen, used to recognize the current interlocutor
     * @param lookup finds a citizen by display name regardless of visibility, returning null if
     *               absent
     * @param visible checks whether a found citizen is currently visible nearby
     * @return resolution classification, never null
     */
    static Selection select(String trimmed, String prefix, Citizen current,
                            Function<String, Citizen> lookup, Predicate<Citizen> visible) {
        List<String> candidates = DialogueText.exactNameCandidates(trimmed, prefix);
        if (candidates.isEmpty()) {
            return NONE;
        }
        Citizen invisibleTarget = null;
        String invisibleName = "";
        for (String candidate : candidates) {
            Citizen citizen = lookup.apply(candidate);
            if (citizen == null) {
                continue;
            }
            if (visible.test(citizen)) {
                if (current != null && citizen.id().equals(current.id())) {
                    return new Selection(Kind.CURRENT, citizen, candidate);
                }
                return new Selection(Kind.OTHER, citizen, candidate);
            }
            if (invisibleTarget == null) {
                invisibleTarget = citizen;
                invisibleName = candidate;
            }
        }
        if (invisibleTarget != null) {
            return new Selection(Kind.UNAVAILABLE, null, invisibleName);
        }
        return NONE;
    }
}
