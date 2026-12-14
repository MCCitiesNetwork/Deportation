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

        // Commands need the service, which exists only in onEnable, and Cloud refuses registrations that late
        // unless this is set. Despite its name it changes nothing else.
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
