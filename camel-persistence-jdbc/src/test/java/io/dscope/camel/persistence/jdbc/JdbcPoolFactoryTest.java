package io.dscope.camel.persistence.jdbc;

import java.io.PrintWriter;
import java.sql.*;
import java.util.UUID;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JdbcPoolFactoryTest {
    private static JdbcPoolFactory.Settings settings() {
        return new JdbcPoolFactory.Settings(2,0,2000,1000,600000,120000,60000);
    }
    private static final class Source implements DataSource, AutoCloseable {
        final String url="jdbc:derby:memory:pool_"+UUID.randomUUID().toString().replace("-","")+";create=true";
        boolean closed;
        public Connection getConnection() throws SQLException { return DriverManager.getConnection(url); }
        public Connection getConnection(String user,String password) throws SQLException { return getConnection(); }
        public PrintWriter getLogWriter(){return null;}
        public void setLogWriter(PrintWriter writer){}
        public int getLoginTimeout(){return 0;}
        public void setLoginTimeout(int timeout){}
        public Logger getParentLogger(){return Logger.getGlobal();}
        public <T>T unwrap(Class<T> type) throws SQLException {throw new SQLFeatureNotSupportedException();}
        public boolean isWrapperFor(Class<?> type){return false;}
        public void close(){closed=true;}
    }
    @Test void settingsAreValidatedBeforeAllocatingResources() {
        assertThrows(IllegalArgumentException.class,()->new JdbcPoolFactory.Settings(0,0,2000,1000,600000,120000,60000));
        assertThrows(IllegalArgumentException.class,()->new JdbcPoolFactory.Settings(1,2,2000,1000,600000,120000,60000));
        assertThrows(IllegalArgumentException.class,()->new JdbcPoolFactory.Settings(2,0,1000,1000,600000,120000,60000));
        assertThrows(IllegalArgumentException.class,()->JdbcPoolFactory.create("secret?password=x",new Source(),settings()));
    }
    @Test void poolsAreIndependentResetTransactionsAndDoNotOwnExternalSource() throws Exception {
        Source source=new Source();
        var first=JdbcPoolFactory.create("test-first",source,settings());
        var second=JdbcPoolFactory.create("test-second",source,settings());
        try {
            assertEquals(2,first.getMaximumPoolSize());assertEquals(2000,first.getConnectionTimeout());
            try(Connection c=first.getConnection();var sql=c.createStatement()) {
                sql.execute("CREATE TABLE pool_test (id INT)");
                c.setAutoCommit(false);sql.execute("INSERT INTO pool_test VALUES (1)");
            }
            try(Connection c=first.getConnection();var sql=c.createStatement();var r=sql.executeQuery("SELECT COUNT(*) FROM pool_test")) {
                assertTrue(c.getAutoCommit());assertTrue(r.next());assertEquals(0,r.getInt(1));
            }
            first.close();assertFalse(source.closed);
            assertThrows(SQLException.class,first::getConnection);
            try(Connection c=second.getConnection()) {assertTrue(c.isValid(1));}
        } finally {first.close();second.close();}
        assertFalse(source.closed);
    }
}
