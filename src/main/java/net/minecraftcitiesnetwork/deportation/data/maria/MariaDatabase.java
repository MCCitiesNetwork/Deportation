package net.minecraftcitiesnetwork.deportation.data.maria;

import net.minecraftcitiesnetwork.deportation.config.DatabaseSettings;
import net.minecraftcitiesnetwork.deportation.data.Database;
import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.data.SqlSessionWrapper;
import net.minecraftcitiesnetwork.deportation.data.mapper.DeportationHistoryMapper;
import net.minecraftcitiesnetwork.deportation.data.mapper.TypeHandlers;
import net.minecraftcitiesnetwork.deportation.data.mapper.DeportedPlayerMapper;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;
import org.apache.ibatis.type.TypeHandlerRegistry;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * MariaDB implementation of {@link Database}.
 *
 * <p>MyBatis' own {@link PooledDataSource} is the only connection pool; nothing else pools
 * connections, and concurrency is bounded above by {@code ExecutorState}'s fixed 4-thread database
 * executor. realty's three ping settings are carried over so a connection idle behind a firewall's
 * TCP timeout is validated before it is handed out.
 *
 * <h2>Classloading</h2>
 * The shaded jar relocates {@code org.mariadb}, and JDBC driver discovery goes through a classloader
 * that is not necessarily ours: {@code UnpooledDataSource} resolves the driver class lazily, on the
 * first {@code getConnection()}, via a chain that includes the thread context classloader. Two
 * defences, because either alone would be fragile:
 * <ul>
 *   <li>The pool is constructed with an explicit {@code driverClassLoader} — our own — which takes
 *       priority over the TCCL entirely. This is the real fix, since the lazy driver load happens
 *       long after construction returns.</li>
 *   <li>The TCCL is still pinned around pool construction and around {@link #initializeSchema}, both
 *       of which may run on the server main thread whose TCCL is the server's. {@code ExecutorState}
 *       already pins the plugin classloader on its database threads, and realty does the same
 *       through its {@code ThreadFactory}.</li>
 * </ul>
 */
public final class MariaDatabase implements Database {

    /**
     * Relocated at build time along with the rest of {@code org.mariadb}; shadow rewrites matching
     * string constants, so this literal resolves to the shaded driver in the built jar.
     */
    private static final String DRIVER_CLASS = "org.mariadb.jdbc.Driver";

    /** Validate a pooled connection that has been idle for longer than this, in milliseconds. */
    private static final int PING_CONNECTIONS_NOT_USED_FOR_MILLIS = 600_000;

    private final PooledDataSource dataSource;
    private final SqlSessionFactory sessionFactory;
    private final Logger logger;

    /**
     * @param settings connection settings; only {@link DatabaseSettings#jdbcUrl()},
     *                 {@code username()} and {@code password()} are read
     * @param logger   logger for migration progress
     */
    public MariaDatabase(@NotNull DatabaseSettings settings, @NotNull Logger logger) {
        Objects.requireNonNull(settings, "settings");
        this.logger = Objects.requireNonNull(logger, "logger");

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

        TypeHandlerRegistry typeHandlers = configuration.getTypeHandlerRegistry();
        // Registered under both the null and the VARCHAR jdbcType keys: parameter binding resolves a
        // handler at runtime with whatever jdbcType the statement declared (null when it declared
        // none), and result mapping resolves with null. Missing either key is how a UUID silently
        // falls through to ObjectTypeHandler and is written as "java.util.UUID@1b6d".
        typeHandlers.register(UUID.class, new TypeHandlers.UuidAsStringTypeHandler());
        typeHandlers.register(UUID.class, JdbcType.VARCHAR, TypeHandlers.UuidAsStringTypeHandler.class);
        typeHandlers.register(UUID.class, JdbcType.CHAR, TypeHandlers.UuidAsStringTypeHandler.class);

        configuration.addMapper(DeportedPlayerMapper.class);
        configuration.addMapper(DeportationHistoryMapper.class);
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
    public void initializeSchema(@NotNull Path migrationDir) throws SQLException {
        Objects.requireNonNull(migrationDir, "migrationDir");
        // First getConnection() of the process, therefore the point at which MyBatis lazily loads and
        // registers the JDBC driver. Runs on the main thread during onEnable, whose TCCL is the
        // server's, so pin ours for the duration.
        ClassLoader previous = Thread.currentThread().getContextClassLoader();
        try {
            Thread.currentThread().setContextClassLoader(MariaDatabase.class.getClassLoader());
            MariaSchemaMigrator.migrate(this.dataSource, migrationDir,
                    MariaSchemaMigrator.defaultMigrations(), this.logger);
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
