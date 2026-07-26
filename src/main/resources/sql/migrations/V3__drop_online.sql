-- V3: drop the `online` column.
--
-- Why it is going, so nobody adds it back: the column mirrored live server state, and nothing in the
-- plugin ever read it. CheckDeportCommand deliberately consults the live player.isOnline(), and the
-- only writers were the join and quit handlers -- so after an unclean shutdown every row was stranded
-- at online = TRUE forever, with no code path that would ever clear it again. Liveness is Bukkit's to
-- answer, not the database's. The startup resetAllOnline() sweep that papered over this goes with it.
--
-- Every statement here is re-runnable. MySQL and MariaDB implicitly commit DDL, so the migrator's
-- "commit the DDL and the version row together" guarantee is best-effort on these engines: a crash
-- between the ALTER and the version insert leaves the recorded version at 2 and replays this file.
-- The structural change is therefore guarded by an information_schema lookup, in the same
-- SET @sql / PREPARE / EXECUTE / DEALLOCATE style V2 uses, with DO 0 as the no-op branch.

SET @deportation_has_online = (SELECT COUNT(*)
                               FROM information_schema.COLUMNS
                               WHERE TABLE_SCHEMA = DATABASE()
                                 AND TABLE_NAME = 'deported_players'
                                 AND COLUMN_NAME = 'online');

SET @deportation_drop_online = IF(@deportation_has_online > 0,
                                  'ALTER TABLE deported_players DROP COLUMN online',
                                  'DO 0');

PREPARE deportation_drop_online FROM @deportation_drop_online;
EXECUTE deportation_drop_online;
DEALLOCATE PREPARE deportation_drop_online;
