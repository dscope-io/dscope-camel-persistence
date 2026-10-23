package io.dscope.camel.persistence.jdbc;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/** Independent READ COMMITTED transaction; callers must supply an independently leased connection. */
public final class JdbcUnitOfWork {
    @FunctionalInterface public interface Connections { Connection get() throws SQLException; }
    @FunctionalInterface public interface Work<T> { T run(Connection connection) throws SQLException; }
    private final Connections connections;
    public JdbcUnitOfWork(Connections connections) { this.connections=Objects.requireNonNull(connections); }
    public <T> T execute(Work<T> work) throws SQLException {
        try(Connection connection=connections.get()) {
            connection.setAutoCommit(false);
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            try {T result=work.run(connection);connection.commit();return result;}
            catch(SQLException | RuntimeException | Error failed) {
                try {connection.rollback();} catch(SQLException rollback) {failed.addSuppressed(rollback);}
                throw failed;
            }
        }
    }
}
