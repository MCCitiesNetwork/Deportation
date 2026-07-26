package net.minecraftcitiesnetwork.deportation;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginProviderContext;
import org.bukkit.plugin.java.JavaPlugin;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.paper.PaperCommandManager;
import org.incendo.cloud.paper.util.sender.PaperSimpleSenderMapper;
import org.incendo.cloud.paper.util.sender.Source;
import org.incendo.cloud.setting.ManagerSetting;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Builds the Cloud command manager during Paper's bootstrap phase and hands it to the plugin.
 *
 * <p>The manager is passed through {@link #createPlugin(PluginProviderContext)} into the plugin
 * constructor rather than parked in a static field. Static plugin state survives a reload and
 * leaves the next instance holding a manager bound to the previous one.
 */
@SuppressWarnings("UnstableApiUsage")
public final class PluginBootstrap implements io.papermc.paper.plugin.bootstrap.PluginBootstrap {

    private @Nullable PaperCommandManager.Bootstrapped<Source> commandManager;

    @Override
    public void bootstrap(final @NotNull BootstrapContext context) {
        PaperCommandManager.Bootstrapped<Source> manager =
                PaperCommandManager.builder(PaperSimpleSenderMapper.simpleSenderMapper())
                        .executionCoordinator(ExecutionCoordinator.simpleCoordinator())
                        .buildBootstrapped(context);

        // Load-bearing, not decoration. This setting does exactly one thing:
        //
        //   CommandManager#isCommandRegistrationAllowed() ==
        //       settings().get(ALLOW_UNSAFE_REGISTRATION) || state != AFTER_REGISTRATION
        //
        // i.e. it bypasses the registration-lifecycle lock. It has nothing to do with ambiguous
        // or conflicting command syntax, despite the name.
        //
        // ModernPaperBrigadier locks registration the moment Paper's COMMANDS lifecycle registrar
        // event fires ("Lock registration once event is called"), and that happens before
        // JavaPlugin#onEnable. This plugin registers its commands from onEnable because they need
        // the service, which needs the config and a migrated database — none of which exist during
        // bootstrap. So without this flag, every command() call in onEnable would be refused.
        //
        // The alternative is registering inside the bootstrap lifecycle event, which would mean
        // standing the whole persistence stack up at bootstrap time. Not worth it.
        manager.settings().set(ManagerSetting.ALLOW_UNSAFE_REGISTRATION, true);

        this.commandManager = manager;
    }

    @Override
    public @NotNull JavaPlugin createPlugin(final @NotNull PluginProviderContext context) {
        PaperCommandManager.Bootstrapped<Source> manager = this.commandManager;
        if (manager == null) {
            throw new IllegalStateException("bootstrap() must run before createPlugin()");
        }
        return new DeportationPlugin(manager);
    }
}
