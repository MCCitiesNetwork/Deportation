package net.minecraftcitiesnetwork.deportation.data;

import net.minecraftcitiesnetwork.deportation.util.Throwables;
import org.apache.ibatis.exceptions.PersistenceException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * All persistence for the plugin. Synchronous, blocking and thread-agnostic.
 *
 * <p>This class knows nothing about Bukkit, schedulers, futures or the in-memory cache, and every
 * method blocks until the database has answered. Ordering of writes is therefore the service layer's
 * job, and it serialises them per player UUID. The repository has to stay synchronous for that to
 * mean anything: were it async internally, a re-deport's INSERT and the preceding undeport's DELETE
 * could land in either order, leaving a player absent from the table while still muted and still in
 * the LuckPerms group.
 *
 * <h2>Errors are never swallowed here</h2>
 * Every method propagates {@link SQLException}, and nothing catches-and-logs a write failure. A
 * swallowed failure reaches staff as success: the caller goes on to update its cache, apply the mute
 * and the permission group and fire its event, while the row every restriction is later checked
 * against was never written. The service layer must map a thrown {@code SQLException} onto a typed
 * error result.
 *
 * <p>MyBatis wraps driver failures in an unchecked {@link PersistenceException}. Each method unwraps
 * that back to the {@code SQLException} it promises, because a checked signature the caller cannot
 * actually catch would reintroduce exactly the same class of bug.
 *
 * <h2>State and history are written together or not at all</h2>
 * {@link #saveWithHistory} and {@link #deleteWithHistory} perform the state mutation and the audit
 * insert inside <em>one</em> session with a single {@code commit()}. Any return path that does not
 * reach that commit is a rollback, so an audit row can never describe a state change that did not
 * happen, and a state change can never go unaudited.
 */
public final class DeportationRepository {

    /** Lower bound applied to the {@code limit} of {@link #historyFor}. */
    private static final int MIN_HISTORY_LIMIT = 1;

    private final Database database;
    private final Logger logger;

    /**
     * @param database the backend; this class does not own its lifecycle beyond {@link #close()}
     * @param logger   logger for the one thing that is reported rather than thrown: rows skipped
     *                 because their uuid is unparseable
     */
    public DeportationRepository(@NotNull Database database, @NotNull Logger logger) {
        this.database = Objects.requireNonNull(database, "database");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /**
     * Runs pending schema migrations.
     *
     * <p>Throws instead of logging so the caller can disable the plugin with one clear line rather
     * than limping along against an unmigrated schema. Blocking: the first connection of the process
     * is opened here, so an unreachable database stalls for the driver's connect timeout before
     * surfacing as a checked exception.
     *
     * @param migrationDir classpath directory holding the migration resources, normally
     *                     {@code MariaSchemaMigrator.DEFAULT_MIGRATION_DIR}
     * @throws SQLException if the database is unreachable or a migration fails
     */
    public void initialize(@NotNull Path migrationDir) throws SQLException {
        Objects.requireNonNull(migrationDir, "migrationDir");
        this.database.initializeSchema(migrationDir);
    }

    /**
     * Loads every deportation.
     *
     * <p>Intentionally unpaged: the service caches the full set and a deportation list is small.
     * Permanent deportations are never expired by the expiry task, so this table only grows.
     *
     * <p>Rows whose {@code uuid} is not a parseable UUID are filtered out by the mapper (see
     * {@code data/mapper/DeportedPlayerMapper#UUID_PATTERN}) and reported here at {@code SEVERE}.
     * That report is the single exception to "never catch-and-log": there is nothing to fail, because
     * the row is not data this plugin can act on either way.
     *
     * @return every stored deportation, in no particular order
     * @throws SQLException if the query fails
     */
    public @NotNull List<DeportedPlayer> loadAll() throws SQLException {
        try (SqlSessionWrapper wrapper = this.database.readSession()) {
            List<String> malformed = wrapper.deportedPlayers().selectMalformedUuids();
            if (!malformed.isEmpty()) {
                this.logger.severe("Skipping " + malformed.size()
                        + " deported_players row(s) with an unparseable uuid: " + malformed
                        + ". Those players are NOT deported as far as this plugin is concerned;"
                        + " fix or delete the rows.");
            }
            return wrapper.deportedPlayers().selectAll();
        } catch (PersistenceException ex) {
            throw toSqlException(ex, "Failed to load deported players");
        }
    }

    /**
     * Upserts the record and appends one history row, atomically.
     *
     * <p>Use for every state-creating and state-changing transition: {@code DEPORT} for a new
     * deportation, {@code AMEND} when an existing one is updated.
     *
     * @param record       the record to persist; amending an existing deportation never moves its
     *                     original {@code createdAt}
     * @param type         the transition to record
     * @param operatorUuid the acting staff member, or {@code null} for the console
     * @throws SQLException if either statement fails; nothing is committed in that case
     */
    public void saveWithHistory(@NotNull DeportedPlayer record, @NotNull HistoryEventType type,
                                @Nullable UUID operatorUuid) throws SQLException {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(type, "type");
        try (SqlSessionWrapper wrapper = this.database.writeSession()) {
            wrapper.deportedPlayers().upsert(record.uuid(), record.playerName(), record.reason(),
                    toEpochMillis(record.releaseAt()), record.libertyBansPunishmentId(),
                    record.createdAt());
            wrapper.history().insert(record.uuid(), record.playerName(), record.reason(), type,
                    operatorUuid, toEpochMillis(record.releaseAt()));
            // Sole commit. Reaching it publishes the row and its audit entry together; throwing
            // before it rolls both back when the session closes.
            wrapper.session().commit();
        } catch (PersistenceException ex) {
            throw toSqlException(ex, "Failed to save the deportation for " + record.uuid());
        }
    }

    /**
     * Deletes the record and appends one history row, atomically.
     *
     * <p>Use for every state-ending transition: {@code UNDEPORT} when a staff member or the console
     * ends it, {@code EXPIRE} when the release time passed.
     *
     * <p>When there is no row to delete, nothing at all is written — not even the history row. An
     * audit entry for an undeport that did not happen is worse than no entry, and the caller gets
     * {@code false} so it can report the real outcome.
     *
     * @param previous     the record as it stood before the delete; its name, reason and release time
     *                     are what the audit row preserves, since the state row is about to be gone
     * @param type         the transition to record
     * @param operatorUuid the acting staff member, or {@code null} for the console and for an
     *                     automatic expiry
     * @return {@code true} if a row was deleted, {@code false} if there was none
     * @throws SQLException if either statement fails; nothing is committed in that case
     */
    public boolean deleteWithHistory(@NotNull DeportedPlayer previous, @NotNull HistoryEventType type,
                                     @Nullable UUID operatorUuid) throws SQLException {
        Objects.requireNonNull(previous, "previous");
        Objects.requireNonNull(type, "type");
        try (SqlSessionWrapper wrapper = this.database.writeSession()) {
            if (wrapper.deportedPlayers().deleteByUuid(previous.uuid()) == 0) {
                // No commit: the session rolls back on close. Deliberate — see the javadoc above.
                return false;
            }
            wrapper.history().insert(previous.uuid(), previous.playerName(), previous.reason(), type,
                    operatorUuid, toEpochMillis(previous.releaseAt()));
            // Sole commit, as in saveWithHistory.
            wrapper.session().commit();
            return true;
        } catch (PersistenceException ex) {
            throw toSqlException(ex, "Failed to delete the deportation for " + previous.uuid());
        }
    }

    /**
     * Reads a player's deportation history, newest first.
     *
     * <p>Includes entries for deportations that have long since ended: history is never pruned, which
     * is the point of the table.
     *
     * @param uuid  player whose history to read
     * @param limit maximum entries to return; clamped up to 1, following the project's
     *              clamp-rather-than-fail convention, so a miscounted page size cannot throw at a
     *              staff member mid-command
     * @return the most recent entries, newest to oldest; empty when the player has none
     * @throws SQLException if the query fails
     */
    public @NotNull List<DeportationHistoryEntry> historyFor(@NotNull UUID uuid, int limit)
            throws SQLException {
        Objects.requireNonNull(uuid, "uuid");
        int effectiveLimit = Math.max(MIN_HISTORY_LIMIT, limit);
        try (SqlSessionWrapper wrapper = this.database.readSession()) {
            return wrapper.history().selectByUuid(uuid, effectiveLimit);
        } catch (PersistenceException ex) {
            throw toSqlException(ex, "Failed to load the deportation history for " + uuid);
        }
    }

    /**
     * Closes the backend. Idempotent. Must be called only after all queued database work has drained
     * (see {@code ExecutorState#shutdown}), or writes already reported as successful are discarded.
     */
    public void close() {
        this.database.close();
    }

    /**
     * @param instant a release time, or {@code null} for permanent
     * @return epoch millis for the {@code BIGINT} column, or {@code null}. Never a sentinel: a
     *         {@code -1} or {@code 0} written here reads back through a bare {@code getLong} as a
     *         release time in 1970.
     */
    private static @Nullable Long toEpochMillis(@Nullable Instant instant) {
        return instant == null ? null : instant.toEpochMilli();
    }

    /**
     * Converts MyBatis' unchecked wrapper back into the checked exception this class promises.
     *
     * <p>The original {@link SQLException} is rethrown when one is found anywhere in the cause chain,
     * so its {@code SQLState} and vendor error code survive for anything that wants to distinguish a
     * deadlock from a bad password. Only its MyBatis stack frames are lost, and they describe our own
     * call site, which the caller already knows.
     *
     * <p>Everything else is wrapped in a new {@code SQLException} carrying {@code operation} plus the
     * cause's own message, taken through {@link Throwables} so that "what actually failed" means the
     * same thing here as everywhere else in the plugin.
     *
     * @param ex        the wrapper MyBatis threw
     * @param operation what failed, for the message when no {@code SQLException} is underneath
     * @return the exception to throw
     */
    private static @NotNull SQLException toSqlException(@NotNull PersistenceException ex,
                                                        @NotNull String operation) {
        for (Throwable current = ex.getCause(); current != null; current = current.getCause()) {
            if (current instanceof SQLException sqlException) {
                return sqlException;
            }
        }
        Throwable cause = ex.getCause() == null ? ex : Throwables.unwrap(ex.getCause());
        return new SQLException(operation + ": " + Throwables.message(cause), cause);
    }
}
