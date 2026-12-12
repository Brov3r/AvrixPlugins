package com.avrix.api.config;

import org.spongepowered.configurate.CommentedConfigurationNode;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class ConfigMerge {
    private ConfigMerge() {
    }

    static void merge(
            CommentedConfigurationNode before, CommentedConfigurationNode after,
            CommentedConfigurationNode baseline, CommentedConfigurationNode live
    ) {
        Object proposed = after.raw();
        if (Objects.equals(before.raw(), proposed)) {
            return;
        }
        Object current = live.raw();
        Object previous = baseline.raw();
        if (Objects.equals(current, proposed)) {
            baseline.from(live);
        } else if (mapOrMissing(before) && mapOrMissing(after) && mapOrMissing(live)
                && (live.isMap() || !baseline.isMap())) {
            mergeMap(before, after, baseline, live);
        } else if (before.isList() && after.isList() && baseline.isList() && live.isList()) {
            mergeList(before, after, baseline, live);
        } else {
            if (!Objects.equals(current, previous) || hasExtraChildren(before, live)) {
                throw conflict(live);
            }
            String comment = live.comment();
            live.from(after);
            if (comment != null && !after.virtual()) {
                live.comment(comment);
            }
            baseline.from(live);
        }
    }

    static void install(CommentedConfigurationNode target, CommentedConfigurationNode candidate) {
        // Keep handles to retained nodes live when publishing the prepared tree.
        if (target.isMap() && candidate.isMap()) {
            var children = candidate.childrenMap();
            target.childrenMap().keySet().stream().filter(key -> !children.containsKey(key))
                    .forEach(target::removeChild);
            children.forEach((key, child) -> install(target.node(key), child));
        } else if (target.isList() && candidate.isList()
                && target.childrenList().size() == candidate.childrenList().size()) {
            List<CommentedConfigurationNode> retained = target.childrenList();
            List<CommentedConfigurationNode> replacement = candidate.childrenList();
            for (int i = 0; i < retained.size(); i++) {
                install(retained.get(i), replacement.get(i));
            }
        } else if (!sameValue(target, candidate)) {
            target.from(candidate);
        }
        target.comment(candidate.comment());
    }

    private static boolean mapOrMissing(CommentedConfigurationNode node) {
        return node.isMap() || node.virtual();
    }

    private static void mergeMap(
            CommentedConfigurationNode before, CommentedConfigurationNode after,
            CommentedConfigurationNode baseline, CommentedConfigurationNode live
    ) {
        Set<Object> keys = new LinkedHashSet<>(before.childrenMap().keySet());
        keys.addAll(after.childrenMap().keySet());
        for (Object key : keys) {
            merge(before.node(key), after.node(key), baseline.node(key), live.node(key));
        }
        finishMap(after, baseline);
        finishMap(after, live);
    }

    private static void finishMap(CommentedConfigurationNode model, CommentedConfigurationNode node) {
        if (model.virtual() && node.isMap() && node.childrenMap().isEmpty()) {
            node.raw(null);
        } else if (model.isMap() && !node.isMap()) {
            node.raw(Map.of());
        }
        if (node.isMap() && node.comment() == null && model.comment() != null) {
            node.comment(model.comment());
        }
    }

    private static void mergeList(
            CommentedConfigurationNode before, CommentedConfigurationNode after,
            CommentedConfigurationNode baseline, CommentedConfigurationNode live
    ) {
        List<CommentedConfigurationNode> oldItems = before.childrenList();
        List<CommentedConfigurationNode> newItems = after.childrenList();
        List<CommentedConfigurationNode> baselineItems = baseline.childrenList();
        List<CommentedConfigurationNode> liveItems = live.childrenList();
        if (baselineItems.size() != oldItems.size() || liveItems.size() != oldItems.size()) {
            throw conflict(live);
        }
        if (oldItems.size() == newItems.size()) {
            for (int i = 0; i < oldItems.size(); i++) {
                merge(oldItems.get(i), newItems.get(i), baselineItems.get(i), liveItems.get(i));
            }
            return;
        }

        // Retained ends can keep their comments and unknown fields even when their indices shift.
        int prefix = 0;
        int commonSize = Math.min(oldItems.size(), newItems.size());
        while (prefix < commonSize && sameValue(oldItems.get(prefix), newItems.get(prefix))) {
            prefix++;
        }
        int oldEnd = oldItems.size();
        int newEnd = newItems.size();
        while (oldEnd > prefix && newEnd > prefix
                && sameValue(oldItems.get(oldEnd - 1), newItems.get(newEnd - 1))) {
            oldEnd--;
            newEnd--;
        }
        for (int i = prefix; i < oldEnd; i++) {
            CommentedConfigurationNode item = liveItems.get(i);
            if (!sameValue(item, baselineItems.get(i)) || item.comment() != null
                    || hasExtraChildren(oldItems.get(i), item)) {
                throw conflict(item);
            }
        }
        spliceList(baseline, baselineItems, newItems, prefix, oldEnd, newEnd);
        spliceList(live, liveItems, newItems, prefix, oldEnd, newEnd);
    }

    private static void spliceList(
            CommentedConfigurationNode target, List<CommentedConfigurationNode> existing,
            List<CommentedConfigurationNode> replacement, int prefix, int oldEnd, int newEnd
    ) {
        CommentedConfigurationNode result = CommentedConfigurationNode.root(target.options()).raw(List.of());
        append(result, existing.subList(0, prefix));
        append(result, replacement.subList(prefix, newEnd));
        append(result, existing.subList(oldEnd, existing.size()));
        target.from(result.comment(target.comment()));
    }

    private static void append(CommentedConfigurationNode target, List<CommentedConfigurationNode> items) {
        for (CommentedConfigurationNode item : items) {
            target.appendListNode().from(item);
        }
    }

    private static boolean hasExtraChildren(CommentedConfigurationNode model, CommentedConfigurationNode node) {
        for (var entry : node.childrenMap().entrySet()) {
            if (hasExtraData(model.node(entry.getKey()), entry.getValue())) {
                return true;
            }
        }
        for (int i = 0; i < node.childrenList().size(); i++) {
            if (hasExtraData(model.node(i), node.childrenList().get(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasExtraData(CommentedConfigurationNode model, CommentedConfigurationNode node) {
        return model.virtual() || node.comment() != null || hasExtraChildren(model, node);
    }

    private static boolean sameValue(CommentedConfigurationNode first, CommentedConfigurationNode second) {
        return Objects.equals(first.raw(), second.raw());
    }

    private static IllegalStateException conflict(CommentedConfigurationNode node) {
        return new IllegalStateException("Conflicting configuration edits at YAML path " + node.path()
                + "; reconcile the model and the live node before saving");
    }
}
