package net.minecraftcitiesnetwork.deportation.data.mapper;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

/** How the mappers store values that MyBatis does not already store the way these columns need. */
public final class TypeHandlers {

    private TypeHandlers() {
    }

    /** A {@link UUID} as the dashed text the {@code VARCHAR(36)} columns hold. MyBatis ships no handler for it. */
    public static final class UuidAsStringTypeHandler extends BaseTypeHandler<UUID> {

        @Override
        public void setNonNullParameter(@NotNull PreparedStatement ps, int i, @NotNull UUID parameter,
                                        @Nullable JdbcType jdbcType) throws SQLException {
            ps.setString(i, parameter.toString());
        }

        @Override
        public @Nullable UUID getNullableResult(@NotNull ResultSet rs, @NotNull String columnName)
                throws SQLException {
            return parse(rs.getString(columnName));
        }

        @Override
        public @Nullable UUID getNullableResult(@NotNull ResultSet rs, int columnIndex)
                throws SQLException {
            return parse(rs.getString(columnIndex));
        }

        @Override
        public @Nullable UUID getNullableResult(@NotNull CallableStatement cs, int columnIndex)
                throws SQLException {
            return parse(cs.getString(columnIndex));
        }

        private static @Nullable UUID parse(@Nullable String raw) {
            return raw == null ? null : UUID.fromString(raw);
        }
    }

    /**
     * An {@link Instant} as a {@code BIGINT} of epoch milliseconds. Only where a statement says
     * {@code jdbcType=BIGINT}; elsewhere an {@code Instant} is a {@code TIMESTAMP}.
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
}
