-- V4: permanent deportation history.
--
-- Every transition -- DEPORT, AMEND, UNDEPORT, EXPIRE -- appends one row here, written inside the same
-- transaction as the change to deported_players (see DeportationRepository#saveWithHistory), so an
-- audit row can never describe a state change that did not happen.
--
-- THIS TABLE IS NEVER PRUNED. That is an explicit owner decision: the whole value of the table is that
-- the record survives every undeport, expiry and re-deport, so nothing here deletes or ages out rows
-- and the plugin ships no retention job. Operators should know the consequence: the table grows
-- monotonically with staff activity, forever. A busy server writing a few hundred events a day adds
-- on the order of tens of megabytes a year -- cheap, but not zero, and it is never reclaimed. Anyone
-- who needs it bounded must archive it out of band; do not add pruning to the plugin without the
-- owner's say-so.
--
-- Re-runnable, like V2 and V3: MySQL and MariaDB implicitly commit DDL, so a crash between the CREATE
-- and the version row insert leaves the recorded version at 3 and replays this file. CREATE TABLE
-- IF NOT EXISTS is idempotent on its own, and the index is created inline with the table so the two
-- cannot end up half-applied. The guarded CREATE INDEX that follows exists only for a table someone
-- created by hand without it.

CREATE TABLE IF NOT EXISTS deportation_history
(
    id            BIGINT      NOT NULL AUTO_INCREMENT PRIMARY KEY,
    uuid          VARCHAR(36) NOT NULL COMMENT 'The deported player. Not a foreign key: history outlives the deported_players row it describes.',
    player_name   VARCHAR(32) NULL COMMENT 'Name as known at the time. NULL renders as "Unknown".',
    reason        TEXT        NOT NULL COMMENT 'Reason as it stood at the time. Untrusted staff text.',
    event_type    VARCHAR(16) NOT NULL COMMENT 'DEPORT | AMEND | UNDEPORT | EXPIRE. Stored as the enum constant name.',
    operator_uuid VARCHAR(36) NULL COMMENT 'Acting staff member. NULL means the console or an automatic expiry.',
    release_at    BIGINT      NULL COMMENT 'Epoch millis of release as it stood at the time. NULL means permanent.',
    occurred_at   TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'Stamped by the database, not the game server, so audit ordering does not depend on a server clock.',
    INDEX idx_deportation_history_uuid_occurred_at (uuid, occurred_at)
);

-- The one query this table serves is "history for one player, newest first", so (uuid, occurred_at)
-- is the covering order. Guarded in V2's style for the hand-created-table case described above.
SET @deportation_history_has_index = (SELECT COUNT(*)
                                      FROM information_schema.STATISTICS
                                      WHERE TABLE_SCHEMA = DATABASE()
                                        AND TABLE_NAME = 'deportation_history'
                                        AND INDEX_NAME = 'idx_deportation_history_uuid_occurred_at');

SET @deportation_history_add_index = IF(@deportation_history_has_index > 0,
                                        'DO 0',
                                        'CREATE INDEX idx_deportation_history_uuid_occurred_at ON deportation_history (uuid, occurred_at)');

PREPARE deportation_history_add_index FROM @deportation_history_add_index;
EXECUTE deportation_history_add_index;
DEALLOCATE PREPARE deportation_history_add_index;
