package io.dscope.camel.persistence.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.util.Objects;
import javax.sql.DataSource;

/** Creates independently owned named pools; never owns/closes the supplied DataSource. */
public final class JdbcPoolFactory {
    private JdbcPoolFactory() {}

    public record Settings(int maximumSize, int minimumIdle, long connectionTimeoutMs,
            long validationTimeoutMs, long maxLifetimeMs, long idleTimeoutMs, long keepaliveMs) {
        public Settings {
            if (maximumSize < 1 || minimumIdle < 0 || minimumIdle > maximumSize
                || connectionTimeoutMs < 250 || validationTimeoutMs < 250
                || validationTimeoutMs >= connectionTimeoutMs
                || maxLifetimeMs < 30000 || idleTimeoutMs < 10000
                || keepaliveMs != 0 && (keepaliveMs < 30000 || keepaliveMs >= maxLifetimeMs))
                throw new IllegalArgumentException("Invalid JDBC pool bounds");
        }
    }

    /** Caller closes the returned pool. Does not execute schema DDL or join caller transactions. */
    public static HikariDataSource create(String name, DataSource source, Settings settings) {
        if (name == null || !name.matches("[A-Za-z0-9._-]{1,80}"))
            throw new IllegalArgumentException("A safe JDBC pool name is required");
        Objects.requireNonNull(source, "source"); Objects.requireNonNull(settings, "settings");
        HikariConfig config = new HikariConfig();
        config.setPoolName(name);
        config.setDataSource(source);
        config.setMaximumPoolSize(settings.maximumSize()); config.setMinimumIdle(settings.minimumIdle());
        config.setConnectionTimeout(settings.connectionTimeoutMs()); config.setValidationTimeout(settings.validationTimeoutMs());
        config.setMaxLifetime(settings.maxLifetimeMs()); config.setIdleTimeout(settings.idleTimeoutMs());
        config.setKeepaliveTime(settings.keepaliveMs());
        config.setInitializationFailTimeout(-1);
        config.setAutoCommit(true);
        return new HikariDataSource(config);
    }
}
