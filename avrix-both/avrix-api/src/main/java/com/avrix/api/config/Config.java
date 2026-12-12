package com.avrix.api.config;

import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.objectmapping.ObjectMapper;
import org.spongepowered.configurate.util.NamingSchemes;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Thread-safe YAML configuration container bound to a typed model or a raw node tree.
 *
 * @param <T> configuration model type (Record, POJO, or {@link CommentedConfigurationNode})
 */
public final class Config<T> {

    private final Path file;
    private final Class<T> type;
    private final String pluginId;
    private final String relativePath;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    private CommentedConfigurationNode rootNode;
    private CommentedConfigurationNode modelBaseline;
    private CommentedConfigurationNode treeBaseline;
    private T data;

    /**
     * Creates a configuration container for the given file and model type.
     *
     * @param file configuration file
     * @param type configuration model type
     * @throws NullPointerException if {@code file} or {@code type} is {@code null}
     */
    public Config(final Path file, final Class<T> type) {
        this(file, type, null, null);
    }

    Config(Path file, Class<T> type, String pluginId, String relativePath) {
        this.file = Objects.requireNonNull(file, "File path cannot be null");
        this.type = Objects.requireNonNull(type, "Target type cannot be null");
        this.pluginId = pluginId;
        this.relativePath = relativePath;
    }

    /**
     * Loads or reloads the configuration state from disk.
     * <p>
     * The previous in-memory state is replaced only after the new node and model
     * have been parsed successfully.
     *
     * @return this configuration instance
     * @throws IllegalStateException if called from inside an update of this configuration
     * @throws RuntimeException if parsing or mapping fails
     */
    public Config<T> load() {
        if (lock.isWriteLockedByCurrentThread()) {
            throw new IllegalStateException("Cannot reload a configuration from inside its own update");
        }
        boolean reloaded;
        lock.writeLock().lock();
        try {
            reloaded = rootNode != null;
            CommentedConfigurationNode loadedNode = ConfigYaml.read(file, loaderBuilder().build().createNode(),
                    !reloaded);
            T loadedData;
            CommentedConfigurationNode loadedModel = null;
            CommentedConfigurationNode loadedTree = null;
            if (isRawNodeType()) {
                loadedData = type.cast(loadedNode);
            } else {
                loadedData = loadedNode.get(type);
                if (loadedData == null) {
                    throw new IllegalStateException("Mapped data resulted in null for " + type.getSimpleName());
                }
                loadedModel = serializeModel(loadedNode, loadedData);
                loadedTree = loadedNode.copy();
            }
            this.rootNode = loadedNode;
            this.data = loadedData;
            this.modelBaseline = loadedModel;
            this.treeBaseline = loadedTree;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to load configuration file: " + file, ex);
        } finally {
            lock.writeLock().unlock();
        }
        if (reloaded && pluginId != null) {
            ConfigManager.publishReload(this, pluginId, relativePath);
        }
        return this;
    }

    /**
     * Returns the deserialized configuration data instance.
     *
     * @return active data model
     */
    public T get() {
        lock.readLock().lock();
        try {
            return requireData();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Replaces the active data model and updates the in-memory node state.
     *
     * @param data new data instance
     * @throws RuntimeException if the typed model cannot be serialized into the node tree
     */
    public void set(final T data) {
        lock.writeLock().lock();
        try {
            T replacement = Objects.requireNonNull(data, "Data cannot be null");
            apply(replacement, false);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Direct access to the underlying configuration node tree.
     * <p>
     * Direct edits are persisted by {@link #save()}. A typed model sees them after
     * a reload. Independent model and node edits are merged; competing value edits
     * are rejected. Coordinate direct node edits with calls that write or reload the
     * configuration, and reacquire the node after a reload.
     *
     * @return active root node
     */
    public CommentedConfigurationNode node() {
        lock.readLock().lock();
        try {
            return requireNode();
        } finally {
            lock.readLock().unlock();
        }
    }

    /**
     * Reloads configuration values directly from disk.
     */
    public void reload() {
        load();
    }

    /**
     * Atomically serializes and saves the active configuration state back to disk.
     *
     * @throws RuntimeException if serialization or I/O fails
     */
    public void save() {
        lock.writeLock().lock();
        try {
            apply(requireData(), true);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Mutates a mutable configuration model and immediately writes it to disk.
     * <p>
     * This method is intended for mutable POJOs and raw node trees. Immutable
     * record models should use {@link #updateAndGet(Function)}. Mutations the
     * action makes directly to the live instance cannot be rolled back.
     *
     * @param action modifier consumer
     */
    public void update(final Consumer<T> action) {
        Objects.requireNonNull(action, "Update action cannot be null");
        lock.writeLock().lock();
        try {
            action.accept(requireData());
            apply(requireData(), true);
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Replaces the configuration model with a value returned by the function and saves it.
     * <p>
     * Return a new model to leave the previous model intact if the write fails.
     * Changes the action makes to the supplied live instance cannot be rolled back.
     *
     * @param action transformation function
     * @return the new active model
     */
    public T updateAndGet(final Function<T, T> action) {
        Objects.requireNonNull(action, "Update function cannot be null");
        lock.writeLock().lock();
        try {
            T replacement = Objects.requireNonNull(action.apply(requireData()), "Updated data cannot be null");
            apply(replacement, true);
            return replacement;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Returns the physical destination path on disk.
     *
     * @return file path
     */
    public Path getFile() {
        return file;
    }

    /**
     * Returns the configured model type.
     *
     * @return model type
     */
    public Class<T> type() {
        return type;
    }

    private void apply(T replacement, boolean save) {
        try {
            if (isRawNodeType()) {
                CommentedConfigurationNode candidate = (CommentedConfigurationNode) replacement;
                if (save) {
                    writeAtomically(candidate, file);
                }
                rootNode = candidate;
            } else {
                applyTyped(replacement, save);
            }
            data = replacement;
        } catch (IOException ex) {
            throw new RuntimeException("Failed to " + (save ? "save" : "update") + " configuration: " + file, ex);
        }
    }

    private void applyTyped(T replacement, boolean save) throws IOException {
        CommentedConfigurationNode current = requireNode();
        CommentedConfigurationNode model = serializeModel(current, replacement);
        boolean modelChanged = !Objects.equals(model.raw(), modelBaseline.raw());
        CommentedConfigurationNode candidate = current;
        CommentedConfigurationNode nextBaseline = treeBaseline;
        if (modelChanged) {
            candidate = current.copy();
            nextBaseline = treeBaseline.copy();
            ConfigMerge.merge(modelBaseline, model, nextBaseline, candidate);
        }
        if (save) {
            writeAtomically(candidate, file);
        }
        if (modelChanged) {
            ConfigMerge.install(current, candidate);
            modelBaseline = model;
            treeBaseline = nextBaseline;
        }
    }

    private CommentedConfigurationNode serializeModel(CommentedConfigurationNode node, T model)
            throws ConfigurateException {
        return CommentedConfigurationNode.root(node.options()).set(type, model);
    }

    private boolean isRawNodeType() {
        return CommentedConfigurationNode.class.isAssignableFrom(type);
    }

    private T requireData() {
        return Objects.requireNonNull(data, "Configuration has not been loaded");
    }

    private CommentedConfigurationNode requireNode() {
        return Objects.requireNonNull(rootNode, "Configuration has not been loaded");
    }

    private static void writeAtomically(
            CommentedConfigurationNode node,
            Path target
    ) throws IOException {
        Path parent = target.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temporary = Files.createTempFile(parent, "avrix-config-", ".tmp");
        try {
            ConfigYaml.write(temporary, node);
            moveReplacing(temporary, target);
        } catch (IOException | RuntimeException ex) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static YamlConfigurationLoader.Builder loaderBuilder() {
        return YamlConfigurationLoader.builder()
                .defaultOptions(opts -> opts
                        .shouldCopyDefaults(true)
                        .serializers(builder -> builder.registerAnnotatedObjects(
                                ObjectMapper.factoryBuilder()
                                        .defaultNamingScheme(NamingSchemes.PASSTHROUGH)
                                        .build()
                        ))
                );
    }
}
