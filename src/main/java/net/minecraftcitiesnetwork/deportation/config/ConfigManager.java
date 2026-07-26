package net.minecraftcitiesnetwork.deportation.config;

import net.minecraftcitiesnetwork.deportation.localisation.MessageContainer;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.serialize.SerializationException;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Loads {@code config.yml} and {@code language.yml} through Sponge Configurate and publishes
 * immutable snapshots of them.
 *
 * <p>Both files are loaded the same way, modelled on realty's {@code copyDefaultsYaml}: copy the jar
 * default out if the file is absent, load the operator's file, {@code mergeFrom} the jar defaults so
 * every key the jar has and the operator lacks is filled in, and save the result back. That means a
 * new option or message added in an upgrade shows up in the on-disk file without the operator having
 * to delete their config. Configurate's {@code path(...)} loader reads with UTF-8 and writes
 * atomically with UTF-8, so non-ASCII message text survives a round trip regardless of the platform
 * default charset and a crash mid-save cannot truncate the file.
 *
 * <h2>Comments and the YAML backend</h2>
 * <strong>configurate-yaml 4.2.0 cannot round-trip per-key comments.</strong> Its loader returns a
 * {@link CommentedConfigurationNode}, but the YAML backend discards comments on read and emits none
 * on write - verified against the jar, including for comments set programmatically. Only the file
 * <em>header</em> (the leading block) survives, via {@code ConfigurationOptions#header}.
 *
 * <p>This class is therefore built so that the operator's comments are only ever at risk when the
 * file genuinely has to change:
 * <ul>
 *   <li>A fresh install gets a byte-for-byte copy of the jar resource, comments and all. The
 *       immediately following merge is a no-op, so nothing is rewritten.</li>
 *   <li>A save happens only when the merge or a legacy migration actually altered the tree, compared
 *       before and after. A server whose config is already up to date never rewrites it, so comments
 *       survive indefinitely.</li>
 *   <li>When a save is unavoidable, the header is preserved - and inherited from the jar copy if the
 *       operator's file has none - so the file keeps its top-level documentation. A warning names the
 *       jar copy as the place to read the per-key comments back.</li>
 * </ul>
 * The shipped ymls are written with that in mind: anything an operator must not lose lives in the
 * header block.
 *
 * <p>{@link #load()} is safe to call repeatedly. Each call swaps two {@link AtomicReference}s and
 * rewrites the {@link MessageContainer} in place, so callers holding this {@code ConfigManager} pick
 * up the change on their next read with no locking and no torn state. Callers must therefore call
 * {@link #settings()} at the point of use rather than caching the record.
 */
public final class ConfigManager {

    private static final String CONFIG_FILE = "config.yml";
    private static final String LANGUAGE_FILE = "language.yml";

    /** The pre-2.0 database section name, kept readable so an upgrade does not lose credentials. */
    private static final String LEGACY_DATABASE_SECTION = "mysql";
    private static final String DATABASE_SECTION = "database";

    /** The pre-2.0 reminder section; {@code reminder.ticks} is now the flat {@code reminder-ticks}. */
    private static final String LEGACY_REMINDER_SECTION = "reminder";
    private static final String REMINDER_TICKS_KEY = "reminder-ticks";

    private final Path dataFolder;
    private final Logger logger;
    private final Function<String, InputStream> resources;
    private final AtomicReference<DeportationSettings> settings = new AtomicReference<>();
    private final AtomicReference<DatabaseSettings> databaseSettings = new AtomicReference<>();
    private final MessageContainer messages = new MessageContainer();

    public ConfigManager(@NotNull Plugin plugin) {
        this(plugin.getDataFolder().toPath(), plugin.getLogger(), plugin::getResource);
    }

    /**
     * Package-private seam for tests: the same code path with the three things it needs from
     * {@link Plugin} supplied directly, so the merge, the save-skip and the legacy migrations can be
     * exercised against a temporary directory without a running server.
     *
     * @param resources opens a bundled resource by file name, returning {@code null} if absent -
     *                  {@code Plugin#getResource}'s contract.
     */
    ConfigManager(@NotNull Path dataFolder, @NotNull Logger logger,
                  @NotNull Function<String, InputStream> resources) {
        this.dataFolder = dataFolder;
        this.logger = logger;
        this.resources = resources;
    }

    /**
     * Reads both files from disk and republishes every snapshot. Safe to call again as a reload.
     *
     * @throws IOException if a file cannot be created or written, or if the <em>bundled</em> resource
     *                     is not valid YAML. An operator file that does not parse is not fatal: it is
     *                     logged at {@link Level#SEVERE}, the bundled defaults are used for that load
     *                     and the file is left untouched.
     */
    public void load() throws IOException {
        LoadedFile config = loadMerged(CONFIG_FILE);
        applyLegacyMigrations(config);
        // Deserialize from a detached copy. Configurate's object mapper writes back into the node it
        // reads from - it strips `deport-join-location:` entirely once the custom serializer has
        // mapped a disabled section to null - and this tree is about to be written to the operator's
        // file. Reading a copy means only the merge and the migrations can ever change what is saved.
        CommentedConfigurationNode readable = config.root().copy();
        DeportationSettings newSettings = readSettings(readable);
        DatabaseSettings newDatabase = readDatabaseSettings(readable);
        saveIfChanged(config);

        LoadedFile language = loadMerged(LANGUAGE_FILE);
        saveIfChanged(language);

        // Publish only once every read has succeeded, so a broken language.yml cannot leave the
        // plugin running on half of a reload.
        this.settings.set(newSettings);
        this.databaseSettings.set(newDatabase);
        this.messages.load(language.root());
    }

    /** The current {@code config.yml} snapshot. */
    public @NotNull DeportationSettings settings() {
        DeportationSettings current = this.settings.get();
        if (current == null) {
            throw new IllegalStateException("ConfigManager#load has not been called yet");
        }
        return current;
    }

    /** The current {@code database} section snapshot. */
    public @NotNull DatabaseSettings databaseSettings() {
        DatabaseSettings current = this.databaseSettings.get();
        if (current == null) {
            throw new IllegalStateException("ConfigManager#load has not been called yet");
        }
        return current;
    }

    /**
     * The message container. Stable across reloads - it is rewritten in place, so holding a
     * reference to it is safe and is the intended usage.
     */
    public @NotNull MessageContainer messages() {
        return this.messages;
    }

    private @NotNull DeportationSettings readSettings(@NotNull ConfigurationNode root) {
        try {
            DeportationSettings loaded = root.get(DeportationSettings.class);
            return loaded == null ? DeportationSettings.defaults() : loaded;
        } catch (SerializationException ex) {
            this.logger.log(Level.SEVERE, "Could not read " + CONFIG_FILE
                    + "; running on built-in defaults for this load.", ex);
            return DeportationSettings.defaults();
        }
    }

    private @NotNull DatabaseSettings readDatabaseSettings(@NotNull ConfigurationNode root) {
        DatabaseSettings loaded;
        try {
            loaded = root.node(DATABASE_SECTION).get(DatabaseSettings.class);
        } catch (SerializationException ex) {
            this.logger.log(Level.SEVERE, "Could not read the " + DATABASE_SECTION + " section of "
                    + CONFIG_FILE + "; running on built-in defaults for this load.", ex);
            loaded = null;
        }
        DatabaseSettings result = loaded == null ? DatabaseSettings.defaults() : loaded;
        if (result.hasLegacyMySqlArguments()) {
            // Not rewritten: a hand-written `database.arguments` is the operator's deliberate
            // choice. But `useSSL=true` now resolves to sslMode=VERIFY_FULL, which needs a CA
            // truststore, so it must not fail silently.
            this.logger.warning(DATABASE_SECTION + ".arguments contains MySQL-driver option names ("
                    + result.arguments() + "). MariaDB Connector/J ignores characterEncoding and "
                    + "reads useSSL=true as sslMode=VERIFY_FULL, which requires a CA truststore. "
                    + "Use \"" + DatabaseSettings.DEFAULT_ARGUMENTS + "\" for the previous "
                    + "encrypted-but-unverified behaviour.");
        }
        return result;
    }

    /**
     * Moves pre-2.0 keys onto their current names, in memory, so the following read sees them.
     *
     * <p>Both migrations key off which top-level keys the <em>operator's</em> file had before the
     * merge, because after the merge every current key is present with its jar default. Testing
     * post-merge presence would make the fallback fire exactly once and then, on the next start,
     * quietly hand the plugin {@code localhost}/{@code root} instead of the operator's credentials.
     *
     * <p>The legacy section is removed once its values have been copied across. Leaving it in place
     * would be worse than it sounds: the file is being rewritten anyway, so the operator would end up
     * with a populated {@code mysql:} section that is no longer read and a {@code database:} section
     * holding defaults, and the next restart would connect to the wrong database.
     */
    private void applyLegacyMigrations(@NotNull LoadedFile file) {
        if (!file.name().equals(CONFIG_FILE) || !file.parsed()) {
            return;
        }
        CommentedConfigurationNode root = file.root();

        if (!file.operatorKeys().contains(DATABASE_SECTION)
                && file.operatorKeys().contains(LEGACY_DATABASE_SECTION)) {
            try {
                // Read from a copy: see load(), the object mapper writes back into its source.
                DatabaseSettings legacy = root.node(LEGACY_DATABASE_SECTION).copy()
                        .get(DatabaseSettings.class);
                if (legacy != null) {
                    DatabaseSettings migrated = legacy.modernized();
                    root.node(DATABASE_SECTION).set(DatabaseSettings.class, migrated);
                    root.removeChild(LEGACY_DATABASE_SECTION);
                    this.logger.warning("Migrated your legacy `" + LEGACY_DATABASE_SECTION
                            + ":` section in " + CONFIG_FILE + " to `" + DATABASE_SECTION
                            + ":` - the driver is MariaDB Connector/J now, not MySQL. Connecting to "
                            + migrated.hostname() + ':' + migrated.port() + '/'
                            + migrated.database() + " as " + migrated.username()
                            + ", arguments \"" + migrated.arguments() + "\" (was \""
                            + legacy.arguments() + "\"). Check that section before restarting.");
                }
            } catch (SerializationException ex) {
                this.logger.log(Level.SEVERE, "Could not read your legacy `"
                        + LEGACY_DATABASE_SECTION + ":` section in " + CONFIG_FILE
                        + "; copy its values into the new `" + DATABASE_SECTION
                        + ":` section by hand before restarting.", ex);
            }
        }

        if (!file.operatorKeys().contains(REMINDER_TICKS_KEY)
                && file.operatorKeys().contains(LEGACY_REMINDER_SECTION)) {
            ConfigurationNode legacyTicks = root.node(LEGACY_REMINDER_SECTION, "ticks");
            if (!legacyTicks.virtual() && !legacyTicks.isNull()) {
                int ticks = legacyTicks.getInt(DeportationSettings.DEFAULT_REMINDER_TICKS);
                try {
                    root.node(REMINDER_TICKS_KEY).set(ticks);
                    root.removeChild(LEGACY_REMINDER_SECTION);
                    this.logger.warning("Moved your legacy `" + LEGACY_REMINDER_SECTION
                            + ".ticks: " + ticks + "` in " + CONFIG_FILE + " to `"
                            + REMINDER_TICKS_KEY + ": " + ticks + "`. Configurate maps one yml key "
                            + "per record component, so the nested section is gone.");
                } catch (SerializationException ex) {
                    this.logger.log(Level.SEVERE, "Could not move " + LEGACY_REMINDER_SECTION
                            + ".ticks to " + REMINDER_TICKS_KEY + " in " + CONFIG_FILE, ex);
                }
            }
        }
    }

    /**
     * Loads {@code resourceName} from the data folder, merging in any keys only the jar copy has.
     *
     * <p>If the operator's file is not valid YAML we log it, fall back to the jar defaults in memory
     * and mark the file un-parsed so {@link #saveIfChanged} skips it - overwriting a file we failed
     * to parse would destroy their work.
     */
    private @NotNull LoadedFile loadMerged(@NotNull String resourceName) throws IOException {
        if (!Files.isDirectory(this.dataFolder)) {
            Files.createDirectories(this.dataFolder);
        }
        Path file = this.dataFolder.resolve(resourceName);

        // Loaded first so its header can seed the operator loader's default options: Configurate
        // overwrites that default with the file's own header when the file has one, which gives
        // exactly "copy the header for a file the operator has not headed themselves".
        CommentedConfigurationNode defaultsRoot = loadDefaults(resourceName);
        String defaultsHeader = defaultsRoot == null ? null : defaultsRoot.options().header();

        if (!Files.exists(file)) {
            copyResource(resourceName, file);
        }

        YamlConfigurationLoader loader = yamlLoader()
                .defaultOptions(options ->
                        defaultsHeader == null ? options : options.header(defaultsHeader))
                .path(file)
                .build();

        CommentedConfigurationNode root;
        boolean parsed = true;
        try {
            root = loader.load();
        } catch (ConfigurateException ex) {
            parsed = false;
            this.logger.log(Level.SEVERE, "Could not parse " + resourceName
                    + "; using bundled defaults for this load and leaving your file untouched. "
                    + "Fix the YAML and reload.", ex);
            root = defaultsRoot != null ? defaultsRoot : loader.createNode();
        }

        Set<String> operatorKeys = topLevelKeys(root);
        String before = render(root);
        if (parsed && defaultsRoot != null) {
            root.mergeFrom(defaultsRoot);
        }
        return new LoadedFile(resourceName, loader, root, operatorKeys, parsed, before);
    }

    /**
     * Writes the file back if, and only if, the merge or a migration actually changed it.
     *
     * <p>The comparison is on the rendered YAML rather than on a flag, so it also catches the legacy
     * migrations and cannot drift out of sync with them. Skipping a no-op save is what keeps the
     * operator's comments alive - see this class's javadoc.
     */
    private void saveIfChanged(@NotNull LoadedFile file) throws IOException {
        if (!file.parsed()) {
            return;
        }
        if (render(file.root()).equals(file.before())) {
            return;
        }
        file.loader().save(file.root());
        this.logger.info("Merged new default entries into " + file.name() + '.');
        this.logger.warning("Rewriting " + file.name() + " has stripped its comments: the YAML "
                + "backend cannot write them. The file's header and all of your values are intact; "
                + "the per-key documentation is in the copy inside the plugin jar.");
    }

    private @Nullable CommentedConfigurationNode loadDefaults(@NotNull String resourceName)
            throws IOException {
        try (InputStream stream = this.resources.apply(resourceName)) {
            if (stream == null) {
                this.logger.severe("Bundled resource is missing: " + resourceName);
                return null;
            }
            YamlConfigurationLoader loader = yamlLoader()
                    .source(() -> new BufferedReader(
                            new InputStreamReader(stream, StandardCharsets.UTF_8)))
                    .build();
            try {
                return loader.load();
            } catch (ConfigurateException ex) {
                // Only reachable if the jar itself is malformed, which the config tests guard.
                throw new IOException("Bundled " + resourceName + " is not valid YAML", ex);
            }
        }
    }

    /** Copies the jar resource out verbatim, so a fresh install keeps its comments. */
    private void copyResource(@NotNull String resourceName, @NotNull Path target)
            throws IOException {
        try (InputStream stream = this.resources.apply(resourceName)) {
            if (stream == null) {
                this.logger.severe("Cannot create " + resourceName
                        + ": the bundled resource is missing.");
                return;
            }
            Files.copy(stream, target);
        }
    }

    private @NotNull YamlConfigurationLoader.Builder yamlLoader() {
        return YamlConfigurationLoader.builder()
                // No Component serializer is registered: no @ConfigSerializable record declares a
                // Component component, and language.yml is read as raw MiniMessage templates by
                // MessageContainer rather than deserialized here.
                .defaultOptions(options -> options.serializers(builder -> builder
                        .register(DeportationSettings.JoinLocation.class,
                                new DeportationSettings.JoinLocation.Serializer(this.logger))
                        .register(DeportationSettings.Restrictions.class,
                                new DeportationSettings.Restrictions.Serializer())))
                .nodeStyle(NodeStyle.BLOCK);
    }

    private static @NotNull Set<String> topLevelKeys(@NotNull ConfigurationNode root) {
        Set<String> keys = new LinkedHashSet<>();
        for (Object key : root.childrenMap().keySet()) {
            keys.add(String.valueOf(key));
        }
        return keys;
    }

    /** Renders {@code node} to a YAML string, used purely to detect whether a save is needed. */
    private @NotNull String render(@NotNull ConfigurationNode node) throws IOException {
        StringWriter out = new StringWriter();
        yamlLoader().sink(() -> new BufferedWriter(out)).build().save(node);
        return out.toString();
    }

    /**
     * One loaded yml, plus everything {@link #saveIfChanged} and {@link #applyLegacyMigrations} need
     * to decide what to do with it.
     *
     * @param operatorKeys the top-level keys present in the operator's file <em>before</em> the merge
     * @param parsed       {@code false} when the operator's file was unreadable, in which case
     *                     {@code root} holds the jar defaults and must never be written back
     * @param before       the tree rendered before the merge, for change detection
     */
    private record LoadedFile(@NotNull String name,
                              @NotNull YamlConfigurationLoader loader,
                              @NotNull CommentedConfigurationNode root,
                              @NotNull Set<String> operatorKeys,
                              boolean parsed,
                              @NotNull String before) {
    }
}
