package com.company.assurance.dbops.datasource.connection;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.config.DatabaseOperationsProperties;
import com.company.assurance.dbops.datasource.config.OperationalDataSourcePolicyProperties;
import com.company.assurance.dbops.datasource.config.OperationalDataSourcePolicyProperties.AllowedOperationalDataSource;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourceNotAllowedException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;
import com.company.assurance.dbops.environment.Environment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DataSourceConnectionTesterTests {

    private static final DataSourceKey KEY = new DataSourceKey("WING_CORE",
                                                               Environment.UAT,
                                                               "CORE_DB");

    private static final String APPROVED_URL = "jdbc:postgresql://127.0.0.1:5433/core";

    private static final String USERNAME = "test-user";

    private static final String PASSWORD = "test-password";

    private static final int VALIDATION_TIMEOUT_SECONDS = 3;

    private DataSourceConnectionTester connectionTester;

    @BeforeEach
    void setUp() {

        OperationalDataSourcePolicyProperties policy = new OperationalDataSourcePolicyProperties(List.of(new AllowedOperationalDataSource("WING_CORE",
                                                                                                                                          Environment.UAT,
                                                                                                                                          "CORE_DB",
                                                                                                                                          DatabaseEngine.POSTGRESQL,
                                                                                                                                          APPROVED_URL,
                                                                                                                                          true)));

        DatabaseOperationsProperties operations = mock(DatabaseOperationsProperties.class);

        when(operations.registrations()).thenReturn(List.of());

        OperationalDataSourcePolicyValidator validator = new OperationalDataSourcePolicyValidator(policy,
                                                                                                  operations);

        connectionTester = spy(new DataSourceConnectionTester(validator));
    }

    // =========================================================
    // Operational Datasource Policy
    // =========================================================

    @Test
    void rejectsUnapprovedJdbcUrl() {

        char[] password = password();

        assertThrows(OperationalDataSourceNotAllowedException.class,
                     () -> connectionTester.test(KEY, DatabaseEngine.POSTGRESQL, "jdbc:postgresql://unapproved.invalid:5432/core", USERNAME, password));

        verifyDataSourceNeverCreated();

        assertPasswordCleared(password);
    }

    @Test
    void rejectsUnapprovedEngine() {

        char[] password = password();

        assertThrows(OperationalDataSourceNotAllowedException.class, () -> connectionTester.test(KEY, DatabaseEngine.ORACLE, APPROVED_URL, USERNAME, password));

        verifyDataSourceNeverCreated();

        assertPasswordCleared(password);
    }

    @Test
    void rejectsUnapprovedDataSourceKey() {

        DataSourceKey unapprovedKey = new DataSourceKey("WING_PAYMENT",
                                                        Environment.UAT,
                                                        "PAYMENT_DB");

        char[] password = password();

        assertThrows(OperationalDataSourceNotAllowedException.class,
                     () -> connectionTester.test(unapprovedKey, DatabaseEngine.POSTGRESQL, APPROVED_URL, USERNAME, password));

        verifyDataSourceNeverCreated();

        assertPasswordCleared(password);
    }

    // =========================================================
    // Successful Connection Lifecycle
    // =========================================================

    @Test
    void closesConnectionAfterSuccessfulValidation() throws SQLException {

        char[] password = password();

        Connection connection = mock(Connection.class);

        DriverManagerDataSource target = mockDataSource(password);

        when(target.getConnection()).thenReturn(connection);

        when(connection.isValid(VALIDATION_TIMEOUT_SECONDS)).thenReturn(true);

        assertTrue(testConnection(password));

        InOrder ordered = inOrder(target, connection);

        ordered.verify(target)
                .getConnection();

        ordered.verify(connection)
                .isValid(VALIDATION_TIMEOUT_SECONDS);

        ordered.verify(connection)
                .close();

        assertPasswordCleared(password);
    }

    @Test
    void closesConnectionWhenValidationReturnsFalse() throws SQLException {

        char[] password = password();

        Connection connection = mock(Connection.class);

        DriverManagerDataSource target = mockDataSource(password);

        when(target.getConnection()).thenReturn(connection);

        when(connection.isValid(VALIDATION_TIMEOUT_SECONDS)).thenReturn(false);

        assertFalse(testConnection(password));

        verify(connection).isValid(VALIDATION_TIMEOUT_SECONDS);

        verify(connection).close();

        assertPasswordCleared(password);
    }

    // =========================================================
    // Failure Handling
    // =========================================================

    @Test
    void translatesConnectionAcquisitionFailureAndClearsPassword() throws SQLException {

        char[] password = password();

        DriverManagerDataSource target = mockDataSource(password);

        SQLException failure = new SQLException("Simulated connection acquisition failure",
                                                "08001");

        when(target.getConnection()).thenThrow(failure);

        var exception = assertThrows(CannotGetJdbcConnectionException.class, () -> testConnection(password));

        assertSame(failure, exception.getCause());

        verify(target).getConnection();

        assertPasswordCleared(password);
    }

    @Test
    void closesConnectionWhenValidationThrowsSQLException() throws SQLException {

        char[] password = password();

        Connection connection = mock(Connection.class);

        DriverManagerDataSource target = mockDataSource(password);

        SQLException failure = new SQLException("Simulated validation failure",
                                                "08006");

        when(target.getConnection()).thenReturn(connection);

        when(connection.isValid(VALIDATION_TIMEOUT_SECONDS)).thenThrow(failure);

        var exception = assertThrows(CannotGetJdbcConnectionException.class, () -> testConnection(password));

        assertSame(failure, exception.getCause());

        verify(connection).close();

        assertPasswordCleared(password);
    }

    @Test
    void translatesConnectionCloseFailureAndClearsPassword() throws SQLException {

        char[] password = password();

        Connection connection = mock(Connection.class);

        DriverManagerDataSource target = mockDataSource(password);

        SQLException failure = new SQLException("Simulated connection close failure",
                                                "08006");

        when(target.getConnection()).thenReturn(connection);

        when(connection.isValid(VALIDATION_TIMEOUT_SECONDS)).thenReturn(true);

        doThrow(failure).when(connection)
                .close();

        var exception = assertThrows(CannotGetJdbcConnectionException.class, () -> testConnection(password));

        assertSame(failure, exception.getCause());

        verify(connection).close();

        assertPasswordCleared(password);
    }

    @Test
    void preservesValidationFailureWhenConnectionCloseAlsoFails() throws SQLException {

        char[] password = password();

        Connection connection = mock(Connection.class);

        DriverManagerDataSource target = mockDataSource(password);

        SQLException validationFailure = new SQLException("Simulated validation failure",
                                                          "08006");

        SQLException closeFailure = new SQLException("Simulated connection close failure",
                                                     "08006");

        when(target.getConnection()).thenReturn(connection);

        when(connection.isValid(VALIDATION_TIMEOUT_SECONDS)).thenThrow(validationFailure);

        doThrow(closeFailure).when(connection)
                .close();

        var exception = assertThrows(CannotGetJdbcConnectionException.class, () -> testConnection(password));

        assertSame(validationFailure, exception.getCause());

        assertEquals(1, validationFailure.getSuppressed().length);

        assertSame(closeFailure, validationFailure.getSuppressed()[0]);

        verify(connection).close();

        assertPasswordCleared(password);
    }

    @Test
    void closesConnectionWhenUnexpectedRuntimeFailureOccurs() throws SQLException {

        char[] password = password();

        Connection connection = mock(Connection.class);

        DriverManagerDataSource target = mockDataSource(password);

        when(target.getConnection()).thenReturn(connection);

        when(connection.isValid(VALIDATION_TIMEOUT_SECONDS)).thenThrow(new IllegalStateException("Simulated unexpected failure"));

        assertThrows(IllegalStateException.class, () -> testConnection(password));

        verify(connection).close();

        assertPasswordCleared(password);
    }

    @Test
    void clearsPasswordWhenDataSourceCreationFails() {

        char[] password = password();

        doThrow(new IllegalStateException("Simulated datasource creation failure")).when(connectionTester)
                .createDataSource(DatabaseEngine.POSTGRESQL, APPROVED_URL, USERNAME, password);

        assertThrows(IllegalStateException.class, () -> testConnection(password));

        assertPasswordCleared(password);
    }

    // =========================================================
    // Spring Transaction Synchronization Isolation
    // =========================================================

    @Test
    void closesConnectionBeforeSpringSynchronizationCompletes() throws SQLException {

        char[] password = password();

        Connection connection = mock(Connection.class);

        DriverManagerDataSource target = mockDataSource(password);

        when(target.getConnection()).thenReturn(connection);

        when(connection.isValid(VALIDATION_TIMEOUT_SECONDS)).thenReturn(true);

        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());

        TransactionSynchronizationManager.initSynchronization();

        try {

            assertTrue(TransactionSynchronizationManager.isSynchronizationActive());

            assertTrue(testConnection(password));

            // Connection must already be closed, even though
            // Spring synchronization is still active.
            verify(connection).close();

            assertTrue(TransactionSynchronizationManager.isSynchronizationActive());

            assertFalse(TransactionSynchronizationManager.hasResource(target));

            assertTrue(TransactionSynchronizationManager.getSynchronizations()
                    .isEmpty());

            assertPasswordCleared(password);

        } finally {

            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // =========================================================
    // JDBC Driver Configuration
    // =========================================================

    @Test
    void configuresPostgreSqlDriverTimeouts() {

        char[] password = password();

        try {

            DriverManagerDataSource target = connectionTester.createDataSource(DatabaseEngine.POSTGRESQL, APPROVED_URL, USERNAME, password);

            var properties = target.getConnectionProperties();

            assertEquals(APPROVED_URL, target.getUrl());
            assertEquals(USERNAME, target.getUsername());

            assertEquals("3", properties.getProperty("connectTimeout"));

            assertEquals("5", properties.getProperty("socketTimeout"));

            assertEquals("true", properties.getProperty("tcpKeepAlive"));

            assertEquals(PASSWORD, properties.getProperty("password"));

        } finally {

            java.util.Arrays.fill(password, '\0');
        }
    }

    @Test
    void configuresOracleDriverTimeouts() {

        char[] password = password();

        String oracleUrl = "jdbc:oracle:thin:@//127.0.0.1:1523/FREEPDB1";

        try {

            DriverManagerDataSource target = connectionTester.createDataSource(DatabaseEngine.ORACLE, oracleUrl, USERNAME, password);

            var properties = target.getConnectionProperties();

            assertEquals(oracleUrl, target.getUrl());

            assertEquals(USERNAME, target.getUsername());

            assertEquals("3000", properties.getProperty("oracle.net.CONNECT_TIMEOUT"));

            assertEquals("5000", properties.getProperty("oracle.jdbc.ReadTimeout"));

            assertEquals(PASSWORD, properties.getProperty("password"));

        } finally {

            java.util.Arrays.fill(password, '\0');
        }
    }

    // =========================================================
    // Test Fixtures
    // =========================================================

    private DriverManagerDataSource mockDataSource(char[] password) {

        DriverManagerDataSource target = mock(DriverManagerDataSource.class);

        doReturn(target).when(connectionTester)
                .createDataSource(DatabaseEngine.POSTGRESQL, APPROVED_URL, USERNAME, password);

        return target;
    }

    private boolean testConnection(char[] password) {

        return connectionTester.test(KEY, DatabaseEngine.POSTGRESQL, APPROVED_URL, USERNAME, password);
    }

    private void verifyDataSourceNeverCreated() {

        verify(connectionTester, never()).createDataSource(any(DatabaseEngine.class), anyString(), anyString(), any(char[].class));
    }

    private static char[] password() {

        return PASSWORD.toCharArray();
    }

    private static void assertPasswordCleared(char[] password) {

        assertArrayEquals(new char[password.length], password);
    }
}
