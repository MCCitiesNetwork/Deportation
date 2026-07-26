package net.minecraftcitiesnetwork.deportation.data.mapper;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Statements against the {@code deported_players} state table, as MariaDB SQL.
 *
 * <p>Timestamps cross this boundary in the representation the column actually uses, so nothing has
 * to guess: {@code releaseAtMillis} is epoch millis because {@code time_to_release} is a
 * {@code BIGINT}, while {@code createdAt} is an {@link Instant} because {@code created_at} is a
 * {@code TIMESTAMP}. Reads convert both back to {@link Instant}.
 *
 * <p>Every nullable column is boxed in both the {@code @Arg} {@code javaType} and the record it
 * builds ({@code Long}, not {@code long}). A primitive there turns SQL NULL into {@code 0}, and a
 * {@code release_at} of 0 reads as "expired on 1 January 1970" — the whole reason the V2 migration
 * exists.
 */
public interface DeportedPlayerMapper {

    /**
     * The uuid column is {@code VARCHAR(36)} free text as far as the engine is concerned, so a
     * hand-edited or truncated value is possible. Filtering here rather than throwing from the type
     * handler keeps one bad row from aborting the whole cache load; {@link #selectMalformedUuids()}
     * reports what was skipped.
     */
    String UUID_PATTERN =
            "'^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$'";

    /**
     * @return every row with a parseable uuid, in no particular order
     */
    @Select("""
            SELECT uuid,
                   player_name,
                   COALESCE(reason, '') AS reason,
                   CASE WHEN time_to_release > 0 THEN time_to_release END AS time_to_release,
                   CASE WHEN libertybans_punishment_id > 0 THEN libertybans_punishment_id END
                       AS libertybans_punishment_id,
                   COALESCE(created_at, CURRENT_TIMESTAMP) AS created_at
            FROM deported_players
            WHERE uuid REGEXP""" + " " + UUID_PATTERN)
    @ConstructorArgs({
            // Order must match DeportedPlayer's canonical constructor exactly.
            @Arg(column = "uuid", javaType = UUID.class, id = true),
            @Arg(column = "player_name", javaType = String.class,
                    typeHandler = TypeHandlers.PlayerNameTypeHandler.class),
            @Arg(column = "reason", javaType = String.class),
            // Boxed Instant over a BIGINT of epoch millis; NULL stays NULL, meaning permanent.
            @Arg(column = "time_to_release", javaType = Instant.class,
                    typeHandler = TypeHandlers.EpochMillisInstantTypeHandler.class),
            // Boxed: NULL means no LibertyBans mute was created, which is not the same as id 0.
            @Arg(column = "libertybans_punishment_id", javaType = Long.class),
            @Arg(column = "created_at", javaType = Instant.class)
    })
    @NotNull List<DeportedPlayer> selectAll();

    /**
     * @return the raw {@code uuid} values that {@link #selectAll()} skipped, for logging. Empty in
     *         every healthy deployment.
     */
    @Select("""
            SELECT uuid
            FROM deported_players
            WHERE uuid NOT REGEXP""" + " " + UUID_PATTERN)
    @NotNull List<String> selectMalformedUuids();

    /**
     * Inserts or updates one row, keyed on the {@code uuid} primary key.
     *
     * <p>{@code ON DUPLICATE KEY UPDATE} makes this a genuine upsert, so re-deporting an
     * already-deported player is one statement; deleting first and inserting after is neither
     * necessary nor safe. {@code created_at} is deliberately absent from the update list: an
     * amendment must not move the original deportation date.
     *
     * <p>{@code VALUES(col)} is deprecated in MariaDB 10.3.3+ and MySQL 8.0.20+ in favour of a row
     * alias, but is still supported by both and works on the older servers this plugin has always
     * targeted. Kept for that reason.
     *
     * @param uuid            player id, the primary key
     * @param playerName      last known name
     * @param reason          staff-supplied reason
     * @param releaseAtMillis epoch millis of release, or {@code null} for permanent
     * @param punishmentId    LibertyBans mute id, or {@code null} if none was created
     * @param createdAt       creation timestamp, applied on insert only
     * @return the number of affected rows (2 for an update under
     *         {@code ON DUPLICATE KEY UPDATE}, 1 for an insert, 0 if an update changed nothing)
     */
    @Insert("""
            INSERT INTO deported_players
                (uuid, player_name, reason, time_to_release, libertybans_punishment_id, created_at)
            VALUES (#{uuid},
                    #{playerName},
                    #{reason},
                    #{releaseAtMillis,jdbcType=BIGINT},
                    #{punishmentId,jdbcType=BIGINT},
                    #{createdAt})
            ON DUPLICATE KEY UPDATE
                player_name = VALUES(player_name),
                reason = VALUES(reason),
                time_to_release = VALUES(time_to_release),
                libertybans_punishment_id = VALUES(libertybans_punishment_id)
            """)
    int upsert(@Param("uuid") @NotNull UUID uuid,
               @Param("playerName") @NotNull String playerName,
               @Param("reason") @NotNull String reason,
               @Param("releaseAtMillis") @Nullable Long releaseAtMillis,
               @Param("punishmentId") @Nullable Long punishmentId,
               @Param("createdAt") @NotNull Instant createdAt);

    /**
     * @param uuid player to remove
     * @return the number of rows deleted: 1 normally, 0 when the player was not deported
     */
    @Delete("""
            DELETE FROM deported_players
            WHERE uuid = #{uuid}
            """)
    int deleteByUuid(@Param("uuid") @NotNull UUID uuid);
}
