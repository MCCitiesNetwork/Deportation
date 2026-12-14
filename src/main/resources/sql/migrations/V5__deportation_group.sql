-- V5: remember which LuckPerms group each deportation used, so that a release takes the player out of
-- that one even after deportation-group changed in config.yml.
--
-- NULL means "not recorded": the row is from before this version, and deportation-group is used. TEXT,
-- because a name too long for the column must not stop a deportation.
--
-- Re-runnable, like V2 to V4: DDL commits by itself, so a crash can replay this file.

SET @deportation_has_group = (SELECT COUNT(*)
                              FROM information_schema.COLUMNS
                              WHERE TABLE_SCHEMA = DATABASE()
                                AND TABLE_NAME = 'deported_players'
                                AND COLUMN_NAME = 'deportation_group');

SET @deportation_add_group = IF(@deportation_has_group > 0,
                                'DO 0',
                                'ALTER TABLE deported_players ADD COLUMN deportation_group TEXT NULL COMMENT ''LuckPerms group the player was put in. NULL means not recorded.''');

PREPARE deportation_add_group FROM @deportation_add_group;
EXECUTE deportation_add_group;
DEALLOCATE PREPARE deportation_add_group;
