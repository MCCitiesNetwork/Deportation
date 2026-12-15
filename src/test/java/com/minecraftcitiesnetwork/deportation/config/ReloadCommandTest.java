package com.minecraftcitiesnetwork.deportation.config;

import com.minecraftcitiesnetwork.deportation.CapturingLogger;
import com.minecraftcitiesnetwork.deportation.RecordingAudience;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;

class ReloadCommandTest {

    @TempDir
    private Path folder;
    private ConfigManager config;
    private ReloadCommand command;
    private final RecordingAudience sender = new RecordingAudience();

    @BeforeEach
    void load() throws IOException {
        Logger logger = new CapturingLogger().logger();
        this.config = new ConfigManager(this.folder, logger, ShippedFiles::open);
        this.config.load();
        this.command = new ReloadCommand(this.config, Runnable::run, Runnable::run, logger);
    }

    @Test
    void aGoodFileIsAppliedAndConfirmed() throws IOException {
        Files.writeString(this.folder.resolve("config.yml"), "deportation-group: jail\n");

        this.command.reload(this.sender).join();

        Assertions.assertEquals("jail", this.config.settings().deportationGroup());
        Assertions.assertEquals(List.of("Deportation configuration reloaded."), this.sender.received());
    }

    @Test
    void aBrokenFileChangesNothingAndSaysSo() throws IOException {
        Files.writeString(this.folder.resolve("config.yml"), "deportation-group: [unclosed\n");

        this.command.reload(this.sender).join();

        Assertions.assertEquals("deported", this.config.settings().deportationGroup());
        Assertions.assertEquals(List.of(
                "The configuration could not be reloaded, so nothing changed. Check the server log."),
                this.sender.received());
    }
}
