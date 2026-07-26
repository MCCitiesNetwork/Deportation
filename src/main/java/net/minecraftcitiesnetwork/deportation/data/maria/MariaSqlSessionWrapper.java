package net.minecraftcitiesnetwork.deportation.data.maria;

import net.minecraftcitiesnetwork.deportation.data.SqlSessionWrapper;
import net.minecraftcitiesnetwork.deportation.data.mapper.DeportationHistoryMapper;
import net.minecraftcitiesnetwork.deportation.data.mapper.DeportedPlayerMapper;
import org.apache.ibatis.session.SqlSession;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * The MariaDB {@link SqlSessionWrapper}: resolves each mapper against the session so callers never
 * name a mapper interface themselves.
 *
 * <p>Mapper lookups are cheap (MyBatis returns a proxy over the session's already-built
 * configuration), so nothing is cached here.
 */
public record MariaSqlSessionWrapper(@NotNull SqlSession session) implements SqlSessionWrapper {

    public MariaSqlSessionWrapper {
        Objects.requireNonNull(session, "session");
    }

    @Override
    public @NotNull DeportedPlayerMapper deportedPlayers() {
        return this.session.getMapper(DeportedPlayerMapper.class);
    }

    @Override
    public @NotNull DeportationHistoryMapper history() {
        return this.session.getMapper(DeportationHistoryMapper.class);
    }

    @Override
    public void close() {
        // SqlSession.close() rolls back anything uncommitted. That is deliberate and load-bearing:
        // every repository method that returns without reaching commit() relies on it.
        this.session.close();
    }
}
