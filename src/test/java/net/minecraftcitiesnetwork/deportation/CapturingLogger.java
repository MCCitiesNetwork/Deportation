package net.minecraftcitiesnetwork.deportation;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/** A logger that prints nothing and remembers what an operator would have read. */
public final class CapturingLogger extends Handler {

    private final List<LogRecord> records = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();

    public CapturingLogger() {
        this.logger.setUseParentHandlers(false);
        this.logger.addHandler(this);
    }

    public @NotNull Logger logger() {
        return this.logger;
    }

    public @NotNull List<Level> levels() {
        return this.records.stream().map(LogRecord::getLevel).toList();
    }

    public boolean logged(@NotNull Level level, @NotNull String fragment) {
        return this.records.stream().anyMatch(record -> record.getLevel().equals(level)
                && record.getMessage().contains(fragment));
    }

    public @NotNull String all() {
        return this.records.stream().map(record -> record.getLevel() + ": " + record.getMessage())
                .collect(Collectors.joining("\n"));
    }

    @Override
    public void publish(@NotNull LogRecord record) {
        this.records.add(record);
    }

    @Override
    public void flush() {
    }

    @Override
    public void close() {
    }
}
