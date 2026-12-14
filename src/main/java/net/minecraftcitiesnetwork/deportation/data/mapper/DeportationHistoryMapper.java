package net.minecraftcitiesnetwork.deportation.data.mapper;

import net.minecraftcitiesnetwork.deportation.data.DeportationHistoryEntry;
import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import net.minecraftcitiesnetwork.deportation.data.HistoryEventType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * Statements against the append-only {@code deportation_history} audit table, which is never pruned. The SQL
 * lives on the vendor sub-interface.
 */
public interface DeportationHistoryMapper {

    /**
     * Appends one audit row, in the session of the change it describes. The database stamps the time, because its
     * clock is the one every server writing here shares.
     *
     * @param row          the deportation as it stands after the change, or stood before it was lifted
     * @param operatorUuid who did it, or {@code null} for the console and for an expiry
     */
    int insert(@NotNull DeportedPlayer row, @NotNull HistoryEventType eventType, @Nullable UUID operatorUuid);

    /**
     * @param limit at least 1
     * @return the newest rows first; rows of the same second in the reverse order of their insertion
     */
    @NotNull List<DeportationHistoryEntry> selectByUuid(@NotNull UUID uuid,
                                                        int limit);
}
