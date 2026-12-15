package io.github.brov3r.citizens.dialogue;

import io.github.brov3r.citizens.api.DialogueAction;
import io.github.brov3r.citizens.api.DialogueContext;
import io.github.brov3r.citizens.api.DialogueOption;
import io.github.brov3r.citizens.api.DialoguePage;
import io.github.brov3r.citizens.api.DialogueProvider;
import io.github.brov3r.citizens.api.DialogueRegistry;
import io.github.brov3r.citizens.npc.Citizen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.configurate.ConfigurationNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Validates YAML dialogue trees and exposes them as registered dialogue providers.
 * <p>
 * Configuration entries reference Java availability conditions through
 * {@link DialogueRegistry#condition(String)} and actions through
 * {@link DialogueRegistry#action(String)}. Options can transition either to an internal node or to
 * another registered provider looked up dynamically by its namespaced identifier. All option and
 * input keys are opaque authenticated tokens, and no per-player state is stored by this class.
 */
final class ConfiguredDialogues {

    private static final Logger LOGGER = LoggerFactory.getLogger(ConfiguredDialogues.class);
    private static final String DEFAULT_PROVIDER_ID = "citizens:default";
    private static final String START_NODE_ID = "start";
    private static final int MAX_OPTIONS = 9;
    private static final int MAX_ALIASES = 32;
    private static final Pattern ID_PATTERN =
            Pattern.compile("[a-z0-9][a-z0-9._-]*:[a-z0-9][a-z0-9._-]*");
    private static final Pattern NODE_PATTERN =
            Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    private final DialogueRegistry registry;
    private final DialogueKeyTokens tokens = new DialogueKeyTokens();
    private final Map<String, Tree> trees;
    private final Map<UUID, String> bindingsById;
    private final Map<String, String> bindingsByName;

    /**
     * Parses and validates configured dialogue trees and bindings from the given configuration root.
     *
     * @param root configuration root containing a {@code dialogue} section or the dialogue section
     *             itself
     * @param registry shared dialogue registry used to validate conditions, actions and bindings
     * @throws NullPointerException if root or registry is null
     * @throws IllegalArgumentException if the configuration is structurally invalid or references
     *                                  an unknown condition, action or binding provider
     */
    ConfiguredDialogues(ConfigurationNode root, DialogueRegistry registry) {
        Objects.requireNonNull(root, "root");
        this.registry = Objects.requireNonNull(registry, "registry");
        ConfigurationNode dialogueNode = root.hasChild("dialogue") ? root.node("dialogue") : root;
        Map<String, Tree> parsedTrees = new LinkedHashMap<>();
        Map<UUID, String> byId = new HashMap<>();
        Map<String, String> byName = new HashMap<>();
        if (!isAbsent(dialogueNode)) {
            if (!dialogueNode.isMap()) {
                throw new IllegalArgumentException("Dialogue configuration must be a mapping");
            }
            parsedTrees.putAll(parseTrees(dialogueNode));
            parseBindings(dialogueNode, parsedTrees, byId, byName);
        }
        this.trees = Collections.unmodifiableMap(parsedTrees);
        this.bindingsById = Collections.unmodifiableMap(byId);
        this.bindingsByName = Collections.unmodifiableMap(byName);
    }

    /**
     * Registers one configured dialogue provider per tree under the given owner.
     *
     * @param owner object that owns the registrations, compared by identity
     * @throws NullPointerException if owner is null
     * @throws IllegalStateException if a configured tree identifier already has a provider or is
     *                               owned by another object
     */
    void install(Object owner) {
        Objects.requireNonNull(owner, "owner");
        for (Tree tree : trees.values()) {
            if (registry.find(tree.id()).isPresent()) {
                throw new IllegalStateException(
                        "Dialogue provider already registered: " + tree.id());
            }
        }
        for (Tree tree : trees.values()) {
            DialogueProvider provider = (context, key, input) -> respond(tree, context, key, input);
            registry.register(owner, tree.id(), provider);
        }
    }

    /**
     * Resolves the configured dialogue provider identifier for the given citizen.
     * <p>
     * A UUID binding takes precedence over a case-insensitive display name binding. When neither
     * matches, {@code citizens:default} is returned.
     *
     * @param npc citizen whose configured binding is resolved, may be null
     * @return configured provider identifier, or {@code citizens:default} when no binding matches
     */
    String providerId(Citizen npc) {
        return providerId(npc, () -> null);
    }

    /**
     * Resolves the effective dialogue provider identifier with a lazy fallback profile resolver.
     * <p>
     * A UUID binding takes precedence over a case-insensitive display name binding, including an
     * explicit {@code citizens:default} binding. The fallback supplier is invoked only when no
     * binding matches and the citizen is not null. When the fallback returns null,
     * {@code citizens:default} is returned.
     *
     * @param npc citizen whose configured binding is resolved, may be null
     * @param fallback lazy supplier of the profile provider identifier, may be null
     * @return resolved provider identifier, or {@code citizens:default} when no provider applies
     */
    String providerId(Citizen npc, Supplier<String> fallback) {
        if (npc == null) {
            return DEFAULT_PROVIDER_ID;
        }
        String byId = bindingsById.get(npc.id());
        if (byId != null) {
            return byId;
        }
        String byName = bindingsByName.get(npc.name().toLowerCase(Locale.ROOT));
        if (byName != null) {
            return byName;
        }
        String profile = fallback == null ? null : fallback.get();
        return profile == null ? DEFAULT_PROVIDER_ID : profile;
    }

    private DialoguePage respond(Tree tree, DialogueContext context, String key, String input) {
        String safeInput = input == null ? "" : input;
        if (key == null || key.isEmpty()) {
            return renderNode(tree, START_NODE_ID, context);
        }
        DialogueKeyTokens.Key decoded = tokens.decode(key);
        if (decoded instanceof DialogueKeyTokens.OptionKey optionKey) {
            return respondOption(tree, context, optionKey);
        }
        if (decoded instanceof DialogueKeyTokens.InputKey inputKey) {
            return respondInput(tree, context, inputKey, safeInput);
        }
        if (decoded instanceof DialogueKeyTokens.ExternalKey externalKey) {
            return respondExternal(context, externalKey, safeInput);
        }
        return null;
    }

    private DialoguePage respondOption(Tree tree, DialogueContext context,
                                       DialogueKeyTokens.OptionKey optionKey) {
        if (!tree.id().equals(optionKey.treeId())) {
            return null;
        }
        Node node = tree.nodes().get(optionKey.nodeId());
        if (node == null || node.options().isEmpty()) {
            return null;
        }
        int index = optionKey.optionIndex();
        if (index < 0 || index >= node.options().size()) {
            return null;
        }
        Option option = node.options().get(index);
        if (!optionConditionHolds(option.condition(), context)) {
            return null;
        }
        if (option.action() != null && !executeAction(option.action(), context, "")) {
            return null;
        }
        String next = option.next();
        if (next == null) {
            return renderNode(tree, node.id(), context);
        }
        if (ID_PATTERN.matcher(next).matches()) {
            return enterExternal(context, next);
        }
        return renderNode(tree, next, context);
    }

    private DialoguePage respondInput(Tree tree, DialogueContext context,
                                      DialogueKeyTokens.InputKey inputKey, String input) {
        if (!tree.id().equals(inputKey.treeId())) {
            return null;
        }
        Node node = tree.nodes().get(inputKey.nodeId());
        if (node == null || node.inputTarget() == null) {
            return null;
        }
        if (node.action() != null && !executeAction(node.action(), context, input)) {
            return null;
        }
        return renderNode(tree, node.inputTarget(), context);
    }

    private DialoguePage renderNode(Tree tree, String nodeId, DialogueContext context) {
        Node node = tree.nodes().get(nodeId);
        if (node == null) {
            return null;
        }
        if (node.terminal()) {
            return DialoguePage.terminal(node.text());
        }
        if (node.inputTarget() != null) {
            return new DialoguePage(node.text(), List.of(), tokens.inputKey(tree.id(), node.id()));
        }
        List<DialogueOption> options = new ArrayList<>();
        for (int index = 0; index < node.options().size(); index++) {
            Option option = node.options().get(index);
            if (!optionConditionHolds(option.condition(), context)) {
                continue;
            }
            String key = tokens.optionKey(tree.id(), node.id(), index);
            options.add(new DialogueOption(
                    option.label(), key, option.aliases(), option.exactOnly()));
        }
        return DialoguePage.withOptions(node.text(), options);
    }

    private DialoguePage enterExternal(DialogueContext context, String providerId) {
        DialogueProvider provider = registry.find(providerId).orElse(null);
        if (provider == null) {
            return null;
        }
        if (!providerConditionHolds(providerId, context)) {
            return null;
        }
        long identity = tokens.providerIdentity(provider);
        DialoguePage page = provider.respond(context, "", "");
        if (page == null) {
            return null;
        }
        return wrapExternal(page, providerId, identity);
    }

    private DialoguePage respondExternal(DialogueContext context,
                                         DialogueKeyTokens.ExternalKey externalKey,
                                         String input) {
        String providerId = externalKey.providerId();
        DialogueProvider provider = registry.find(providerId).orElse(null);
        if (provider == null) {
            return null;
        }
        if (tokens.providerIdentity(provider) != externalKey.providerIdentity()) {
            return null;
        }
        if (!providerConditionHolds(providerId, context)) {
            return null;
        }
        DialoguePage page = provider.respond(context, externalKey.originalKey(), input);
        if (page == null) {
            return null;
        }
        return wrapExternal(page, providerId, externalKey.providerIdentity());
    }

    private DialoguePage wrapExternal(DialoguePage page, String providerId, long identity) {
        if (!page.options().isEmpty()) {
            List<DialogueOption> wrapped = new ArrayList<>(page.options().size());
            for (DialogueOption option : page.options()) {
                String key = tokens.externalKey(providerId, identity, option.key());
                wrapped.add(new DialogueOption(option.label(), key, option.aliases(),
                        option.exactOnly()));
            }
            return DialoguePage.withOptions(page.text(), wrapped);
        }
        if (!page.input().isEmpty()) {
            String inputKey = tokens.externalKey(providerId, identity, page.input());
            return new DialoguePage(page.text(), List.of(), inputKey);
        }
        return DialoguePage.terminal(page.text());
    }

    private boolean optionConditionHolds(String conditionId, DialogueContext context) {
        if (conditionId == null) {
            return true;
        }
        Predicate<DialogueContext> condition = registry.condition(conditionId).orElse(null);
        if (condition == null) {
            LOGGER.warn("Dialogue condition is not registered: {}", conditionId);
            return false;
        }
        try {
            return condition.test(context);
        } catch (RuntimeException e) {
            LOGGER.error("Dialogue condition failed: {}", conditionId, e);
            return false;
        }
    }

    private boolean providerConditionHolds(String providerId, DialogueContext context) {
        Predicate<DialogueContext> condition = registry.condition(providerId).orElse(null);
        if (condition == null) {
            return true;
        }
        try {
            return condition.test(context);
        } catch (RuntimeException e) {
            LOGGER.error("Dialogue condition failed for provider {}", providerId, e);
            return false;
        }
    }

    private boolean executeAction(String actionId, DialogueContext context, String input) {
        DialogueAction action = registry.action(actionId).orElse(null);
        if (action == null) {
            LOGGER.warn("Dialogue action is not registered: {}", actionId);
            return false;
        }
        try {
            return action.execute(context, input);
        } catch (RuntimeException e) {
            LOGGER.error("Dialogue action failed: {}", actionId, e);
            return false;
        }
    }

    private Map<String, Tree> parseTrees(ConfigurationNode dialogueNode) {
        ConfigurationNode treesNode = dialogueNode.node("trees");
        if (isAbsent(treesNode)) {
            return new LinkedHashMap<>();
        }
        Map<String, ConfigurationNode> treeNodes = mapping(treesNode, "dialogue.trees");
        Map<String, Tree> parsed = new LinkedHashMap<>();
        for (Map.Entry<String, ConfigurationNode> entry : treeNodes.entrySet()) {
            String treeId = entry.getKey();
            if (!ID_PATTERN.matcher(treeId).matches()) {
                throw new IllegalArgumentException(
                        "Dialogue tree identifier must be namespaced and lower-case: " + treeId);
            }
            parsed.put(treeId, parseTree(treeId, entry.getValue()));
        }
        return parsed;
    }

    private Tree parseTree(String treeId, ConfigurationNode treeNode) {
        String treePath = "dialogue.trees." + treeId;
        Map<String, ConfigurationNode> nodeNodes = mapping(treeNode, treePath);
        if (!nodeNodes.containsKey(START_NODE_ID)) {
            throw new IllegalArgumentException(
                    "Dialogue tree '" + treeId + "' must define a 'start' node");
        }
        Map<String, Node> nodes = new LinkedHashMap<>();
        for (Map.Entry<String, ConfigurationNode> entry : nodeNodes.entrySet()) {
            String nodeId = entry.getKey();
            if (!NODE_PATTERN.matcher(nodeId).matches()) {
                throw new IllegalArgumentException(
                        "Invalid dialogue node identifier in '" + treeId + "': " + nodeId);
            }
            nodes.put(nodeId, parseNode(treeId, nodeId, entry.getValue()));
        }
        for (Node node : nodes.values()) {
            if (node.inputTarget() != null && !nodes.containsKey(node.inputTarget())) {
                throw new IllegalArgumentException(
                        treePath + "." + node.id() + " references unknown input node: "
                                + node.inputTarget());
            }
            for (Option option : node.options()) {
                String next = option.next();
                if (next != null && !ID_PATTERN.matcher(next).matches()
                        && !nodes.containsKey(next)) {
                    throw new IllegalArgumentException(
                            treePath + "." + node.id() + " references unknown next node: " + next);
                }
            }
        }
        return new Tree(treeId, Collections.unmodifiableMap(nodes));
    }

    private Node parseNode(String treeId, String nodeId, ConfigurationNode node) {
        String path = "dialogue.trees." + treeId + "." + nodeId;
        Map<String, ConfigurationNode> fields = mapping(node, path);
        String text = requireString(fields.get("text"), path + ".text");
        boolean hasOptions = fields.containsKey("options");
        boolean hasInput = fields.containsKey("input");
        boolean hasTerminal = fields.containsKey("terminal");
        int kinds = (hasOptions ? 1 : 0) + (hasInput ? 1 : 0) + (hasTerminal ? 1 : 0);
        if (kinds != 1) {
            throw new IllegalArgumentException(
                    path + " must define exactly one of options, input or terminal");
        }
        if (hasOptions) {
            rejectUnknown(fields, Set.of("text", "options"), path);
            List<Option> options = parseOptions(fields.get("options"), path);
            return new Node(nodeId, text, options, null, false, null);
        }
        if (hasInput) {
            rejectUnknown(fields, Set.of("text", "input", "action"), path);
            String target = requireString(fields.get("input"), path + ".input");
            if (!NODE_PATTERN.matcher(target).matches()) {
                throw new IllegalArgumentException(
                        path + ".input must be an internal dialogue node identifier: " + target);
            }
            String action = optionalAction(fields, path);
            return new Node(nodeId, text, List.of(), target, false, action);
        }
        rejectUnknown(fields, Set.of("text", "terminal"), path);
        boolean terminal = requireBoolean(fields.get("terminal"), path + ".terminal");
        if (!terminal) {
            throw new IllegalArgumentException(path + ".terminal must be true");
        }
        return new Node(nodeId, text, List.of(), null, true, null);
    }

    private List<Option> parseOptions(ConfigurationNode optionsNode, String nodePath) {
        String path = nodePath + ".options";
        if (optionsNode == null || !optionsNode.isList()) {
            throw new IllegalArgumentException(path + " must be a list");
        }
        List<? extends ConfigurationNode> entries = optionsNode.childrenList();
        if (entries.isEmpty()) {
            throw new IllegalArgumentException(path + " must contain at least one option");
        }
        if (entries.size() > MAX_OPTIONS) {
            throw new IllegalArgumentException(
                    path + " must contain at most " + MAX_OPTIONS + " options: " + entries.size());
        }
        List<Option> options = new ArrayList<>(entries.size());
        for (int index = 0; index < entries.size(); index++) {
            String optionPath = path + "[" + index + "]";
            Map<String, ConfigurationNode> fields = mapping(entries.get(index), optionPath);
            rejectUnknown(fields, Set.of("label", "aliases", "exactOnly", "next", "condition",
                    "action"), optionPath);
            String label = requireString(fields.get("label"), optionPath + ".label");
            List<String> aliases = parseAliases(fields.get("aliases"), optionPath);
            boolean exactOnly = false;
            if (fields.containsKey("exactOnly")) {
                exactOnly = requireBoolean(fields.get("exactOnly"), optionPath + ".exactOnly");
            }
            String next = optionalString(fields, "next", optionPath);
            if (next != null && !ID_PATTERN.matcher(next).matches()
                    && !NODE_PATTERN.matcher(next).matches()) {
                throw new IllegalArgumentException(
                        optionPath + ".next must be a node identifier or namespaced provider id: "
                                + next);
            }
            String condition = optionalCondition(fields, optionPath);
            String action = optionalAction(fields, optionPath);
            if (next == null && action == null) {
                throw new IllegalArgumentException(
                        optionPath + " must define next, action or both");
            }
            options.add(new Option(label, aliases, exactOnly, next, condition, action));
        }
        return List.copyOf(options);
    }

    private List<String> parseAliases(ConfigurationNode aliasesNode, String optionPath) {
        if (aliasesNode == null) {
            return List.of();
        }
        String path = optionPath + ".aliases";
        if (!aliasesNode.isList()) {
            throw new IllegalArgumentException(path + " must be a list");
        }
        List<? extends ConfigurationNode> entries = aliasesNode.childrenList();
        if (entries.size() > MAX_ALIASES) {
            throw new IllegalArgumentException(
                    path + " must contain at most " + MAX_ALIASES + " aliases: " + entries.size());
        }
        List<String> aliases = new ArrayList<>(entries.size());
        for (int index = 0; index < entries.size(); index++) {
            aliases.add(requireString(entries.get(index), path + "[" + index + "]"));
        }
        return List.copyOf(aliases);
    }

    private String optionalCondition(Map<String, ConfigurationNode> fields, String path) {
        String condition = optionalString(fields, "condition", path);
        if (condition == null) {
            return null;
        }
        if (!ID_PATTERN.matcher(condition).matches()) {
            throw new IllegalArgumentException(
                    path + ".condition must be a namespaced lower-case identifier: " + condition);
        }
        if (registry.condition(condition).isEmpty()) {
            throw new IllegalArgumentException(
                    path + ".condition references unknown dialogue condition: " + condition);
        }
        return condition;
    }

    private String optionalAction(Map<String, ConfigurationNode> fields, String path) {
        String action = optionalString(fields, "action", path);
        if (action == null) {
            return null;
        }
        if (!ID_PATTERN.matcher(action).matches()) {
            throw new IllegalArgumentException(
                    path + ".action must be a namespaced lower-case identifier: " + action);
        }
        if (registry.action(action).isEmpty()) {
            throw new IllegalArgumentException(
                    path + ".action references unknown dialogue action: " + action);
        }
        return action;
    }

    private void parseBindings(ConfigurationNode dialogueNode, Map<String, Tree> parsedTrees,
                               Map<UUID, String> byId, Map<String, String> byName) {
        ConfigurationNode bindingsNode = dialogueNode.node("bindings");
        if (bindingsNode.virtual() || bindingsNode.isNull()) {
            return;
        }
        Map<String, ConfigurationNode> entries = mapping(bindingsNode, "dialogue.bindings");
        for (Map.Entry<String, ConfigurationNode> entry : entries.entrySet()) {
            String key = entry.getKey();
            if (key.isBlank()) {
                throw new IllegalArgumentException("Dialogue binding key must not be blank");
            }
            String target = requireString(entry.getValue(), "dialogue.bindings." + key);
            if (!ID_PATTERN.matcher(target).matches()) {
                throw new IllegalArgumentException(
                        "Dialogue binding target must be namespaced and lower-case: " + target);
            }
            if (!parsedTrees.containsKey(target) && registry.find(target).isEmpty()) {
                throw new IllegalArgumentException(
                        "Dialogue binding references unknown provider: " + target);
            }
            UUID uuid = parseUuid(key);
            if (uuid != null) {
                if (byId.putIfAbsent(uuid, target) != null) {
                    throw new IllegalArgumentException(
                            "Duplicate dialogue binding for UUID: " + uuid);
                }
                continue;
            }
            if (!Citizen.validName(key)) {
                throw new IllegalArgumentException(
                        "Dialogue binding key must be a citizen name or UUID: " + key);
            }
            String normalized = key.toLowerCase(Locale.ROOT);
            if (byName.putIfAbsent(normalized, target) != null) {
                throw new IllegalArgumentException(
                        "Duplicate dialogue binding for citizen name: " + key);
            }
        }
    }

    private static UUID parseUuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isAbsent(ConfigurationNode node) {
        return node == null || node.virtual() || node.isNull() || node.empty()
                || (node.raw() == null && !node.isMap() && !node.isList());
    }

    private static Map<String, ConfigurationNode> mapping(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || !node.isMap()) {
            throw new IllegalArgumentException(path + " must be a mapping");
        }
        Map<String, ConfigurationNode> result = new LinkedHashMap<>();
        for (Map.Entry<Object, ? extends ConfigurationNode> entry
                : node.childrenMap().entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException(path + " keys must be strings");
            }
            result.put(key, entry.getValue());
        }
        return result;
    }

    private static void rejectUnknown(Map<String, ConfigurationNode> fields, Set<String> allowed,
                                      String path) {
        for (String key : fields.keySet()) {
            if (!allowed.contains(key)) {
                throw new IllegalArgumentException(
                        "Unknown field '" + key + "' at " + path);
            }
        }
    }

    private static String optionalString(Map<String, ConfigurationNode> fields, String key,
                                         String path) {
        if (!fields.containsKey(key)) {
            return null;
        }
        return requireString(fields.get(key), path + "." + key);
    }

    private static String requireString(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || node.isMap() || node.isList()) {
            throw new IllegalArgumentException(path + " must be a non-blank string");
        }
        Object raw = node.raw();
        if (!(raw instanceof String value) || value.isBlank()) {
            throw new IllegalArgumentException(path + " must be a non-blank string");
        }
        return value;
    }

    private static boolean requireBoolean(ConfigurationNode node, String path) {
        if (node == null || node.virtual() || node.isMap() || node.isList()) {
            throw new IllegalArgumentException(path + " must be a boolean");
        }
        Object raw = node.raw();
        if (!(raw instanceof Boolean value)) {
            throw new IllegalArgumentException(path + " must be a boolean");
        }
        return value;
    }

    private record Tree(String id, Map<String, Node> nodes) {
    }

    private record Node(String id, String text, List<Option> options, String inputTarget,
                        boolean terminal, String action) {
    }

    private record Option(String label, List<String> aliases, boolean exactOnly, String next,
                          String condition, String action) {
    }
}
