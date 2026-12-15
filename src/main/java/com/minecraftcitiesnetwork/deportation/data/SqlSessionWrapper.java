package com.minecraftcitiesnetwork.deportation.data;

import com.minecraftcitiesnetwork.deportation.data.mapper.DeportationHistoryMapper;
import com.minecraftcitiesnetwork.deportation.data.mapper.DeportedPlayerMapper;
import org.apache.ibatis.session.SqlSession;
import org.jetbrains.annotations.NotNull;

/** One session with the mappers it serves. Closing it without a commit rolls it back. */
public interface SqlSessionWrapper extends AutoCloseable {

    /** For {@code commit()} only. */
    @NotNull SqlSession session();

    @NotNull DeportedPlayerMapper deportedPlayers();

    @NotNull DeportationHistoryMapper history();

    @Override
    void close();
}
