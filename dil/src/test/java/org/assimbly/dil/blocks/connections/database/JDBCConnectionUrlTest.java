package org.assimbly.dil.blocks.connections.database;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JDBCConnectionUrlTest {

    @Test
    void mysqlUrlSelectsTheDatabase() {
        assertEquals("jdbc:mysql://db.example:3306/dovetail",
                JDBCConnection.createUrl("mysql", "db.example", "3306", "dovetail"));
    }

    @Test
    void postgresUrlSelectsTheDatabase() {
        assertEquals("jdbc:postgresql://db.example:5432/dovetail",
                JDBCConnection.createUrl("postgres", "db.example", "5432", "dovetail"));
    }

    @Test
    void db2UrlSelectsTheDatabase() {
        assertEquals("jdbc:db2://db.example:50000/dovetail",
                JDBCConnection.createUrl("db2", "db.example", "50000", "dovetail"));
    }

    @Test
    void informixUrlSelectsTheDatabase() {
        assertEquals("jdbc:informix-sqli://db.example:9088/dovetail",
                JDBCConnection.createUrl("informix", "db.example", "9088", "dovetail"));
    }

    @Test
    void oracleUrlSelectsTheServiceName() {
        assertEquals("jdbc:oracle:thin:@db.example:1521/ORCLPDB1",
                JDBCConnection.createUrl("oracle", "db.example", "1521", "ORCLPDB1"));
    }

    @Test
    void sqlServerUrlSelectsTheDatabase() {
        assertEquals("jdbc:sqlserver://db.example:1433;databaseName=dovetail;encrypt=true;trustServerCertificate=true;",
                JDBCConnection.createUrl("sqlserver", "db.example", "1433", "dovetail"));
    }

    @Test
    void urlWithoutADatabaseStaysAsBefore() {
        assertEquals("jdbc:mysql://db.example:3306/", JDBCConnection.createUrl("MySQL", "db.example", "3306", null));
        assertEquals("jdbc:postgresql://db.example:5432/", JDBCConnection.createUrl("postgres", "db.example", "5432", " "));
        assertEquals("jdbc:oracle:thin:@db.example:1521", JDBCConnection.createUrl("oracle", "db.example", "1521", ""));
    }
}
