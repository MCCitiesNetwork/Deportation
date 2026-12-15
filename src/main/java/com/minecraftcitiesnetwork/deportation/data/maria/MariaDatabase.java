package com.minecraftcitiesnetwork.deportation.data.maria;

import com.minecraftcitiesnetwork.deportation.config.DatabaseSettings;
import com.minecraftcitiesnetwork.deportation.data.Database;
import com.minecraftcitiesnetwork.deportation.data.SqlSessionWrapper;
import com.minecraftcitiesnetwork.deportation.data.mapper.TypeHandlers;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.TypeHandlerRegistry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Logger;
import javax.sql.DataSource;

/**
 * MariaDB implementation of {@link Database}. MyBatis' own {@link PooledDataSource} is the only connection pool.
 *
 * <p>The driver class is loaded on the first connection, through the thread's context classloader unless the
 * pool was given one. The server's cannot see the relocated driver, so the pool gets the plugin's, and the
 * context classloader is pinned wherever the main thread opens connections.
 */
public final class MariaDatabase implements Database {

    /**
     * Relocated at build time along with the rest of {@code org.mariadb}; shadow rewrites matching
     * string constants, so this literal resolves to the shaded driver in the built jar.
     */
    private static final String DRIVER_CLASS = "org.mariadb.jdbc.Driver";

    /** Validate a pooled connection that has been idle for longer than this, in milliseconds. */
    private static final int PING_CONNECTIONS_NOT_USED_FOR_MILLIS = 600_000;

    /**
     * Without one, a database that stops answering but keeps the connection open would hold a thread until the
     * operating system gives up, and everything queued behind it.
     */
    private static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(10);

    private final PooledDataSource dataSource;
    private final SqlSessionFactory sessionFactory;
    private final Logger logger;
    private final @Nullable Duration answerTimeout;

    /**
     * @param settings where and how to connect
     * @param logger   logger for migration progress
     */
    public MariaDatabase(@NotNull DatabaseSettings settings, @NotNull Logger logger) {
        this(settings, logger, ANSWER_TIMEOUT);
    }

    /** @param answerTimeout how long the database may take to answer a statement, once the schema is up to date */
    MariaDatabase(@NotNull DatabaseSettings settings, @NotNull Logger logger, @NotNull Duration answerTimeout) {
        Objects.requireNonNull(settings, "settings");
        this.logger = Objects.requireNonNull(logger, "logger");

        // An operator who set the driver's own option has decided for themselves. The driver ignores its case.
        this.answerTimeout = settings.arguments().toLowerCase(Locale.ROOT).contains("sockettimeout=")
                ? null : answerTimeout;

        ClassLoader pluginClassLoader = MariaDatabase.class.getClassLoader();
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        PooledDataSource created;
        try {
            Thread.currentThread().setContextClassLoader(pluginClassLoader);
            created = new PooledDataSource(pluginClassLoader, DRIVER_CLASS, settings.jdbcUrl(),
                    settings.username(), settings.password());
            created.setPoolPingEnabled(true);
            created.setPoolPingQuery("SELECT 1");
            created.setPoolPingConnectionsNotUsedFor(PING_CONNECTIONS_NOT_USED_FOR_MILLIS);
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
        this.dataSource = created;
        this.sessionFactory = buildSessionFactory(created);
    }

    private static @NotNull SqlSessionFactory buildSessionFactory(@NotNull DataSource dataSource) {
        Environment environment = new Environment("deportation", new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(environment);

        // Before the mappers, which look their handlers up as they are added.
        TypeHandlerRegistry handlers = configuration.getTypeHandlerRegistry();
        handlers.register(UUID.class, new TypeHandlers.UuidAsStringTypeHandler());
        handlers.register(Instant.class, JdbcType.BIGINT, new TypeHandlers.EpochMillisInstantTypeHandler());

        configuration.addMapper(MariaDeportedPlayerMapper.class);
        configuration.addMapper(MariaDeportationHistoryMapper.class);
        return new SqlSessionFactoryBuilder().build(configuration);
    }

    @Override
    public @NotNull SqlSessionWrapper writeSession() {
        return new MariaSqlSessionWrapper(this.sessionFactory.openSession(false));
    }

    @Override
    public @NotNull SqlSessionWrapper readSession() {
        return new MariaSqlSessionWrapper(this.sessionFactory.openSession(true));
    }

    @Override
    public void initializeSchema() throws SQLException {
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(MariaDatabase.class.getClassLoader());
            MariaSchemaMigrator.migrate(this.dataSource, MariaSchemaMigrator.defaultMigrations(), this.logger);
            if (this.answerTimeout != null) {
                // Only now, because a migration of a large table may take longer.
                this.dataSource.setDefaultNetworkTimeout(Math.toIntExact(this.answerTimeout.toMillis()));
            }
        } finally {
            Thread.currentThread().setContextClassLoader(previous);
        }
    }

    @Override
    public void close() {
        // Idempotent: forceCloseAll on an already-drained pool is a no-op.
        this.dataSource.forceCloseAll();
    }
}
