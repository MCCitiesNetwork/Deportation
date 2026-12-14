package net.minecraftcitiesnetwork.deportation.data.maria;

import net.minecraftcitiesnetwork.deportation.data.SqlSessionWrapper;
import net.minecraftcitiesnetwork.deportation.data.mapper.DeportationHistoryMapper;
import net.minecraftcitiesnetwork.deportation.data.mapper.DeportedPlayerMapper;
import org.apache.ibatis.session.SqlSession;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/** The MariaDB {@link SqlSessionWrapper}. */
public record MariaSqlSessionWrapper(@NotNull SqlSession session) implements SqlSessionWrapper {

    public MariaSqlSessionWrapper {
        Objects.requireNonNull(session, "session");
    }

    @Override
    public @NotNull DeportedPlayerMapper deportedPlayers() {
        return this.session.getMapper(MariaDeportedPlayerMapper.class);
    }

    @Override
    public @NotNull DeportationHistoryMapper history() {
        return this.session.getMapper(MariaDeportationHistoryMapper.class);
    }

    @Override
    public void close() {
        this.session.close();
    }
}
