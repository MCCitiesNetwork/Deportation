-- V2: persist the player name, and make NULL the only representation of permanent / absent.
--
-- Every statement here is re-runnable. MySQL and MariaDB implicitly commit DDL, so the migrator's
-- "commit the DDL and the version row together" guarantee is best-effort on these engines: a crash
-- between the ALTER and the version insert leaves the recorded version at 1 and replays this file.
-- Structural changes are therefore guarded by information_schema lookups and data fixes are
-- idempotent by construction.

-- 1. player_name. Persisted so nothing has to call Bukkit.getOfflinePlayer(uuid).getName() on the
--    main thread, which can block on a Mojang HTTP profile lookup. There is no in-database source
--    to backfill from, so existing rows stay NULL and the repository renders them as "Unknown";
--    the name is captured for every deportation written from this version onwards.
SET @deportation_has_player_name = (SELECT COUNT(*)
                                    FROM information_schema.COLUMNS
                                    WHERE TABLE_SCHEMA = DATABASE()
                                      AND TABLE_NAME = 'deported_players'
                                      AND COLUMN_NAME = 'player_name');

SET @deportation_add_player_name = IF(@deportation_has_player_name > 0,
                                      'DO 0',
                                      'ALTER TABLE deported_players ADD COLUMN player_name VARCHAR(32) NULL AFTER uuid');

PREPARE deportation_add_player_name FROM @deportation_add_player_name;
EXECUTE deportation_add_player_name;
DEALLOCATE PREPARE deportation_add_player_name;

-- 2. Clear legacy sentinels. The old code wrote -1 for "permanent" / "no punishment" and could
--    write 0 when a value was missing. Both now mean NULL. Left as-is, 0 reads back through a bare
--    getLong as a release time of 1970-01-01, i.e. instantly expired.
UPDATE deported_players
SET time_to_release = NULL
WHERE time_to_release IS NOT NULL
  AND time_to_release <= 0;

UPDATE deported_players
SET libertybans_punishment_id = NULL
WHERE libertybans_punishment_id IS NOT NULL
  AND libertybans_punishment_id <= 0;

-- 3. Tighten the columns that must never be NULL, and document the ones where NULL is meaningful.
UPDATE deported_players
SET online = FALSE
WHERE online IS NULL;

UPDATE deported_players
SET created_at = CURRENT_TIMESTAMP
WHERE created_at IS NULL;

ALTER TABLE deported_players
    MODIFY COLUMN time_to_release BIGINT NULL COMMENT 'Epoch millis of release. NULL means permanent.',
    MODIFY COLUMN libertybans_punishment_id BIGINT NULL COMMENT 'LibertyBans mute id. NULL means none was created.',
    MODIFY COLUMN online BOOLEAN NOT NULL DEFAULT FALSE,
    MODIFY COLUMN created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP;

-- 4. Index the expiry column: the expiration task scans for due releases, and loadAll grows without
--    bound because permanent deportations are never removed automatically.
SET @deportation_has_release_index = (SELECT COUNT(*)
                                      FROM information_schema.STATISTICS
                                      WHERE TABLE_SCHEMA = DATABASE()
                                        AND TABLE_NAME = 'deported_players'
                                        AND INDEX_NAME = 'idx_deported_players_time_to_release');

SET @deportation_add_release_index = IF(@deportation_has_release_index > 0,
                                        'DO 0',
                                        'CREATE INDEX idx_deported_players_time_to_release ON deported_players (time_to_release)');

PREPARE deportation_add_release_index FROM @deportation_add_release_index;
EXECUTE deportation_add_release_index;
DEALLOCATE PREPARE deportation_add_release_index;
