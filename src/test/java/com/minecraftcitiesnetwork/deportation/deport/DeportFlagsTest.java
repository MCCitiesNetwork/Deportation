package com.minecraftcitiesnetwork.deportation.deport;

import org.incendo.cloud.CommandManager;
import org.incendo.cloud.execution.ExecutionCoordinator;
import org.incendo.cloud.internal.CommandRegistrationHandler;
import org.incendo.cloud.parser.flag.FlagContext;
import org.incendo.cloud.parser.standard.StringParser;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/** Runs the real flag definitions of {@code /deport} through Cloud, with no server. */
class DeportFlagsTest {

    private static final class PlainManager extends CommandManager<Object> {

        PlainManager() {
            super(ExecutionCoordinator.simpleCoordinator(),
                    CommandRegistrationHandler.nullCommandRegistrationHandler());
        }

        @Override
        public boolean hasPermission(@NotNull Object sender, @NotNull String permission) {
            return true;
        }
    }

    private static @NotNull FlagContext parse(@NotNull String input) {
        PlainManager manager = new PlainManager();
        manager.command(manager.commandBuilder("deport")
                .required("player", StringParser.stringParser())
                .flag(DeportCommand.reasonFlag(manager))
                .flag(DeportCommand.timeFlag(manager))
                .handler(context -> {
                }));
        return manager.commandExecutor().executeCommand(new Object(), input).join().commandContext().flags();
    }

    @Test
    void aTimeAfterTheReasonIsATimeNotPartOfTheReason() {
        FlagContext flags = parse("deport Steve --reason broke the town hall --time 1h");

        Assertions.assertEquals("1h", flags.<String>getValue("time").orElse(null));
        Assertions.assertEquals("broke the town hall", flags.<String>getValue("reason").orElse(null));
    }

    @Test
    void aTimeBeforeTheReasonWorksToo() {
        FlagContext flags = parse("deport Steve --time 1h --reason broke the town hall");

        Assertions.assertEquals("1h", flags.<String>getValue("time").orElse(null));
        Assertions.assertEquals("broke the town hall", flags.<String>getValue("reason").orElse(null));
    }

    @Test
    void aDashInsideTheReasonStaysInTheReason() {
        FlagContext flags = parse("deport Steve --reason alt - ban evasion - again --time 2d");

        Assertions.assertEquals("alt - ban evasion - again", flags.<String>getValue("reason").orElse(null));
        Assertions.assertEquals("2d", flags.<String>getValue("time").orElse(null));
    }
}
