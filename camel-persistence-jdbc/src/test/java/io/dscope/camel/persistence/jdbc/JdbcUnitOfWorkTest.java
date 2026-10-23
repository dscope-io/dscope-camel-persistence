package io.dscope.camel.persistence.jdbc;

import java.sql.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class JdbcUnitOfWorkTest {
    @Test void commitsSuccessAndRollsBackCheckedRuntimeAndFatalFailures() throws Exception {
        String url="jdbc:derby:memory:unit_"+UUID.randomUUID().toString().replace("-","")+";create=true";
        try(var c=DriverManager.getConnection(url);var s=c.createStatement()){s.execute("CREATE TABLE events (id INT)");}
        var work=new JdbcUnitOfWork(()->DriverManager.getConnection(url));
        work.execute(c->{assertEquals(Connection.TRANSACTION_READ_COMMITTED,c.getTransactionIsolation());
            try(var s=c.createStatement()){s.execute("INSERT INTO events VALUES (1)");}return null;});
        assertThrows(SQLException.class,()->work.execute(c->{try(var s=c.createStatement()){s.execute("INSERT INTO events VALUES (2)");}throw new SQLException("test");}));
        assertThrows(IllegalStateException.class,()->work.execute(c->{try(var s=c.createStatement()){s.execute("INSERT INTO events VALUES (3)");}throw new IllegalStateException("test");}));
        assertThrows(AssertionError.class,()->work.execute(c->{try(var s=c.createStatement()){s.execute("INSERT INTO events VALUES (4)");}throw new AssertionError("test");}));
        try(var c=DriverManager.getConnection(url);var s=c.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM events")) {
            assertTrue(r.next());assertEquals(1,r.getInt(1));
        }
    }
}
