package com.avrix.api.config;

import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.yaml.internal.snakeyaml.DumperOptions;
import org.spongepowered.configurate.yaml.internal.snakeyaml.LoaderOptions;
import org.spongepowered.configurate.yaml.internal.snakeyaml.Yaml;
import org.spongepowered.configurate.yaml.internal.snakeyaml.comments.CommentLine;
import org.spongepowered.configurate.yaml.internal.snakeyaml.comments.CommentType;
import org.spongepowered.configurate.yaml.internal.snakeyaml.constructor.Constructor;
import org.spongepowered.configurate.yaml.internal.snakeyaml.error.YAMLException;
import org.spongepowered.configurate.yaml.internal.snakeyaml.nodes.MappingNode;
import org.spongepowered.configurate.yaml.internal.snakeyaml.nodes.Node;
import org.spongepowered.configurate.yaml.internal.snakeyaml.nodes.NodeTuple;
import org.spongepowered.configurate.yaml.internal.snakeyaml.nodes.SequenceNode;
import org.spongepowered.configurate.yaml.internal.snakeyaml.nodes.Tag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Preserves YAML comments using the parser bundled with Configurate, whose YAML loader discards node comments.
 */
final class ConfigYaml {
    private ConfigYaml() {
    }

    static CommentedConfigurationNode read(Path file, CommentedConfigurationNode root, boolean allowMissing)
            throws IOException {
        LoaderOptions options = new LoaderOptions().setAcceptTabs(true).setProcessComments(true);
        options.setCodePointLimit(Integer.MAX_VALUE);
        try (var reader = Files.newBufferedReader(file)) {
            Node document = new Yaml(options).compose(reader);
            if (document != null) {
                YamlValues values = new YamlValues(options);
                if (!Tag.COMMENT.equals(document.getTag())) {
                    root.raw(values.read(document));
                }
                readComments(root, document, null, values);
            }
        } catch (NoSuchFileException ex) {
            if (!allowMissing) {
                throw ex;
            }
        } catch (YAMLException ex) {
            throw new IOException("Cannot read YAML: " + file, ex);
        }
        return root;
    }

    static void write(Path file, CommentedConfigurationNode root) throws IOException {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setIndent(4);
        options.setProcessComments(true);
        Yaml yaml = new Yaml(options);
        try (var writer = Files.newBufferedWriter(file)) {
            String header = root.options().header();
            if (header != null && !header.isBlank() && !header.equals(root.comment())) {
                for (String line : header.split("\\R", -1)) {
                    writer.write(line.isEmpty() ? "#" : "# " + line);
                    writer.newLine();
                }
                writer.newLine();
            }
            Node document = yaml.represent(root.raw());
            writeComments(root, document, document, new YamlValues(new LoaderOptions()));
            yaml.serialize(document, writer);
        } catch (YAMLException ex) {
            throw new IOException("Cannot write YAML: " + file, ex);
        }
    }

    private static void readComments(
            CommentedConfigurationNode target, Node value, Node key, YamlValues values
    ) {
        List<String> comments = new ArrayList<>();
        if (key != null) {
            addComments(comments, key.getBlockComments());
            addComments(comments, key.getInLineComments());
        }
        addComments(comments, value.getBlockComments());
        addComments(comments, value.getInLineComments());
        if (target.isMap() && value instanceof MappingNode mapping) {
            if (target.parent() == null && !mapping.getValue().isEmpty()) {
                moveHeader(mapping.getValue().getFirst().getKeyNode(), comments);
            }
            var children = target.childrenMap();
            for (NodeTuple entry : mapping.getValue()) {
                Object decodedKey = values.read(entry.getKeyNode());
                CommentedConfigurationNode child = decodedKey == null ? null : children.get(decodedKey);
                if (child != null) {
                    readComments(child, entry.getValueNode(), entry.getKeyNode(), values);
                }
            }
        } else if (target.isList() && value instanceof SequenceNode sequence) {
            for (int i = 0; i < sequence.getValue().size(); i++) {
                readComments(target.node(i), sequence.getValue().get(i), null, values);
            }
        }
        addComments(comments, value.getEndComments());
        if (!comments.isEmpty()) {
            target.comment(String.join("\n", comments));
        }
    }

    private static void moveHeader(Node firstKey, List<String> header) {
        List<CommentLine> leading = firstKey.getBlockComments();
        if (leading == null || leading.isEmpty() || leading.getFirst().getStartMark().getLine() != 0) {
            return;
        }
        int end = 0;
        while (end < leading.size() && leading.get(end).getCommentType() != CommentType.BLANK_LINE) {
            end++;
        }
        addComments(header, leading.subList(0, end));
        firstKey.setBlockComments(leading.subList(end, leading.size()));
    }

    private static void addComments(List<String> target, List<CommentLine> comments) {
        if (comments != null) {
            for (CommentLine line : comments) {
                if (line.getCommentType() != CommentType.BLANK_LINE) {
                    String text = line.getValue();
                    target.add(text.startsWith(" ") ? text.substring(1) : text);
                }
            }
        }
    }

    private static void writeComments(
            CommentedConfigurationNode source, Node value, Node commentTarget, YamlValues values
    ) {
        String comment = source.comment();
        if (comment != null) {
            commentTarget.setBlockComments(Arrays.stream(comment.split("\\R", -1))
                    .map(line -> new CommentLine(null, null, line.isEmpty() ? "" : " " + line, CommentType.BLOCK))
                    .toList());
        }
        if (value instanceof MappingNode mapping && source.isMap()) {
            for (NodeTuple entry : mapping.getValue()) {
                Object decodedKey = values.read(entry.getKeyNode());
                if (decodedKey != null) {
                    writeComments(source.node(decodedKey), entry.getValueNode(), entry.getKeyNode(), values);
                }
            }
        } else if (value instanceof SequenceNode sequence && source.isList()) {
            for (int i = 0; i < sequence.getValue().size(); i++) {
                Node item = sequence.getValue().get(i);
                writeComments(source.node(i), item, item, values);
            }
        }
    }

    private static final class YamlValues extends Constructor {
        private YamlValues(LoaderOptions options) {
            super(options);
        }

        private Object read(Node node) {
            return constructDocument(node);
        }
    }
}
