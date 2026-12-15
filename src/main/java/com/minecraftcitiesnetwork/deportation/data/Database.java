package com.minecraftcitiesnetwork.deportation.data;

import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;

/**
 * The persistence backend: connections and schema, for one engine.
 *
 * <p>Sessions are short-lived and belong in try-with-resources. Leaving one without a commit rolls it back.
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
     * Applies every schema migration the database does not have yet. Blocking.
     *
     * @throws SQLException if the database is unreachable, a migration fails, or the schema is newer than this
     *                      build supports
     */
    void initializeSchema() throws SQLException;

    /**
     * Closes the connection pool. Idempotent. Must only be called once all queued database work has
     * drained, or writes already reported as successful would be discarded.
     */
    @Override
    void close();
}
