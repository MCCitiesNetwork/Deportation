package net.minecraftcitiesnetwork.deportation.data;

import net.minecraftcitiesnetwork.deportation.data.mapper.DeportationHistoryMapper;
import net.minecraftcitiesnetwork.deportation.data.mapper.DeportedPlayerMapper;
import org.apache.ibatis.session.SqlSession;
import org.jetbrains.annotations.NotNull;

/**
 * One MyBatis session plus typed accessors for every mapper, so no caller ever needs
 * {@code session().getMapper(SomeMapper.class)} and no caller has to know which mapper interfaces
 * the configuration was built with.
 *
 * <p>Close exactly once, via try-with-resources on this wrapper alone. Do not additionally close
 * {@link #session()}: {@code close()} here already closes it, and closing an unclosed transactional
 * session rolls it back — which is precisely the behaviour the atomic repository methods depend on.
 */
public interface SqlSessionWrapper extends AutoCloseable {

    /**
     * @return the underlying session, for {@code commit()} only. Prefer the mapper accessors below
     *         for everything else.
     */
    @NotNull SqlSession session();

    /**
     * @return the mapper for the {@code deported_players} state table
     */
    @NotNull DeportedPlayerMapper deportedPlayers();

    /**
     * @return the mapper for the append-only {@code deportation_history} audit table
     */
    @NotNull DeportationHistoryMapper history();

    /**
     * Closes the session, rolling back any uncommitted work.
     */
    @Override
    void close();
}
