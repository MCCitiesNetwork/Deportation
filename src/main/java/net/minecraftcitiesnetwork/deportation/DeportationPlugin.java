package net.minecraftcitiesnetwork.deportation;

import net.minecraftcitiesnetwork.deportation.commands.CheckDeportCommand;
import net.minecraftcitiesnetwork.deportation.commands.CommandTargets;
import net.minecraftcitiesnetwork.deportation.commands.DeportCommand;
import net.minecraftcitiesnetwork.deportation.commands.UnDeportCommand;
import net.minecraftcitiesnetwork.deportation.concurrent.ExecutorState;
import net.minecraftcitiesnetwork.deportation.config.ConfigManager;
import net.minecraftcitiesnetwork.deportation.data.DeportationRepository;
import net.minecraftcitiesnetwork.deportation.data.maria.MariaDatabase;
import net.minecraftcitiesnetwork.deportation.data.maria.MariaSchemaMigrator;
import net.minecraftcitiesnetwork.deportation.libertybans.LibertyBansIntegration;
import net.minecraftcitiesnetwork.deportation.listeners.DeportationNotificationListener;
import net.minecraftcitiesnetwork.deportation.listeners.PlayerListener;
import net.minecraftcitiesnetwork.deportation.luckperms.LuckPermsIntegration;
import net.minecraftcitiesnetwork.deportation.service.DeportationService;
import net.minecraftcitiesnetwork.deportation.tasks.ActionBarTask;
import net.minecraftcitiesnetwork.deportation.tasks.ExpirationTask;
import net.minecraftcitiesnetwork.deportation.tasks.ReminderTask;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.incendo.cloud.paper.PaperCommandManager;
import org.incendo.cloud.paper.util.sender.Source;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Objects;
import java.util.logging.Level;

public final class DeportationPlugin extends JavaPlugin {

    /** Expiry sweep interval: one minute, in ticks. */
    private static final int EXPIRY_INTERVAL_TICKS = 20 * 60;

    /** Action bar refresh interval: one second, in ticks. The countdown changes once per second. */
    private static final int ACTION_BAR_INTERVAL_TICKS = 20;

    private final PaperCommandManager.Bootstrapped<Source> commandManager;

    private @Nullable ConfigManager configManager;
    private @Nullable DeportationRepository repository;
    private @Nullable ExecutorState executors;
    private @Nullable LibertyBansIntegration libertyBansIntegration;
    private @Nullable LuckPermsIntegration luckPermsIntegration;
    private @Nullable DeportationService deportationService;

    public DeportationPlugin(final PaperCommandManager.Bootstrapped<Source> commandManager) {
        this.commandManager = Objects.requireNonNull(commandManager, "commandManager");
    }

    @Override
    public void onEnable() {
        // Second-phase init for a manager built at bootstrap time. Cloud documents this as
        // required in onEnable; in cloud-paper 2.0.0 the body is only an enabled-state assertion,
        // but it is contractually the right call and future versions may do real work here.
        this.commandManager.onEnable();

        // 1. Configuration. Everything downstream needs it, so a failure here is fatal.
        ConfigManager config = new ConfigManager(this);
        try {
            config.load();
        } catch (IOException ex) {
            getLogger().log(Level.SEVERE, "Failed to load configuration; disabling Deportation.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.configManager = config;

        // 2. Required integrations. paper-plugin.yml declares both as required: true, so the code
        //    must agree with the manifest and refuse to run degraded rather than silently no-op.
        LibertyBansIntegration libertyBans = new LibertyBansIntegration(getLogger());
        LuckPermsIntegration luckPerms = new LuckPermsIntegration(getLogger());
        try {
            libertyBans.initialize();
            luckPerms.initialize();
        } catch (LibertyBansIntegration.UnavailableException | LuckPermsIntegration.UnavailableException ex) {
            getLogger().log(Level.SEVERE,
                    "Disabling Deportation: a required integration is unavailable.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.libertyBansIntegration = libertyBans;
        this.luckPermsIntegration = luckPerms;

        // 3. Database. initialize() runs the schema migrations synchronously and throws, so a bad
        //    database disables the plugin with one clear log line instead of failing per-command
        //    later. Worst case this blocks the main thread for the driver's connect timeout.
        DeportationRepository repo =
                new DeportationRepository(new MariaDatabase(config.databaseSettings(), getLogger()), getLogger());
        try {
            repo.initialize(MariaSchemaMigrator.DEFAULT_MIGRATION_DIR);
        } catch (SQLException ex) {
            getLogger().log(Level.SEVERE, "Failed to initialise the database; disabling Deportation.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.repository = repo;

        this.executors = ExecutorState.create(this);

        DeportationService service = new DeportationService(this, repo, this.executors, config,
                libertyBans, luckPerms, getLogger());

        // 4. Publish state before anything can observe it. The cache load is deliberately
        //    synchronous: a player joining while it was still loading used to bypass every
        //    restriction, because isDeported() returned false until the async load finished.
        try {
            int loaded = service.loadCache();
            getLogger().info("Loaded " + loaded + " deported player(s).");
        } catch (SQLException ex) {
            getLogger().log(Level.SEVERE, "Failed to load deported players; disabling Deportation.", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        this.deportationService = service;

        registerListeners(service, config);
        registerCommands(service, config, libertyBans);
        startTasks(service, config);

        getLogger().info("Deportation enabled.");
    }

    @Override
    public void onDisable() {
        // Order matters: Bukkit cancels our tasks on disable, then queued database writes must be
        // allowed to drain, and only then may the connection pool close. Closing the pool first
        // would discard writes that had been reported as successful.
        ExecutorState currentExecutors = this.executors;
        if (currentExecutors != null) {
            currentExecutors.shutdown(getLogger());
        }
        DeportationRepository currentRepository = this.repository;
        if (currentRepository != null) {
            currentRepository.close();
        }
        getLogger().info("Deportation disabled.");
    }

    private void registerListeners(@NotNull DeportationService service, @NotNull ConfigManager config) {
        getServer().getPluginManager().registerEvents(
                new PlayerListener(this, config, service, getLogger()), this);
        // All player-facing deport/undeport messaging lives here, driven by our own events, so the
        // three undeport paths (command, expiry, expiry-on-join) cannot drift apart again.
        getServer().getPluginManager().registerEvents(
                new DeportationNotificationListener(config.messages()), this);
    }

    private void registerCommands(@NotNull DeportationService service, @NotNull ConfigManager config,
                                  @NotNull LibertyBansIntegration libertyBans) {
        // Cloud rejects a command before the handler runs, so `no-permission` is only reachable
        // through an exception handler. Without this the key sits in language.yml doing nothing and
        // players get Cloud's hardcoded English instead of the operator's translation.
        CommandTargets.registerExceptionHandlers(this.commandManager, config.messages());
        new DeportCommand(this.commandManager, service, config.messages(), getLogger());
        new UnDeportCommand(this.commandManager, service, config.messages(), getLogger());
        new CheckDeportCommand(this.commandManager, service, libertyBans, config.messages(), getLogger());
    }

    private void startTasks(@NotNull DeportationService service, @NotNull ConfigManager config) {
        // The tasks hold the service directly. Scheduling happens after it is fully built, and
        // Bukkit cancels a plugin's tasks on disable, so there is no window in which a timer could
        // observe a half-wired plugin.
        BukkitScheduler scheduler = getServer().getScheduler();

        // Async: the sweep only queues undeports, which do their own main-thread hops.
        scheduler.runTaskTimerAsynchronously(this,
                new ExpirationTask(service),
                EXPIRY_INTERVAL_TICKS, EXPIRY_INTERVAL_TICKS);

        // Main thread: neither task does I/O, and both touch the online-player list.
        int reminderTicks = config.settings().reminderTicks();
        scheduler.runTaskTimer(this,
                new ReminderTask(getServer(), service, config.messages()),
                reminderTicks, reminderTicks);

        scheduler.runTaskTimer(this,
                new ActionBarTask(getServer(), service, config.messages()),
                ACTION_BAR_INTERVAL_TICKS, ACTION_BAR_INTERVAL_TICKS);
    }

    public @NotNull ConfigManager getConfigManager() {
        return Objects.requireNonNull(this.configManager, "configManager not initialised");
    }

    public @NotNull DeportationService getDeportationService() {
        return Objects.requireNonNull(this.deportationService, "deportationService not initialised");
    }

    public @NotNull LibertyBansIntegration getLibertyBansIntegration() {
        return Objects.requireNonNull(this.libertyBansIntegration, "libertyBansIntegration not initialised");
    }

    public @NotNull LuckPermsIntegration getLuckPermsIntegration() {
        return Objects.requireNonNull(this.luckPermsIntegration, "luckPermsIntegration not initialised");
    }
}
