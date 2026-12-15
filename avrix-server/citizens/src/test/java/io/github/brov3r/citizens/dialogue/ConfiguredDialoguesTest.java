package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;
import io.github.brov3r.citizens.api.DialogueProvider;
import io.github.brov3r.citizens.api.DialogueRegistry;
import io.github.brov3r.citizens.npc.Citizen;
import org.junit.jupiter.api.Test;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfiguredDialoguesTest {

    private static final String RUNTIME_YAML = """
            dialogue:
              trees:
                citizens:default:
                  start:
                    text: "Start here"
                    options:
                      - label: "Continue"
                        aliases:
                          - go
                          - next
                        exactOnly: true
                        next: middle
                        condition: "test:open"
                        action: "test:select"
                      - label: "Finish"
                        next: done
                  middle:
                    text: "Type something"
                    input: reply
                    action: "test:input"
                  reply:
                    text: "Got it"
                    terminal: true
                  done:
                    text: "Bye"
                    terminal: true
            """;

    private static final String BINDINGS_YAML = """
            dialogue:
              bindings:
                "ALICE": "citizens:second"
                "00000000-0000-0000-0000-000000000009": "citizens:third"
              trees:
                citizens:default:
                  start:
                    text: "Default"
                    terminal: true
                citizens:second:
                  start:
                    text: "Second"
                    terminal: true
                citizens:third:
                  start:
                    text: "Third"
                    terminal: true
            """;

    private static final String PROFILE_BINDINGS_YAML = """
            dialogue:
              bindings:
                "ALICE": "citizens:second"
                "DEFAULTED": "citizens:default"
                "00000000-0000-0000-0000-000000000009": "citizens:third"
              trees:
                citizens:default:
                  start:
                    text: "Default"
                    terminal: true
                citizens:second:
                  start:
                    text: "Second"
                    terminal: true
                citizens:third:
                  start:
                    text: "Third"
                    terminal: true
            """;

    private static final String EXTERNAL_YAML = """
            dialogue:
              trees:
                citizens:default:
                  start:
                    text: "Local"
                    options:
                      - label: "Open external"
                        next: "ext:provider"
                      - label: "Leave"
                        next: bye
                  bye:
                    text: "Bye"
                    terminal: true
            """;

    @Test
    void classpathTemplateParsesInstallsAndDrivesOptionsInputAndTerminalPages() throws Exception {
        URL resource = ConfiguredDialoguesTest.class.getResource("/config.yml");
        assertNotNull(resource);
        ConfigurationNode root = YamlConfigurationLoader.builder().url(resource).build().load();

        assertEquals(4, root.node("dialogue", "range").getInt());
        assertEquals(60, root.node("dialogue", "timeoutSeconds").getInt());
        ConfigurationNode messages = root.node("dialogue", "messages");
        List<String> requiredMessages = List.of(
                "playerOnly", "notTalking", "dialogueEnded", "unavailable", "ambiguous",
                "splitScreen", "usage", "noVisibleCitizen", "choiceRange", "noMatchingOption",
                "enterReply", "optionFormat", "inputHint");
        assertEquals(13, requiredMessages.size());
        for (String key : requiredMessages) {
            ConfigurationNode messageNode = messages.node(key);
            Object raw = messageNode.raw();
            assertTrue(raw instanceof String, "Message must be a string: " + key);
            assertFalse(((String) raw).isBlank(), "Message must not be blank: " + key);
        }
        String optionFormat = messages.node("optionFormat").getString();
        assertNotNull(optionFormat);
        assertTrue(optionFormat.contains("{0}"));
        assertTrue(optionFormat.contains("{1}"));
        assertEquals("2. Chat", DialogueText.applyTemplate(optionFormat, 2, "Chat"));
        assertFalse(DialogueText.applyTemplate(optionFormat, 2, "Chat").contains("{0}"));
        assertFalse(DialogueText.applyTemplate(optionFormat, 2, "Chat").contains("{1}"));
        String noVisibleCitizen = messages.node("noVisibleCitizen").getString();
        assertNotNull(noVisibleCitizen);
        String formattedNoVisibleCitizen = DialogueText.applyTemplate(noVisibleCitizen, "Alice");
        assertTrue(formattedNoVisibleCitizen.contains("Alice"));
        assertFalse(formattedNoVisibleCitizen.contains("{0}"));
        assertNotEquals(noVisibleCitizen, formattedNoVisibleCitizen);

        DialogueRegistry registry = new DialogueRegistry();
        ConfiguredDialogues configured = new ConfiguredDialogues(root, registry);
        Object owner = new Object();
        configured.install(owner);

        assertEquals("citizens:default", configured.providerId(citizen("Any")));
        DialogueProvider provider = registry.find("citizens:default").orElseThrow();
        DialoguePage initial = provider.respond(null, "", "");
        assertFalse(initial.text().isBlank());
        assertTrue(initial.options().stream().anyMatch(option -> option.label().equals("Chat")));

        DialogueOption chat = optionByLabel(initial, "Chat");
        DialoguePage input = provider.respond(null, chat.key(), "");
        assertEquals("Something on your mind?", input.text());
        assertTrue(input.options().isEmpty());
        assertFalse(input.input().isEmpty());

        DialoguePage terminal = provider.respond(null, input.input(), "hello");
        assertTrue(terminal.options().isEmpty());
        assertTrue(terminal.input().isEmpty());
        assertFalse(terminal.text().isBlank());

        registry.unregisterAll(owner);
        assertTrue(registry.find("citizens:default").isEmpty());
        assertNotNull(new ConfiguredDialogues(root.node("dialogue"), new DialogueRegistry()));
    }

    @Test
    void providerIdPrefersUuidThenCaseInsensitiveNameThenDefault() throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        ConfiguredDialogues configured = new ConfiguredDialogues(yaml(BINDINGS_YAML), registry);
        UUID boundUuid = UUID.fromString("00000000-0000-0000-0000-000000000009");

        assertEquals("citizens:second", configured.providerId(citizen("alice")));
        assertEquals("citizens:third", configured.providerId(citizen(boundUuid, "Bob")));
        assertEquals("citizens:third", configured.providerId(citizen(boundUuid, "Alice")));
        assertEquals("citizens:default", configured.providerId(citizen("Bob")));
        assertEquals("citizens:default", configured.providerId(null));
    }

    @Test
    void providerIdUsesLazyProfileFallbackAfterBindingsAndNullFallsBackToDefault()
            throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        ConfiguredDialogues configured = new ConfiguredDialogues(yaml(PROFILE_BINDINGS_YAML),
                registry);
        UUID boundUuid = UUID.fromString("00000000-0000-0000-0000-000000000009");
        AtomicInteger fallbackCalls = new AtomicInteger();
        Supplier<String> fallback = () -> {
            fallbackCalls.incrementAndGet();
            return "citizens:profile";
        };

        assertEquals("citizens:second", configured.providerId(citizen("alice"), fallback));
        assertEquals("citizens:third", configured.providerId(citizen(boundUuid, "Bob"), fallback));
        assertEquals("citizens:default", configured.providerId(citizen("defaulted"), fallback));
        assertEquals(0, fallbackCalls.get());

        assertEquals("citizens:profile", configured.providerId(citizen("Bob"), fallback));
        assertEquals(1, fallbackCalls.get());
        assertEquals("citizens:default", configured.providerId(citizen("Bob"), () -> null));
        assertEquals("citizens:default", configured.providerId(citizen("Bob"), null));
        assertEquals("citizens:default", configured.providerId(null, fallback));
        assertEquals(1, fallbackCalls.get());
        assertEquals("citizens:default", configured.providerId(citizen("Bob")));
    }

    @Test
    void internalNodesPreserveOptionFlagsAndCheckConditionsAndActions() throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        Object extensionOwner = new Object();
        AtomicBoolean open = new AtomicBoolean(true);
        AtomicBoolean actionResult = new AtomicBoolean(true);
        List<String> actionInputs = new ArrayList<>();
        registry.registerCondition(extensionOwner, "test:open", context -> open.get());
        registry.registerAction(extensionOwner, "test:select", (context, input) -> {
            actionInputs.add("select:" + input);
            return actionResult.get();
        });
        registry.registerAction(extensionOwner, "test:input", (context, input) -> {
            actionInputs.add("input:" + input);
            return actionResult.get();
        });
        ConfiguredDialogues configured = new ConfiguredDialogues(yaml(RUNTIME_YAML), registry);
        configured.install(new Object());
        DialogueProvider provider = registry.find("citizens:default").orElseThrow();

        DialoguePage initial = provider.respond(null, "", "");
        assertEquals("Start here", initial.text());
        assertEquals(2, initial.options().size());
        DialogueOption continueOption = initial.options().get(0);
        assertEquals("Continue", continueOption.label());
        assertEquals(List.of("go", "next"), continueOption.aliases());
        assertTrue(continueOption.exactOnly());
        assertNotEquals("middle", continueOption.key());

        open.set(false);
        DialoguePage hidden = provider.respond(null, "", "");
        assertEquals(List.of("Finish"), hidden.options().stream()
                .map(DialogueOption::label).toList());
        assertNull(provider.respond(null, continueOption.key(), ""));
        assertTrue(actionInputs.isEmpty());

        open.set(true);
        DialogueOption visibleContinue = provider.respond(null, "", "").options().get(0);
        DialoguePage inputPage = provider.respond(null, visibleContinue.key(), "");
        assertEquals("Type something", inputPage.text());
        assertTrue(inputPage.options().isEmpty());
        assertFalse(inputPage.input().isEmpty());
        assertEquals(List.of("select:"), actionInputs);

        DialoguePage terminal = provider.respond(null, inputPage.input(), "hello there");
        assertEquals("Got it", terminal.text());
        assertTrue(terminal.options().isEmpty());
        assertTrue(terminal.input().isEmpty());
        assertEquals(List.of("select:", "input:hello there"), actionInputs);

        actionResult.set(false);
        DialogueOption failingOption = provider.respond(null, "", "").options().get(0);
        assertNull(provider.respond(null, failingOption.key(), ""));
        assertEquals(3, actionInputs.size());

        DialoguePage finishPage = provider.respond(null, "", "");
        DialogueOption finish = optionByLabel(finishPage, "Finish");
        DialoguePage bye = provider.respond(null, finish.key(), "");
        assertEquals("Bye", bye.text());
        assertTrue(bye.options().isEmpty());
        assertNull(provider.respond(null, "middle", ""));
        assertNull(provider.respond(null, "test:select", ""));
        assertNull(provider.respond(null, tamper(visibleContinue.key()), ""));
        assertEquals(3, actionInputs.size());
    }

    @Test
    void externalProviderTransitionsRewrapArbitraryAnswersAndInput() throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        Object externalOwner = new Object();
        List<String> calls = new ArrayList<>();
        DialogueProvider external = (context, key, input) -> {
            calls.add(key + "|" + input);
            if (key.isEmpty()) {
                return DialoguePage.withOptions("External start", List.of(
                        new DialogueOption("Deeper", "raw-deeper"),
                        new DialogueOption("Talk", "raw-talk")));
            }
            return switch (key) {
                case "raw-deeper" -> DialoguePage.withOptions("External second", List.of(
                        new DialogueOption("Finish", "raw-finish")));
                case "raw-finish" -> DialoguePage.terminal("External done");
                case "raw-talk" -> new DialoguePage("External input", List.of(), "raw-input");
                case "raw-input" -> DialoguePage.terminal("External got " + input);
                default -> DialoguePage.terminal("External fallback");
            };
        };
        registry.register(externalOwner, "ext:provider", external);
        ConfiguredDialogues configured = new ConfiguredDialogues(yaml(EXTERNAL_YAML), registry);
        configured.install(new Object());
        DialogueProvider provider = registry.find("citizens:default").orElseThrow();

        DialogueOption open = optionByLabel(provider.respond(null, "", ""), "Open external");
        DialoguePage externalPage = provider.respond(null, open.key(), "");
        assertNotNull(externalPage);
        assertEquals("External start", externalPage.text());
        assertEquals(List.of("|"), calls);
        DialogueOption deeper = optionByLabel(externalPage, "Deeper");
        assertNotEquals("raw-deeper", deeper.key());
        DialoguePage second = provider.respond(null, deeper.key(), "");
        assertEquals("External second", second.text());
        assertEquals(List.of("|", "raw-deeper|"), calls);
        DialogueOption finish = optionByLabel(second, "Finish");
        assertNotEquals("raw-finish", finish.key());
        DialoguePage done = provider.respond(null, finish.key(), "");
        assertEquals("External done", done.text());
        assertEquals(List.of("|", "raw-deeper|", "raw-finish|"), calls);

        DialogueOption openAgain = optionByLabel(provider.respond(null, "", ""), "Open external");
        DialoguePage externalAgain = provider.respond(null, openAgain.key(), "");
        DialogueOption talk = optionByLabel(externalAgain, "Talk");
        assertNotEquals("raw-talk", talk.key());
        DialoguePage inputPage = provider.respond(null, talk.key(), "");
        assertEquals("External input", inputPage.text());
        assertFalse(inputPage.input().isEmpty());
        assertNotEquals("raw-input", inputPage.input());
        DialoguePage answered = provider.respond(null, inputPage.input(), "hello");
        assertEquals("External got hello", answered.text());
        assertEquals("raw-input|hello", calls.get(calls.size() - 1));
    }

    @Test
    void externalProviderConditionIsCheckedOnTransitionAndEachAnswer() throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        Object externalOwner = new Object();
        AtomicBoolean available = new AtomicBoolean(true);
        AtomicInteger calls = new AtomicInteger();
        registry.register(externalOwner, "ext:provider", (context, key, input) -> {
            calls.incrementAndGet();
            return DialoguePage.withOptions("External", List.of(
                    new DialogueOption("Next", "raw-next")));
        });
        registry.registerCondition(externalOwner, "ext:provider", context -> available.get());
        ConfiguredDialogues configured = new ConfiguredDialogues(yaml(EXTERNAL_YAML), registry);
        configured.install(new Object());
        DialogueProvider provider = registry.find("citizens:default").orElseThrow();

        DialogueOption open = optionByLabel(provider.respond(null, "", ""), "Open external");
        DialoguePage externalPage = provider.respond(null, open.key(), "");
        assertNotNull(externalPage);
        assertEquals(1, calls.get());

        available.set(false);
        assertNull(provider.respond(null, externalPage.options().get(0).key(), ""));
        assertEquals(1, calls.get());
        DialogueOption openWhileBlocked = optionByLabel(provider.respond(null, "", ""),
                "Open external");
        assertNull(provider.respond(null, openWhileBlocked.key(), ""));
        assertEquals(1, calls.get());

        available.set(true);
        DialoguePage reopened = provider.respond(null, openWhileBlocked.key(), "");
        assertNotNull(reopened);
        assertEquals(2, calls.get());
    }

    @Test
    void replacedOrUnloadedExternalProviderIsNeverInvokedWithOldKeys() throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        Object oldOwner = new Object();
        List<String> oldCalls = new ArrayList<>();
        registry.register(oldOwner, "ext:provider", (context, key, input) -> {
            oldCalls.add(key);
            return DialoguePage.withOptions("Old", List.of(
                    new DialogueOption("Old option", "old-key")));
        });
        ConfiguredDialogues configured = new ConfiguredDialogues(yaml(EXTERNAL_YAML), registry);
        configured.install(new Object());
        DialogueProvider provider = registry.find("citizens:default").orElseThrow();

        DialogueOption open = optionByLabel(provider.respond(null, "", ""), "Open external");
        DialoguePage oldPage = provider.respond(null, open.key(), "");
        String oldAnswerKey = oldPage.options().get(0).key();
        assertEquals(List.of(""), oldCalls);

        registry.unregisterAll(oldOwner);
        assertNull(provider.respond(null, oldAnswerKey, ""));
        assertEquals(1, oldCalls.size());

        AtomicInteger newCalls = new AtomicInteger();
        Object newOwner = new Object();
        registry.register(newOwner, "ext:provider", (context, key, input) -> {
            newCalls.incrementAndGet();
            return DialoguePage.terminal("New provider");
        });
        assertNull(provider.respond(null, oldAnswerKey, ""));
        assertEquals(0, newCalls.get());
        assertEquals(1, oldCalls.size());

        DialogueOption freshOpen = optionByLabel(provider.respond(null, "", ""), "Open external");
        DialoguePage fresh = provider.respond(null, freshOpen.key(), "");
        assertEquals("New provider", fresh.text());
        assertEquals(1, newCalls.get());
    }

    @Test
    void unknownExternalProviderTransitionIsDeniedAtRuntime() throws Exception {
        String config = """
                dialogue:
                  trees:
                    citizens:default:
                      start:
                        text: "Local"
                        options:
                          - label: "Missing"
                            next: "ext:missing"
                """;
        DialogueRegistry registry = new DialogueRegistry();
        ConfiguredDialogues configured = new ConfiguredDialogues(yaml(config), registry);
        configured.install(new Object());
        DialogueProvider provider = registry.find("citizens:default").orElseThrow();

        DialogueOption missing = optionByLabel(provider.respond(null, "", ""), "Missing");
        assertNull(provider.respond(null, missing.key(), ""));
    }

    @Test
    void invalidTreesAndUnknownJavaReferencesAreRejected() throws Exception {
        DialogueRegistry registry = new DialogueRegistry();
        Object owner = new Object();
        registry.registerCondition(owner, "test:cond", context -> true);
        registry.registerAction(owner, "test:act", (context, input) -> true);

        List<String> invalid = List.of(
                """
                dialogue:
                  trees:
                    citizens:default:
                      other:
                        text: "Only"
                        terminal: true
                """,
                """
                dialogue:
                  trees:
                    citizens:default:
                      start:
                        text: "Start"
                        options:
                          - label: "Go"
                            next: missing
                """,
                """
                dialogue:
                  trees:
                    citizens:default:
                      start:
                        text: "Start"
                        options:
                          - label: "Go"
                            next: start
                            condition: "test:missing"
                """,
                """
                dialogue:
                  trees:
                    citizens:default:
                      start:
                        text: "Start"
                        options:
                          - label: "Go"
                            next: start
                            action: "test:missing"
                """,
                """
                dialogue:
                  trees:
                    citizens:default:
                      start:
                        text: "Start"
                        options:
                          - label: "Go"
                            next: start
                        input: reply
                """,
                """
                dialogue:
                  trees:
                    citizens:default:
                      start:
                        text: "Start"
                        terminal: true
                        extra: true
                """,
                """
                dialogue:
                  trees:
                    citizens:default:
                      start:
                        text: "Start"
                        options:
                          - label: "Go"
                """,
                """
                dialogue:
                  bindings:
                    Alice: "citizens:missing"
                  trees:
                    citizens:default:
                      start:
                        text: "Start"
                        terminal: true
                """);
        for (String yaml : invalid) {
            assertInvalid(yaml, registry);
        }
    }

    private static void assertInvalid(String yaml, DialogueRegistry registry) throws Exception {
        ConfigurationNode root = yaml(yaml);
        assertThrows(IllegalArgumentException.class,
                () -> new ConfiguredDialogues(root, registry), yaml);
    }

    private static ConfigurationNode yaml(String value) throws Exception {
        return YamlConfigurationLoader.builder().buildAndLoadString(value);
    }

    private static DialogueOption optionByLabel(DialoguePage page, String label) {
        return page.options().stream()
                .filter(option -> option.label().equals(label))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing option: " + label));
    }

    private static String tamper(String key) {
        char last = key.charAt(key.length() - 1);
        char replacement = last == 'A' ? 'B' : 'A';
        return key.substring(0, key.length() - 1) + replacement;
    }

    private static Citizen citizen(String name) {
        return citizen(UUID.randomUUID(), name);
    }

    private static Citizen citizen(UUID id, String name) {
        return new Citizen(id, name, false, List.of(), "", 0f, 0f, 0, 0f);
    }
}
