package net.minecraftcitiesnetwork.deportation.data.maria;

import net.minecraftcitiesnetwork.deportation.data.DeportationHistoryEntry;
import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.data.HistoryEventType;
import net.minecraftcitiesnetwork.deportation.data.mapper.DeportationHistoryMapper;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.type.JdbcType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The MariaDB statements behind {@link DeportationHistoryMapper}. */
public interface MariaDeportationHistoryMapper extends DeportationHistoryMapper {

    @Override
    @Insert("""
            INSERT INTO deportation_history
                (uuid, player_name, reason, event_type, operator_uuid, release_at)
            VALUES (#{row.uuid},
                    #{row.playerName,jdbcType=VARCHAR},
                    #{row.reason},
                    #{eventType},
                    #{operatorUuid,jdbcType=VARCHAR},
                    #{row.releaseAt,jdbcType=BIGINT})
            """)
    int insert(@Param("row") @NotNull DeportedPlayer row,
               @Param("eventType") @NotNull HistoryEventType eventType,
               @Param("operatorUuid") @Nullable UUID operatorUuid);

    @Override
    @Select("""
            SELECT reason,
                   event_type,
                   operator_uuid,
                   UNIX_TIMESTAMP(occurred_at) * 1000 AS occurred_at_millis
            FROM deportation_history
            WHERE uuid = #{uuid}
            ORDER BY occurred_at DESC, id DESC
            LIMIT #{limit}
            """)
    @ConstructorArgs({
            // In the order of DeportationHistoryEntry's components.
            @Arg(column = "reason", javaType = String.class),
            @Arg(column = "event_type", javaType = HistoryEventType.class),
            @Arg(column = "operator_uuid", javaType = UUID.class),
            // Converted by the database: it stamped the column in its own time zone, which the driver
            // would misread as the game server's.
            @Arg(column = "occurred_at_millis", javaType = Instant.class, jdbcType = JdbcType.BIGINT)
    })
    @NotNull List<DeportationHistoryEntry> selectByUuid(@Param("uuid") @NotNull UUID uuid,
                                                        @Param("limit") int limit);
}
