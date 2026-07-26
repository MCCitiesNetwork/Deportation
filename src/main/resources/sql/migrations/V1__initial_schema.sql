-- V1: baseline schema.
--
-- This is deliberately the table as it existed BEFORE versioned migrations were introduced, so
-- that an existing production deployment (which has the table but no version row) is migrated
-- rather than treated as a fresh install. CREATE TABLE IF NOT EXISTS makes V1 a no-op there and
-- a real creation on a clean database; V2 then applies the same tightening to both.
--
-- time_to_release and libertybans_punishment_id are nullable here to match the legacy DDL exactly.
-- V2 documents NULL as the one true representation of permanent/absent and clears legacy
-- -1 and 0 sentinels.

CREATE TABLE IF NOT EXISTS deported_players
(
    uuid                      VARCHAR(36) NOT NULL PRIMARY KEY,
    reason                    TEXT        NOT NULL,
    time_to_release           BIGINT      NULL,
    libertybans_punishment_id BIGINT      NULL,
    online                    BOOLEAN     DEFAULT FALSE,
    created_at                TIMESTAMP   DEFAULT CURRENT_TIMESTAMP
);
