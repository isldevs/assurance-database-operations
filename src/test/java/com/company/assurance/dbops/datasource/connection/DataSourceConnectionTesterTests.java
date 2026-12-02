package com.company.assurance.dbops.datasource.connection;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.config.DatabaseOperationsProperties;
import com.company.assurance.dbops.datasource.config.OperationalDataSourcePolicyProperties.AllowedOperationalDataSource;
import com.company.assurance.dbops.datasource.config.OperationalDataSourcePolicyProperties;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourceNotAllowedException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;
import com.company.assurance.dbops.environment.Environment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DataSourceConnectionTesterTests {

    private static final DataSourceKey KEY = new DataSourceKey("WING_CORE",
                                                               Environment.UAT,
                                                               "CORE_DB");

    private static final String APPROVED_URL = "jdbc:postgresql://127.0.0.1:5433/core";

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

        connectionTester = new DataSourceConnectionTester(validator);
    }

    @Test
    void rejectsUnapprovedJdbcUrl() {

        char[] password = "test-password".toCharArray();

        assertThrows(OperationalDataSourceNotAllowedException.class,
                     () -> connectionTester.test(KEY, DatabaseEngine.POSTGRESQL, "jdbc:postgresql://unapproved.invalid:5432/core", "test-user", password));

        assertArrayEquals(new char[password.length], password);
    }

    @Test
    void rejectsUnapprovedEngine() {

        char[] password = "test-password".toCharArray();

        assertThrows(OperationalDataSourceNotAllowedException.class, () -> connectionTester.test(KEY, DatabaseEngine.ORACLE, APPROVED_URL, "test-user", password));

        assertArrayEquals(new char[password.length], password);
    }

    @Test
    void rejectsUnapprovedDataSourceKey() {

        DataSourceKey unapprovedKey = new DataSourceKey("WING_PAYMENT",
                                                        Environment.UAT,
                                                        "PAYMENT_DB");

        char[] password = "test-password".toCharArray();

        assertThrows(OperationalDataSourceNotAllowedException.class,
                     () -> connectionTester.test(unapprovedKey, DatabaseEngine.POSTGRESQL, APPROVED_URL, "test-user", password));

        assertArrayEquals(new char[password.length], password);
    }
}
