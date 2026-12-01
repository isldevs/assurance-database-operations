package com.company.assurance.dbops.datasource.connection;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.company.assurance.dbops.datasource.registry.DataSourceRegistry;
import com.zaxxer.hikari.HikariDataSource;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class DataSourceStartUpTests {

    private static final String STARTUP_FAILURE_MESSAGE = "Mandatory metadata database is unavailable. Application startup aborted.";

    private HikariDataSource dataSource;
    private Connection connection;
    private DatabaseMetaData metadata;

    private Logger logger;
    private Level originalLogLevel;
    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {

        dataSource = mock(HikariDataSource.class);
        connection = mock(Connection.class);
        metadata = mock(DatabaseMetaData.class);

        logger = (Logger) LoggerFactory.getLogger(DataSourceStartUp.class);

        originalLogLevel = logger.getLevel();
        logger.setLevel(Level.INFO);

        appender = new ListAppender<>();
        appender.start();

        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {

        logger.detachAppender(appender);
        logger.setLevel(originalLogLevel);
        appender.stop();
    }

    @Test
    void startsWhenOracleMetadataIsAvailable() throws SQLException {

        configureSuccessfulConnection("Oracle");

        assertDoesNotThrow(this::executeStartup);

        assertReport(Level.INFO, "ORACLE", "[UP]", "METADATA", "Total: 1 | Connected: 1 | Unavailable: 0", "Operational targets: ON_DEMAND");

        verify(dataSource).getConnection();
        verify(connection).isValid(3);
        verify(connection).close();
    }

    @Test
    void reportsPostgreSqlMetadataConnectionAsUp() throws SQLException {

        configureSuccessfulConnection("PostgreSQL");

        assertDoesNotThrow(this::executeStartup);

        assertReport(Level.INFO, "POSTGRESQL", "[UP]", "METADATA");

        verify(connection).close();
    }

    @Test
    void reportsH2MetadataConnectionAsUp() throws SQLException {

        configureSuccessfulConnection("H2");

        assertDoesNotThrow(this::executeStartup);

        assertReport(Level.INFO, "H2", "[UP]", "METADATA");

        verify(connection).close();
    }

    @Test
    void abortsStartupWhenOracleAuthenticationFails() throws SQLException {

        configureOracleJdbcUrl();

        when(dataSource.getConnection()).thenThrow(new SQLException("Authentication failed",
                                                                    "72000",
                                                                    1017));

        assertStartupFailure();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "METADATA", "Invalid database credentials", "72000", "1017", "Total: 1 | Connected: 0 | Unavailable: 1");
    }

    @Test
    void abortsStartupWhenPostgreSqlAuthenticationFails() throws SQLException {

        when(dataSource.getJdbcUrl()).thenReturn("jdbc:postgresql://localhost:5433/dbops");

        when(dataSource.getConnection()).thenThrow(new SQLException("Authentication failed",
                                                                    "28P01"));

        assertStartupFailure();

        assertReport(Level.ERROR, "POSTGRESQL", "[DOWN]", "Invalid database credentials", "28P01");
    }

    @Test
    void abortsStartupWhenOracleListenerIsUnavailable() throws SQLException {

        configureOracleJdbcUrl();

        when(dataSource.getConnection()).thenThrow(new SQLException("Connection failed",
                                                                    "08006",
                                                                    12541));

        assertStartupFailure();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "Database listener unavailable", "12541");
    }

    @Test
    void handlesWrappedOracleAuthenticationFailure() throws SQLException {

        configureOracleJdbcUrl();

        SQLException cause = new SQLException("Authentication failed",
                                              "72000",
                                              1017);

        when(dataSource.getConnection()).thenThrow(new IllegalStateException("Pool initialization failed",
                                                                             cause));

        assertStartupFailure();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "Invalid database credentials", "1017");
    }

    @Test
    void abortsStartupWhenMetadataValidationReturnsFalse() throws SQLException {

        configureSuccessfulConnection("Oracle");

        when(connection.isValid(3)).thenReturn(false);

        assertStartupFailure();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "Connection validation failed");

        verify(connection).close();
    }

    @Test
    void abortsStartupWhenMetadataValidationThrows() throws SQLException {

        configureSuccessfulConnection("Oracle");

        when(connection.isValid(3)).thenThrow(new SQLException("Validation failed",
                                                               "08006"));

        assertStartupFailure();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "Database connection failure");

        verify(connection).close();
    }

    @Test
    void abortsStartupWhenConnectionCloseFails() throws SQLException {

        configureSuccessfulConnection("Oracle");

        doThrow(new SQLException("Connection cleanup failed",
                                 "08006")).when(connection)
                .close();

        assertStartupFailure();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "Database connection failure");

        verify(connection).close();
    }

    @Test
    void reportsUnknownEngineWhenDatabaseCannotBeIdentified() throws SQLException {

        when(dataSource.getJdbcUrl()).thenReturn(null);

        when(dataSource.getConnection()).thenThrow(new SQLException("Connection failed",
                                                                    "08001"));

        assertStartupFailure();

        assertReport(Level.ERROR, "UNKNOWN", "[DOWN]", "METADATA", "Database connection failure");
    }

    @Test
    void sanitizesUnexpectedRuntimeFailure() throws SQLException {

        configureOracleJdbcUrl();

        when(dataSource.getConnection()).thenThrow(new IllegalStateException("password=secret-test-value"));

        assertStartupFailure();

        assertReport(Level.ERROR, "ORACLE", "[DOWN]", "Unexpected datasource error");

        assertFalse(report().contains("secret-test-value"));
    }

    @Test
    void doesNotExposeSensitiveJdbcExceptionDetails() throws SQLException {

        configureOracleJdbcUrl();

        when(dataSource.getConnection()).thenThrow(new SQLException(
                                                                    "jdbc:oracle:thin:@//private-host:1521/service " + "username=private-user " + "password=private-password",
                                                                    "72000",
                                                                    1017));

        IllegalStateException failure = assertStartupFailure();

        assertFalse(report().contains("private-host"));
        assertFalse(report().contains("private-user"));
        assertFalse(report().contains("private-password"));

        assertEquals(STARTUP_FAILURE_MESSAGE, failure.getMessage());

        assertNull(failure.getCause());

        assertNull(appender.list.getFirst()
                .getThrowableProxy());
    }

    @Test
    void doesNotLogInvalidSqlState() throws SQLException {

        configureOracleJdbcUrl();

        when(dataSource.getConnection()).thenThrow(new SQLException("Connection failed",
                                                                    "unsafe-state-value",
                                                                    1017));

        assertStartupFailure();

        assertReport(Level.ERROR, "Invalid database credentials", "1017");

        assertFalse(report().contains("unsafe-state-value"));
        assertFalse(report().contains("SQLState"));
    }

    @Test
    void startsSpringContextWithoutAccessingOperationalRegistry() throws SQLException {

        configureSuccessfulConnection("Oracle");

        DataSourceRegistry registry = mock(DataSourceRegistry.class);

        new ApplicationContextRunner().withBean(DataSource.class, () -> dataSource)
                .withBean(DataSourceRegistry.class, () -> registry, definition -> definition.setDestroyMethodName(""))
                .withUserConfiguration(DataSourceStartUp.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();

                    verifyNoInteractions(registry);

                    assertReport(Level.INFO, "ORACLE", "[UP]", "METADATA");
                });
    }

    @Test
    void failsSpringContextWhenMetadataIsUnavailable() throws SQLException {

        configureOracleJdbcUrl();

        when(dataSource.getConnection()).thenThrow(new SQLException("Database unavailable",
                                                                    "08006"));

        new ApplicationContextRunner().withBean(DataSource.class, () -> dataSource)
                .withUserConfiguration(DataSourceStartUp.class)
                .run(context -> {
                    assertThat(context).hasFailed();

                    assertThat(context.getStartupFailure()).hasStackTraceContaining(STARTUP_FAILURE_MESSAGE);

                    assertReport(Level.ERROR, "ORACLE", "[DOWN]", "METADATA");
                });
    }

    private void configureOracleJdbcUrl() {

        when(dataSource.getJdbcUrl()).thenReturn("jdbc:oracle:thin:@//localhost:1523/freepdb1");
    }

    private void configureSuccessfulConnection(String productName) throws SQLException {

        when(dataSource.getConnection()).thenReturn(connection);

        when(connection.getMetaData()).thenReturn(metadata);

        when(metadata.getDatabaseProductName()).thenReturn(productName);

        when(connection.isValid(3)).thenReturn(true);
    }

    private void executeStartup() {

        new DataSourceStartUp(dataSource).afterSingletonsInstantiated();
    }

    private IllegalStateException assertStartupFailure() {

        IllegalStateException failure = assertThrows(IllegalStateException.class, this::executeStartup);

        assertEquals(STARTUP_FAILURE_MESSAGE, failure.getMessage());

        assertNull(failure.getCause());

        return failure;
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
