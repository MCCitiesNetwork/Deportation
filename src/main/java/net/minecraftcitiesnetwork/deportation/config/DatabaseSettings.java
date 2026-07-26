package net.minecraftcitiesnetwork.deportation.config;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.objectmapping.meta.Setting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * An immutable snapshot of the {@code database:} section of {@code config.yml}.
 *
 * <p>Published through an {@link java.util.concurrent.atomic.AtomicReference} by
 * {@link ConfigManager#databaseSettings()}, so a reload is a single atomic reference swap. The
 * persistence layer consumes {@link #jdbcUrl()}, {@link #username()} and {@link #password()}.
 *
 * <h2>Why structured keys rather than one opaque URL</h2>
 * realty stores a single {@code url} string. This plugin deliberately keeps {@code hostname},
 * {@code port}, {@code database}, {@code username}, {@code password} and {@code arguments} as
 * separate keys, because operator configs in the field already have them that way. Collapsing them
 * into one URL would silently discard every existing deployment's database configuration.
 *
 * <h2>The driver changed, so the option spellings changed</h2>
 * The connection is made by MariaDB Connector/J, not MySQL Connector/J. The two accept different
 * option names, and the overlap is actively dangerous:
 * <ul>
 *   <li>{@code characterEncoding} does not exist in Connector/J 3.x at all. It lands in the driver's
 *       {@code nonMappedOptions} bag and is ignored. It is also unnecessary: the driver
 *       unconditionally issues {@code SET NAMES utf8mb4} on connect, and {@code connectionCollation}
 *       (its replacement) only accepts {@code utf8mb4_*} collations.</li>
 *   <li>{@code useSSL} is a MySQL spelling. Connector/J 3.x accepts it as a <em>deprecated alias</em>
 *       for {@code sslMode} - and maps {@code useSSL=true} to {@code sslMode=VERIFY_FULL}, not to
 *       "encrypt without verifying". A config carried over verbatim from the MySQL driver therefore
 *       goes from "encrypted, certificate unverified" to "full certificate and hostname
 *       verification", which fails to connect at all without a CA truststore.</li>
 * </ul>
 * {@link #DEFAULT_ARGUMENTS} is therefore {@code ?sslMode=trust}: the MariaDB spelling of exactly
 * the behaviour the old {@code useSSL=true} default used to produce under the MySQL driver
 * (encrypted, certificate not verified). {@link #modernizeArguments(String)} performs that
 * translation for a config being migrated off the old {@code mysql:} section, so an upgrade does not
 * break a working database connection.
 *
 * <p>Invalid values are clamped in the compact constructor rather than rejected - see
 * {@link DeportationSettings} for the reasoning.
 */
@ConfigSerializable
public record DatabaseSettings(@Setting("hostname") @NotNull String hostname,
                               @Setting("port") int port,
                               @Setting("database") @NotNull String database,
                               @Setting("username") @NotNull String username,
                               @Setting("password") @NotNull String password,
                               @Setting("arguments") @NotNull String arguments) {

    /** MUST match {@code database.hostname} in the shipped {@code config.yml}. */
    public static final String DEFAULT_HOSTNAME = "localhost";

    /** MUST match {@code database.port} in the shipped {@code config.yml}. */
    public static final int DEFAULT_PORT = 3306;

    /** MUST match {@code database.database} in the shipped {@code config.yml}. */
    public static final String DEFAULT_DATABASE = "deportation";

    /** MUST match {@code database.username} in the shipped {@code config.yml}. */
    public static final String DEFAULT_USERNAME = "root";

    /** MUST match {@code database.password} in the shipped {@code config.yml}. */
    public static final String DEFAULT_PASSWORD = "";

    /**
     * MUST match {@code database.arguments} in the shipped {@code config.yml}.
     *
     * <p>{@code trust} is MariaDB Connector/J's name for "use TLS but do not verify the server
     * certificate". It is the direct equivalent of the previous MySQL-driver default
     * {@code useSSL=true}, and is chosen so that upgrading the driver does not change the
     * connection's security properties. {@code verify-full} is the hardened setting; it needs a CA
     * truststore, so it cannot be the shipped default without breaking every existing install.
     */
    public static final String DEFAULT_ARGUMENTS = "?sslMode=trust";

    /** The JDBC scheme. {@code mariadb}, not {@code mysql} - the driver is registered under it. */
    private static final String JDBC_PREFIX = "jdbc:mariadb://";

    private static final int MAX_PORT = 65535;

    public DatabaseSettings {
        if (hostname == null || hostname.isBlank()) {
            hostname = DEFAULT_HOSTNAME;
        } else {
            hostname = hostname.trim();
        }
        // 0 is what an absent int deserializes to, and a port outside 1-65535 cannot be connected
        // to at all, so neither can reach the driver.
        if (port <= 0 || port > MAX_PORT) {
            port = DEFAULT_PORT;
        }
        if (database == null || database.isBlank()) {
            database = DEFAULT_DATABASE;
        } else {
            database = database.trim();
        }
        if (username == null || username.isBlank()) {
            username = DEFAULT_USERNAME;
        }
        if (password == null) {
            password = DEFAULT_PASSWORD;
        }
        // An explicitly empty `arguments` is a legitimate operator choice (no extra JDBC options),
        // so only a missing value falls back to the default.
        if (arguments == null) {
            arguments = DEFAULT_ARGUMENTS;
        } else {
            arguments = arguments.trim();
        }
    }

    /** Every shipped default, for the case where the bundled {@code config.yml} cannot be read. */
    public static @NotNull DatabaseSettings defaults() {
        return new DatabaseSettings(DEFAULT_HOSTNAME, DEFAULT_PORT, DEFAULT_DATABASE,
                DEFAULT_USERNAME, DEFAULT_PASSWORD, DEFAULT_ARGUMENTS);
    }

    /**
     * The JDBC URL to hand to {@code org.mariadb.jdbc.Driver}.
     *
     * <p>{@link #arguments()} is appended verbatim. A leading {@code ?} is added if the operator
     * omitted it, so both {@code "?sslMode=trust"} and {@code "sslMode=trust"} work.
     */
    public @NotNull String jdbcUrl() {
        StringBuilder url = new StringBuilder(JDBC_PREFIX)
                .append(this.hostname)
                .append(':')
                .append(this.port)
                .append('/')
                .append(this.database);
        if (!this.arguments.isEmpty()) {
            if (this.arguments.charAt(0) != '?') {
                url.append('?');
            }
            url.append(this.arguments);
        }
        return url.toString();
    }

    /**
     * Whether {@link #arguments()} contains an option name that only the MySQL driver understands.
     *
     * <p>{@code ConfigManager} logs a warning when this is true for a hand-written
     * {@code database.arguments}, because the option is either silently ignored
     * ({@code characterEncoding}, {@code useUnicode}) or means something materially different from
     * what the operator intended ({@code useSSL}).
     *
     * <p>Answered by asking {@link #modernizeArguments(String)} whether it would change anything,
     * rather than by a second hand-maintained list of option names. A separate list drifts: it is
     * what let {@code useUnicode} be translated but never reported.
     */
    public boolean hasLegacyMySqlArguments() {
        // Compared against the canonical leading-'?' form, because modernizeArguments always emits
        // one. Without this, `arguments: sslMode=trust` would be reported as a MySQL spelling purely
        // for the missing question mark that jdbcUrl() already supplies for itself.
        String canonical = this.arguments.isEmpty() || this.arguments.startsWith("?")
                ? this.arguments
                : "?" + this.arguments;
        return !modernizeArguments(this.arguments).equals(canonical);
    }

    /** This snapshot with {@link #modernizeArguments(String)} applied to {@link #arguments()}. */
    public @NotNull DatabaseSettings modernized() {
        String updated = modernizeArguments(this.arguments);
        if (updated.equals(this.arguments)) {
            return this;
        }
        return new DatabaseSettings(this.hostname, this.port, this.database, this.username,
                this.password, updated);
    }

    /**
     * Translates a MySQL-Connector/J argument string into the MariaDB Connector/J equivalent.
     *
     * <p>Applied when migrating a legacy {@code mysql:} section. Unrecognised options are passed
     * through untouched - the goal is to fix the spellings that changed meaning, not to whitelist
     * the driver's option set.
     *
     * <ul>
     *   <li>{@code characterEncoding} is dropped: it does not exist in Connector/J 3.x, which is
     *       always utf8mb4.</li>
     *   <li>{@code useSSL=true} becomes {@code sslMode=trust} - what it used to mean - rather than
     *       the {@code sslMode=VERIFY_FULL} the driver would otherwise infer from it.</li>
     *   <li>{@code useSSL=false} becomes {@code sslMode=disable}.</li>
     *   <li>{@code trustCertificateKeyStoreUrl} / {@code ...Password} become {@code trustStore} /
     *       {@code trustStorePassword}, the MariaDB names for the same files.</li>
     * </ul>
     */
    public static @NotNull String modernizeArguments(@NotNull String arguments) {
        String body = arguments.startsWith("?") ? arguments.substring(1) : arguments;
        if (body.isBlank()) {
            return arguments;
        }
        List<String> kept = new ArrayList<>();
        for (String pair : body.split("&")) {
            if (pair.isBlank()) {
                continue;
            }
            int split = pair.indexOf('=');
            String name = split < 0 ? pair : pair.substring(0, split);
            String value = split < 0 ? "" : pair.substring(split + 1);
            switch (name.toLowerCase(Locale.ROOT)) {
                case "characterencoding", "useunicode" -> {
                    // No-ops under Connector/J 3.x; carrying them over only adds noise to the URL.
                }
                case "usessl" -> kept.add("sslMode=" + (isTruthy(value) ? "trust" : "disable"));
                case "trustcertificatekeystoreurl" -> kept.add("trustStore=" + value);
                case "trustcertificatekeystorepassword" -> kept.add("trustStorePassword=" + value);
                default -> kept.add(pair);
            }
        }
        if (kept.isEmpty()) {
            return "";
        }
        return "?" + String.join("&", kept);
    }

    private static boolean isTruthy(@Nullable String value) {
        if (value == null || value.isBlank()) {
            // `useSSL` with no value was MySQL's shorthand for enabling it.
            return true;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "false", "0", "no", "off", "disable", "disabled" -> false;
            default -> true;
        };
    }

    /**
     * Redacts {@link #password()}.
     *
     * <p>The record's generated {@code toString} would print the database password, and this record
     * is exactly the kind of object that ends up interpolated into a startup log line or an
     * exception message. Overriding it means the password cannot leak that way by accident.
     */
    @Override
    public @NotNull String toString() {
        return "DatabaseSettings[hostname=" + this.hostname
                + ", port=" + this.port
                + ", database=" + this.database
                + ", username=" + this.username
                + ", password=" + (this.password.isEmpty() ? "<empty>" : "<redacted>")
                + ", arguments=" + this.arguments + ']';
    }
}
