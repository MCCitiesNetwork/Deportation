package net.minecraftcitiesnetwork.deportation.data.mapper;

import net.minecraftcitiesnetwork.deportation.data.DeportedPlayer;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

/**
 * MyBatis type handlers for the column representations this schema uses.
 *
 * <p>They live beside the mappers that name them in {@code @Arg(typeHandler = ...)} rather than
 * beside the engine that registers them. Housing them with the engine made the mapper package
 * depend on the engine package while the engine package already depended on the mappers - a cycle
 * with no purpose, since nothing here is engine-specific beyond the column types themselves.
 */
public final class TypeHandlers {

    private TypeHandlers() {
        throw new AssertionError("Utility class");
    }

    /**
     * Maps {@link UUID} to the {@code VARCHAR(36)} dashed text form used by {@code uuid},
     * {@code operator_uuid} and every uuid parameter.
     *
     * <p>MyBatis ships no UUID handler, and the columns predate this migration as {@code VARCHAR(36)}
     * — so this is the string form, not realty's {@code BINARY(16)} form. Nested here rather than in
     * its own file because {@link MariaDatabase} is what registers it.
     */
    @MappedTypes(UUID.class)
    public static final class UuidAsStringTypeHandler extends BaseTypeHandler<UUID> {

        @Override
        public void setNonNullParameter(@NotNull PreparedStatement ps, int i, @NotNull UUID parameter,
                                        @Nullable JdbcType jdbcType) throws SQLException {
            ps.setString(i, parameter.toString());
        }

        @Override
        public @Nullable UUID getNullableResult(@NotNull ResultSet rs, @NotNull String columnName)
                throws SQLException {
            return parse(rs.getString(columnName), columnName);
        }

        @Override
        public @Nullable UUID getNullableResult(@NotNull ResultSet rs, int columnIndex)
                throws SQLException {
            return parse(rs.getString(columnIndex), "#" + columnIndex);
        }

        @Override
        public @Nullable UUID getNullableResult(@NotNull CallableStatement cs, int columnIndex)
                throws SQLException {
            return parse(cs.getString(columnIndex), "#" + columnIndex);
        }

        /**
         * Reports an unparseable value as a {@link SQLException} naming the column, rather than
         * letting {@link IllegalArgumentException} escape from deep inside MyBatis' result mapping
         * with no context.
         */
        private static @Nullable UUID parse(@Nullable String raw, @NotNull String column)
                throws SQLException {
            if (raw == null) {
                return null;
            }
            try {
                return UUID.fromString(raw);
            } catch (IllegalArgumentException ex) {
                throw new SQLException("Column " + column + " is not a parseable uuid: " + raw, ex);
            }
        }
    }

    /**
     * Maps {@link Instant} to a {@code BIGINT} of epoch milliseconds, for {@code time_to_release} and
     * {@code deportation_history.release_at}.
     *
     * <p>Applied only where a mapper names it explicitly via {@code @Arg(typeHandler = ...)} or
     * {@code #{param,typeHandler=...}}; {@code Instant} stays bound to MyBatis' built-in
     * {@code InstantTypeHandler} (a real {@code TIMESTAMP}) everywhere else, which is what
     * {@code created_at} and {@code occurred_at} need.
     *
     * <p>A pure representation converter. Sanitising legacy {@code 0} and {@code -1} sentinels is the
     * SELECT's job, so that the guard is visible in the SQL next to the column it protects.
     */
    public static final class EpochMillisInstantTypeHandler extends BaseTypeHandler<Instant> {

        @Override
        public void setNonNullParameter(@NotNull PreparedStatement ps, int i, @NotNull Instant parameter,
                                        @Nullable JdbcType jdbcType) throws SQLException {
            ps.setLong(i, parameter.toEpochMilli());
        }

        @Override
        public @Nullable Instant getNullableResult(@NotNull ResultSet rs, @NotNull String columnName)
                throws SQLException {
            long millis = rs.getLong(columnName);
            return rs.wasNull() ? null : Instant.ofEpochMilli(millis);
        }

        @Override
        public @Nullable Instant getNullableResult(@NotNull ResultSet rs, int columnIndex)
                throws SQLException {
            long millis = rs.getLong(columnIndex);
            return rs.wasNull() ? null : Instant.ofEpochMilli(millis);
        }

        @Override
        public @Nullable Instant getNullableResult(@NotNull CallableStatement cs, int columnIndex)
                throws SQLException {
            long millis = cs.getLong(columnIndex);
            return cs.wasNull() ? null : Instant.ofEpochMilli(millis);
        }
    }

    /**
     * Reads a nullable {@code player_name} column, substituting {@link DeportedPlayer#UNKNOWN_NAME}
     * for NULL and for blank.
     *
     * <p>Exists so the placeholder is defined once, in Java, instead of being duplicated as a
     * {@code COALESCE(player_name, 'Unknown')} literal in every SELECT that could drift away from the
     * constant. Rows written before V2 added the column have no name to recover, and there is no
     * in-database source to backfill from.
     *
     * <p>Read-only in practice: writes always pass a non-null name.
     */
    public static final class PlayerNameTypeHandler extends BaseTypeHandler<String> {

        @Override
        public void setNonNullParameter(@NotNull PreparedStatement ps, int i, @NotNull String parameter,
                                        @Nullable JdbcType jdbcType) throws SQLException {
            ps.setString(i, parameter);
        }

        @Override
        public @NotNull String getNullableResult(@NotNull ResultSet rs, @NotNull String columnName)
                throws SQLException {
            return orUnknown(rs.getString(columnName));
        }

        @Override
        public @NotNull String getNullableResult(@NotNull ResultSet rs, int columnIndex)
                throws SQLException {
            return orUnknown(rs.getString(columnIndex));
        }

        @Override
        public @NotNull String getNullableResult(@NotNull CallableStatement cs, int columnIndex)
                throws SQLException {
            return orUnknown(cs.getString(columnIndex));
        }

        private static @NotNull String orUnknown(@Nullable String raw) {
            return raw == null || raw.isBlank() ? DeportedPlayer.UNKNOWN_NAME : raw;
        }
    }
}
