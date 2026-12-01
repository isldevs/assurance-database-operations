package com.company.assurance.dbops.datasource.connection;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import com.company.assurance.dbops.datasource.registry.DataSourceRegistry;
import com.zaxxer.hikari.HikariDataSource;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class DataSourceStartUpTests {

    private HikariDataSource dataSource;
    private DataSourceRegistry registry;
    private Connection connection;
    private DatabaseMetaData metadata;

    private Logger logger;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {

        dataSource = mock(HikariDataSource.class);
        registry = mock(DataSourceRegistry.class);
        connection = mock(Connection.class);
        metadata = mock(DatabaseMetaData.class);

        when(registry.keys()).thenReturn(List.of());

        logger = (Logger) LoggerFactory.getLogger(DataSourceStartUp.class);

        appender = new ListAppender<>();
        appender.start();

        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {

        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void reportsOracleMetadataConnectionAsUp() throws SQLException {

        configureSuccessfulConnection("Oracle");

        executeStartup();

        assertReport(Level.INFO, "ORACLE", "[UP]", "METADATA");
        assertFalse(report().contains("POSTGRES"));

        verify(connection).close();
    }

    @Test
    void reportsPostgreSqlMetadataConnectionAsUp() throws SQLException {

        configureSuccessfulConnection("PostgreSQL");

        executeStartup();

        assertReport(Level.INFO, "POSTGRESQL", "[UP]", "METADATA");

        verify(connection).close();
    }

    @Test
    void reportsH2MetadataConnectionAsUp() throws SQLException {

        configureSuccessfulConnection("H2");

        executeStartup();

        assertReport(Level.INFO, "H2", "[UP]", "METADATA");
    }

    @Test
    void reportsOracleAuthenticationFailure() throws SQLException {

        when(dataSource.getJdbcUrl()).thenReturn("jdbc:oracle:thin:@//localhost:1523/freepdb1");

        when(dataSource.getConnection()).thenThrow(new SQLException("Authentication failed",
                                                                    "72000",
                                                                    1017));

        executeStartup();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "METADATA", "Invalid database credentials", "1017");
    }

    @Test
    void reportsPostgreSqlAuthenticationFailure() throws SQLException {

        when(dataSource.getJdbcUrl()).thenReturn("jdbc:postgresql://localhost:5433/dbops");

        when(dataSource.getConnection()).thenThrow(new SQLException("Authentication failed",
                                                                    "28P01"));

        executeStartup();

        assertReport(Level.ERROR, "POSTGRESQL", "[DOWN]", "METADATA", "Invalid database credentials", "28P01");
    }

    @Test
    void reportsWrappedOracleAuthenticationFailure() throws SQLException {

        when(dataSource.getJdbcUrl()).thenReturn("jdbc:oracle:thin:@//localhost:1523/freepdb1");

        SQLException cause = new SQLException("Authentication failed",
                                              "72000",
                                              1017);

        when(dataSource.getConnection()).thenThrow(new IllegalStateException("Pool failure",
                                                                             cause));

        executeStartup();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "Invalid database credentials", "1017");
    }

    @Test
    void reportsInvalidMetadataConnectionAsDown() throws SQLException {

        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn("Oracle");
        when(connection.isValid(3)).thenReturn(false);

        executeStartup();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "Connection validation failed");

        verify(connection).close();
    }

    @Test
    void reportsUnknownEngineWhenDatabaseCannotBeIdentified() throws SQLException {

        when(dataSource.getJdbcUrl()).thenReturn(null);

        when(dataSource.getConnection()).thenThrow(new SQLException("Connection failed",
                                                                    "08001"));

        executeStartup();

        assertReport(Level.ERROR, "UNKNOWN", "[DOWN]", "METADATA", "Database connection failure");
    }

    private void configureSuccessfulConnection(String productName) throws SQLException {

        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn(productName);
        when(connection.isValid(3)).thenReturn(true);
    }

    private void executeStartup() {

        new DataSourceStartUp(dataSource,
                              registry).afterSingletonsInstantiated();
    }

    private String report() {

        assertEquals(1, appender.list.size());

        return appender.list.getFirst()
                .getFormattedMessage();
    }

    private void assertReport(Level expectedLevel,
                              String... expectedValues) {

        String report = report();

        assertEquals(expectedLevel,
                     appender.list.getFirst()
                             .getLevel());

        for (String expectedValue : expectedValues) {

            assertTrue(report.contains(expectedValue), () -> "Missing report value: " + expectedValue);
        }
    }
}
