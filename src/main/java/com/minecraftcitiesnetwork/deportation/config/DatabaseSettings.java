package com.minecraftcitiesnetwork.deportation.config;

import org.jetbrains.annotations.NotNull;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.objectmapping.meta.Setting;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The {@code database:} section of {@code config.yml}. Invalid values are clamped, as in
 * {@link DeportationSettings}.
 *
 * <p>The driver is MariaDB Connector/J. Configuration written for MySQL's driver uses option names that it ignores
 * ({@code characterEncoding}) or reads differently: {@code useSSL=true} used to mean "encrypt without verifying the
 * certificate", and here means {@code sslMode=verify-full}, which cannot connect without a truststore.
 * {@link #modernizeArguments(String)} translates them.
 *
 * @param arguments JDBC options, either empty or with their leading {@code ?}
 */
@ConfigSerializable
public record DatabaseSettings(@Setting("hostname") @NotNull String hostname,
                               @Setting("port") int port,
                               @Setting("database") @NotNull String database,
                               @Setting("username") @NotNull String username,
                               @Setting("password") @NotNull String password,
                               @Setting("arguments") @NotNull String arguments) {

    // The same as in the shipped config.yml, which DatabaseSettingsTest checks.
    public static final String DEFAULT_HOSTNAME = "localhost";
    public static final int DEFAULT_PORT = 3306;
    public static final String DEFAULT_DATABASE = "deportation";
    public static final String DEFAULT_USERNAME = "root";
    public static final String DEFAULT_PASSWORD = "";

    /** Encrypted, but the certificate is not verified: {@code verify-full} needs a truststore. */
    public static final String DEFAULT_ARGUMENTS = "?sslMode=trust";

    private static final int MAX_PORT = 65535;

    public DatabaseSettings {
        if (hostname == null || hostname.isBlank()) {
            hostname = DEFAULT_HOSTNAME;
        } else {
            hostname = hostname.trim();
        }
        // An absent number is read as 0.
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
        // Empty is a legitimate choice, so only a missing value takes the default.
        if (arguments == null) {
            arguments = DEFAULT_ARGUMENTS;
        } else {
            arguments = arguments.trim();
            if (!arguments.isEmpty() && !arguments.startsWith("?")) {
                arguments = "?" + arguments;
            }
        }
    }

    public static @NotNull DatabaseSettings defaults() {
        return new DatabaseSettings(DEFAULT_HOSTNAME, DEFAULT_PORT, DEFAULT_DATABASE,
                DEFAULT_USERNAME, DEFAULT_PASSWORD, DEFAULT_ARGUMENTS);
    }

    public @NotNull String jdbcUrl() {
        return "jdbc:mariadb://" + this.hostname + ':' + this.port + '/' + this.database + this.arguments;
    }

    /** Whether {@link #arguments()} has an option that only MySQL's driver understands as it was meant. */
    public boolean hasLegacyMySqlArguments() {
        return !modernizeArguments(this.arguments).equals(this.arguments);
    }

    /** JDBC options as they may appear in a log: a truststore's password is an option too. */
    static @NotNull String withoutPasswords(@NotNull String arguments) {
        return arguments.replaceAll("(?i)(password=)[^&]*", "$1<redacted>");
    }

    /** Translates MySQL Connector/J options into what they meant there, and passes all others through. */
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
                    // MariaDB's driver is always utf8mb4.
                }
                case "usessl" -> kept.add("sslMode=" + (isTruthy(value) ? "trust" : "disable"));
                case "trustcertificatekeystoreurl" -> kept.add("trustStore=" + value);
                case "trustcertificatekeystorepassword" -> kept.add("trustStorePassword=" + value);
                default -> kept.add(pair);
            }
        }
        return kept.isEmpty() ? "" : "?" + String.join("&", kept);
    }

    private static boolean isTruthy(@NotNull String value) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "false", "0", "no", "off", "disable", "disabled" -> false;
            // Includes no value at all, which is MySQL's shorthand for enabling it.
            default -> true;
        };
    }

    /** Without passwords, because this ends up in log lines and exception messages. */
    @Override
    public @NotNull String toString() {
        return "DatabaseSettings[hostname=" + this.hostname
                + ", port=" + this.port
                + ", database=" + this.database
                + ", username=" + this.username
                + ", password=" + (this.password.isEmpty() ? "<empty>" : "<redacted>")
                + ", arguments=" + withoutPasswords(this.arguments) + ']';
    }
}
