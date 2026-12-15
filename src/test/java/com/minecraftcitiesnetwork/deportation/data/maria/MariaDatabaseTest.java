package com.minecraftcitiesnetwork.deportation.data.maria;

import com.minecraftcitiesnetwork.deportation.concurrent.Async;
import com.minecraftcitiesnetwork.deportation.data.DeportationRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

class MariaDatabaseTest extends AbstractDatabaseTest {

    private static final String SCHEMA = "timeout_test";

    @Test
    void aDatabaseThatStopsAnsweringFailsTheReadInsteadOfHoldingIt() throws SQLException {
        recreateSchema(SCHEMA);
        try (DeportationRepository repository = new DeportationRepository(
                new MariaDatabase(settings(SCHEMA), logger(), Duration.ofMillis(500)), logger())) {
            repository.initialize();
            try (Connection other = connect(SCHEMA); Statement statement = other.createStatement()) {
                statement.execute("LOCK TABLES deported_players WRITE");

                CompletableFuture<?> read = Async.call(() -> repository.find(UUID.randomUUID()),
                        work -> new Thread(work).start());

                ExecutionException failure = Assertions.assertThrows(ExecutionException.class,
                        () -> read.get(5, TimeUnit.SECONDS));
                Assertions.assertInstanceOf(SQLException.class, failure.getCause());
            }
            Assertions.assertEquals(List.of(), repository.loadAll(), "works again afterwards");
        }
    }
}
