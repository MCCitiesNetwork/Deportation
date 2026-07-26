package net.minecraftcitiesnetwork.deportation.data;

import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.sql.SQLException;

/**
 * The persistence backend: a connection pool, a MyBatis session factory and the schema migrator.
 *
 * <p>Implementations are engine-specific ({@code maria/MariaDatabase} is the only one today). The
 * repository talks to this interface so nothing above it names MyBatis or the driver.
 *
 * <p>Sessions are short-lived and single-use. Callers must use try-with-resources:
 * <pre>{@code
 * try (SqlSessionWrapper wrapper = database.writeSession()) {
 *     wrapper.deportedPlayers().deleteByUuid(uuid);
 *     wrapper.history().insert(...);
 *     wrapper.session().commit();
 * }
 * }</pre>
 * Any return path that does not reach {@code commit()} rolls the whole session back — that is the
 * mechanism {@link DeportationRepository#saveWithHistory} and
 * {@link DeportationRepository#deleteWithHistory} rely on to keep state and audit rows in step.
 */
public interface Database extends AutoCloseable {

    /**
     * Opens a session for work that changes rows.
     *
     * @return a transactional session ({@code autoCommit = false}); nothing is persisted until
     *         {@code session().commit()} is called, and closing without it rolls the work back
     */
    @NotNull SqlSessionWrapper writeSession();

    /**
     * Opens a session for work that only reads.
     *
     * @return an auto-committing session; a read has no transaction to manage, so a forgotten
     *         {@code commit()} cannot lose anything
     */
    @NotNull SqlSessionWrapper readSession();

    /**
     * Creates the version table if needed and applies every migration newer than the recorded
     * version. Synchronous and blocking, and throws rather than logging, so the plugin can disable
     * itself on failure instead of limping along against an unmigrated schema.
     *
     * @param migrationDir <strong>classpath</strong> directory holding the migration resources (not
     *                     a filesystem path); see
     *                     {@code MariaSchemaMigrator#DEFAULT_MIGRATION_DIR}
     * @throws SQLException if the database is unreachable, a migration resource is missing or
     *                      unreadable, a statement fails, or the recorded schema version is newer
     *                      than this build supports
     */
    void initializeSchema(@NotNull Path migrationDir) throws SQLException;

    /**
     * Closes the connection pool. Idempotent. Must only be called once all queued database work has
     * drained, or writes already reported as successful would be discarded.
     */
    @Override
    void close();
}
