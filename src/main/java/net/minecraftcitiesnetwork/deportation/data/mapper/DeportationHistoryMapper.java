package net.minecraftcitiesnetwork.deportation.data.mapper;

import net.minecraftcitiesnetwork.deportation.data.DeportationHistoryEntry;
import net.minecraftcitiesnetwork.deportation.data.HistoryEventType;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Statements against the append-only {@code deportation_history} audit table, as MariaDB SQL.
 *
 * <p>There is deliberately no UPDATE and no DELETE: rows are immutable and <strong>never
 * pruned</strong>.
 */
public interface DeportationHistoryMapper {

    /**
     * Appends one audit row. Must be called inside the same session as the state change it describes
     * — see {@code DeportationRepository#saveWithHistory}.
     *
     * <p>{@code occurred_at} is omitted so the column's {@code DEFAULT CURRENT_TIMESTAMP} stamps it.
     * The database clock is the one authority every server writing this table shares, so audit
     * ordering does not depend on a game server's clock being right.
     *
     * <p>{@code event_type} binds the enum directly; MyBatis' default enum handling persists
     * {@code name()}, which is why {@link HistoryEventType}'s constant names are part of the on-disk
     * format.
     *
     * @param uuid            the deported player
     * @param playerName      the player's name as known at the time
     * @param reason          the reason as it stood at the time
     * @param eventType       which transition this row records; persisted as {@code name()}
     * @param operatorUuid    the acting staff member, or {@code null} for console / automatic expiry
     * @param releaseAtMillis epoch millis of release as it stood at the time, {@code null} if
     *                        permanent
     * @return the number of rows inserted (always 1)
     */
    @Insert("""
            INSERT INTO deportation_history
                (uuid, player_name, reason, event_type, operator_uuid, release_at)
            VALUES (#{uuid},
                    #{playerName},
                    #{reason},
                    #{eventType},
                    #{operatorUuid,jdbcType=VARCHAR},
                    #{releaseAtMillis,jdbcType=BIGINT})
            """)
    int insert(@Param("uuid") @NotNull UUID uuid,
               @Param("playerName") @NotNull String playerName,
               @Param("reason") @NotNull String reason,
               @Param("eventType") @NotNull HistoryEventType eventType,
               @Param("operatorUuid") @Nullable UUID operatorUuid,
               @Param("releaseAtMillis") @Nullable Long releaseAtMillis);

    /**
     * Ordered by {@code occurred_at} then {@code id}: two rows can share a timestamp to the second
     * (a deport immediately amended, or two events inside one transaction), and the auto-increment id
     * is the only total order available. Without the tiebreak the display order of same-second rows is
     * whatever the engine happens to return.
     *
     * @param uuid  player whose history to read
     * @param limit maximum rows to return; must be at least 1
     * @return the most recent entries first, newest to oldest
     */
    @Select("""
            SELECT id,
                   uuid,
                   player_name,
                   COALESCE(reason, '') AS reason,
                   event_type,
                   operator_uuid,
                   CASE WHEN release_at > 0 THEN release_at END AS release_at,
                   occurred_at
            FROM deportation_history
            WHERE uuid = #{uuid}
            ORDER BY occurred_at DESC, id DESC
            LIMIT #{limit}
            """)
    @ConstructorArgs({
            // Order must match DeportationHistoryEntry's canonical constructor exactly.
            @Arg(column = "id", javaType = long.class, id = true),
            @Arg(column = "uuid", javaType = UUID.class),
            @Arg(column = "player_name", javaType = String.class,
                    typeHandler = TypeHandlers.PlayerNameTypeHandler.class),
            @Arg(column = "reason", javaType = String.class),
            @Arg(column = "event_type", javaType = HistoryEventType.class),
            // Boxed: NULL means the console acted, or an automatic expiry did.
            @Arg(column = "operator_uuid", javaType = UUID.class),
            // Boxed Instant over a BIGINT of epoch millis; NULL means the deportation was permanent.
            @Arg(column = "release_at", javaType = Instant.class,
                    typeHandler = TypeHandlers.EpochMillisInstantTypeHandler.class),
            @Arg(column = "occurred_at", javaType = Instant.class)
    })
    @NotNull List<DeportationHistoryEntry> selectByUuid(@Param("uuid") @NotNull UUID uuid,
                                                        @Param("limit") int limit);
}
