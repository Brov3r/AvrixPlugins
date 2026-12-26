package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.Main;
import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DialogueServiceTest {

    @Test
    void normalSpeechRemainsLocalWhileTheSelectedAnswerIsQueuedOnce() {
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(() -> 100L);
        Object speaker = new Object();
        DialoguePage page = DialoguePage.withOptions("Choose", List.of(
                new DialogueOption("Купить", "buy", List.of("покупаю"), false),
                new DialogueOption("Продать", "sell")));
        var session = sessions.start(new Object(), speaker, UUID.randomUUID(), page);
        assertFalse(DialogueService.routeLocalReply(sessions, session, "Покупаю!", "Bob"));
        assertFalse(DialogueService.routeLocalReply(sessions, session, "Bob, купить", "Bob"));
        assertEquals(1, sessions.pendingCount());
        var answer = sessions.pollPending(1).getFirst();
        assertEquals(speaker, answer.key().player());
        assertEquals(DialogueSessions.ActionKind.CHOICE, answer.kind());
        assertEquals(1, answer.choice());
        assertFalse(DialogueService.routeLocalReply(sessions, session, "2", "Bob"));
        assertEquals(2, sessions.pollPending(1).getFirst().choice());
        assertFalse(DialogueService.routeLocalReply(sessions, session, "Bob, 9", "Bob"));
        assertFalse(DialogueService.routeLocalReply(sessions, session, "Привет всем", "Bob"));
        assertEquals(0, sessions.pendingCount());
    }

    @Test
    void hashRepliesStayPrivateIncludingNamedCommandsAndFreeFormInput() {
        assertTrue(Main.chat(null, null, " #1"));
        assertTrue(Main.chat(null, null, "#> secret"));
        assertFalse(Main.chat(null, null, "1"));
        DialogueSessions<Object, Object> sessions = new DialogueSessions<>(() -> 100L);
        DialoguePage page = DialoguePage.withOptions("Choose", List.of(new DialogueOption("Trade", "shop")));
        var session = sessions.start(new Object(), new Object(), UUID.randomUUID(), page);
        assertTrue(DialogueService.routeLocalReply(sessions, session, "Bob, #1", "Bob"));
        assertEquals(1, sessions.pollPending(1).getFirst().choice());
        assertTrue(sessions.touch(session, new DialoguePage("Name", List.of(), "name")));
        assertTrue(DialogueService.routeLocalReply(sessions, session, "Bob, #> secret", "Bob"));
        assertEquals("secret", sessions.pollPending(1).getFirst().input());
        assertFalse(DialogueService.routeLocalReply(sessions, session, "0", "Bob"));
        assertEquals(DialogueSessions.ActionKind.CLOSE, sessions.pollPending(1).getFirst().kind());
    }

    @Test
    void emptyConfigurationUsesDocumentedDefaults() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        DialogueService.Settings settings = DialogueService.loadSettings(root);

        assertEquals(4, settings.range());
        assertEquals(60, settings.timeoutSeconds());
        assertEquals(60_000L, settings.timeoutMillis());
        assertEquals("This command must be run by an in-game player.",
                settings.message("playerOnly"));
        assertEquals("You are not in a dialogue.", settings.message("notTalking"));
        assertEquals("Dialogue ended.", settings.message("dialogueEnded"));
        assertEquals("Dialogue is unavailable right now.", settings.message("unavailable"));
        assertEquals("That choice is ambiguous. Please choose a number.",
                settings.message("ambiguous"));
        assertEquals("Dialogue is unavailable for split-screen connections.",
                settings.message("splitScreen"));
        assertEquals("Usage: /talk <citizen name> | <number> | <phrase> | <text> | cancel",
                settings.message("usage"));
        assertEquals("No visible citizen named 'Bob' nearby.",
                settings.format("noVisibleCitizen", "Bob"));
        assertEquals("Choice must be between 1 and 3.", settings.format("choiceRange", 3));
        assertEquals("No matching option.", settings.message("noMatchingOption"));
        assertEquals("Please enter a reply.", settings.message("enterReply"));

        for (String key : List.of("playerOnly", "notTalking", "dialogueEnded", "unavailable",
                "ambiguous", "splitScreen", "usage", "noVisibleCitizen", "choiceRange",
                "noMatchingOption", "enterReply", "optionFormat", "inputHint")) {
            assertFalse(settings.message(key).isBlank(), key);
        }

        DialoguePage options = DialoguePage.withOptions("Choose", List.of(
                new DialogueOption("First", "first")));
        assertEquals("Choose\nReply options:\n1. First", settings.formatPage(options));
        assertEquals("Reply options:\n1. First", settings.formatDetails(options));
        DialoguePage input = new DialoguePage("Type", List.of(), "action");
        assertTrue(settings.formatPage(input).contains("#>"));
        assertTrue(settings.formatDetails(input).contains("#>"));
    }

    @Test
    void configuredRangeTimeoutAndMessagesOverrideDefaults() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("dialogue", "range").raw(12);
        root.node("dialogue", "timeoutSeconds").raw(15);
        root.node("dialogue", "messages", "notTalking").raw("No active dialogue.");
        root.node("dialogue", "messages", "noVisibleCitizen").raw("Missing {0}!");
        root.node("dialogue", "messages", "optionsHeader").raw("Choose a reply:");
        root.node("dialogue", "messages", "optionFormat").raw("{0}) {1}");
        root.node("dialogue", "messages", "inputHint").raw("Write your reply.");

        DialogueService.Settings settings = DialogueService.loadSettings(root);

        assertEquals(12, settings.range());
        assertEquals(15, settings.timeoutSeconds());
        assertEquals(15_000L, settings.timeoutMillis());
        assertEquals("No active dialogue.", settings.message("notTalking"));
        assertEquals("Missing Bob!", settings.format("noVisibleCitizen", "Bob"));
        assertEquals("Dialogue ended.", settings.message("dialogueEnded"));
        DialoguePage options = DialoguePage.withOptions("Choose", List.of(
                new DialogueOption("First", "first")));
        assertTrue(settings.formatPage(options).contains("1) First"));
        assertEquals("Choose a reply:\n1) First", settings.formatDetails(options));
        DialoguePage input = new DialoguePage("Type", List.of(), "action");
        assertTrue(settings.formatPage(input).contains("Write your reply."));
    }

    @Test
    void localizedHeadingAppearsOnceBeforeChoicesAndNeverBeforeInputOrTerminalText() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("dialogue", "messages", "optionsHeader").raw("Варианты ответа:");
        root.node("dialogue", "messages", "inputHint").raw("Enter a name.");
        DialogueService.Settings settings = DialogueService.loadSettings(root);
        DialoguePage options = DialoguePage.withOptions("Hello", List.of(
                new DialogueOption("Trade", "trade"), new DialogueOption("Leave", "leave")));
        String controls = "Варианты ответа:\n1. Trade\n2. Leave";
        assertEquals(controls, settings.formatDetails(options));
        assertEquals("Hello\n" + controls, settings.formatPage(options));
        assertEquals("Name?\nEnter a name.", settings.formatPage(
                new DialoguePage("Name?", List.of(), "name")));
        assertEquals("Goodbye", settings.formatPage(DialoguePage.terminal("Goodbye")));
    }

    @Test
    void outOfRangeAndNonNumericSettingsFallBackToDefaults() {
        CommentedConfigurationNode root = CommentedConfigurationNode.root();
        root.node("dialogue", "range").raw(0);
        root.node("dialogue", "timeoutSeconds").raw(4);
        DialogueService.Settings settings = DialogueService.loadSettings(root);
        assertEquals(4, settings.range());
        assertEquals(60, settings.timeoutSeconds());

        root.node("dialogue", "range").raw(21);
        root.node("dialogue", "timeoutSeconds").raw(3601);
        settings = DialogueService.loadSettings(root);
        assertEquals(4, settings.range());
        assertEquals(60, settings.timeoutSeconds());

        root.node("dialogue", "range").raw("8");
        root.node("dialogue", "timeoutSeconds").raw(6.5);
        settings = DialogueService.loadSettings(root);
        assertEquals(4, settings.range());
        assertEquals(60, settings.timeoutSeconds());

        root.node("dialogue", "range").raw(1);
        root.node("dialogue", "timeoutSeconds").raw(5);
        settings = DialogueService.loadSettings(root);
        assertEquals(1, settings.range());
        assertEquals(5, settings.timeoutSeconds());

        root.node("dialogue", "range").raw(20);
        root.node("dialogue", "timeoutSeconds").raw(3600);
        settings = DialogueService.loadSettings(root);
        assertEquals(20, settings.range());
        assertEquals(3600, settings.timeoutSeconds());
    }
}
