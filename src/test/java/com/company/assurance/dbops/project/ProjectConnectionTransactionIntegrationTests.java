package com.company.assurance.dbops.project;

import java.util.concurrent.atomic.AtomicBoolean;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.company.assurance.dbops.datasource.DataSourceSecretResolver;
import com.company.assurance.dbops.datasource.DatabaseCredentials;
import com.company.assurance.dbops.datasource.connection.DataSourceConnectionTester;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.datasource.operational.OperationalDataSource;
import com.company.assurance.dbops.datasource.operational.OperationalDataSourceRepository;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;
import com.company.assurance.dbops.environment.Environment;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.service.ProjectService;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
@WithMockUser(username = "connection-test-user")
public class ProjectConnectionTransactionIntegrationTests {

    private static final String USER_ID = "connection-test-user";
    private static final String PROJECT_ID = "project-1";
    private static final String PROJECT_CODE = "WING_CORE";
    private static final String MAPPING_ID = "mapping-1";
    private static final String DATA_SOURCE_CODE = "CORE_DB_WING";

    private static final String JDBC_URL = "jdbc:postgresql://127.0.0.1:5433/uat_core";

    private static final String SECRET_REF = "projects/WING_CORE/environments/UAT/data-sources/CORE_DB_WING";

    private static final String DATABASE_USERNAME = "app_user";

    @Autowired
    private ProjectService projectService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource metadataDataSource;

    @MockitoBean
    private ProjectMemberRepository projectMemberRepository;

    @MockitoBean
    private OperationalDataSourceRepository operationalDataSourceRepository;

    @MockitoBean
    private OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator;

    @MockitoBean
    private DataSourceSecretResolver secretResolver;

    @MockitoBean
    private DataSourceConnectionTester connectionTester;

    @Test
    void metadataResourcesAreReleasedBeforeExternalIo() {

        OperationalDataSource operationalDataSource = mockMetadataResolution();

        char[] password = "test-password".toCharArray();

        var vaultInvoked = new AtomicBoolean();
        var connectionInvoked = new AtomicBoolean();

        when(secretResolver.resolve(SECRET_REF)).thenAnswer(invocation -> {
            assertNoMetadataResources();

            vaultInvoked.set(true);

            return new DatabaseCredentials(DATABASE_USERNAME,
                                           password);
        });

        when(connectionTester.test(operationalDataSource.key(), operationalDataSource.engine(), operationalDataSource.jdbcUrl(), DATABASE_USERNAME, password))
                .thenAnswer(invocation -> {
                    assertNoMetadataResources();

                    assertTrue(vaultInvoked.get());

                    connectionInvoked.set(true);

                    return true;
                });

        var response = projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID);

        assertTrue(response.connected());
        assertEquals(MAPPING_ID, response.projectDataSourceId());

        assertTrue(vaultInvoked.get());
        assertTrue(connectionInvoked.get());

        assertArrayEquals(new char[password.length], password);

        assertNoMetadataResources();

        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
    }

    @Test
    void metadataResourcesRemainReleasedWhenVaultFails() {

        mockMetadataResolution();

        when(secretResolver.resolve(SECRET_REF)).thenAnswer(invocation -> {
            assertNoMetadataResources();

            throw new IllegalStateException("Simulated Vault failure");
        });

        assertThrows(IllegalStateException.class, () -> projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID));

        verifyNoInteractions(connectionTester);

        assertNoMetadataResources();

        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
    }

    @Test
    void metadataResourcesRemainReleasedWhenConnectionFails() {

        OperationalDataSource operationalDataSource = mockMetadataResolution();

        char[] password = "test-password".toCharArray();

        when(secretResolver.resolve(SECRET_REF)).thenAnswer(invocation -> {
            assertNoMetadataResources();

            return new DatabaseCredentials(DATABASE_USERNAME,
                                           password);
        });

        when(connectionTester.test(operationalDataSource.key(), operationalDataSource.engine(), operationalDataSource.jdbcUrl(), DATABASE_USERNAME, password))
                .thenAnswer(invocation -> {
                    assertNoMetadataResources();

                    throw new DataAccessResourceFailureException("Simulated operational connection failure");
                });

        var response = projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID);

        assertFalse(response.connected());

        assertArrayEquals(new char[password.length], password);

        assertNoMetadataResources();

        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
    }

    @Test
    void connectionTestRejectsCallerMetadataTransaction() {

        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        transactionTemplate.executeWithoutResult(status -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            assertThrows(IllegalTransactionStateException.class, () -> projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID));

            verifyNoInteractions(projectMemberRepository, operationalDataSourceRepository, secretResolver, connectionTester);
        });

        assertNoMetadataResources();
    }

    private OperationalDataSource mockMetadataResolution() {

        ProjectMember member = new ProjectMember("member-1",
                                                 PROJECT_ID,
                                                 USER_ID,
                                                 ProjectRole.PROJECT_ADMIN,
                                                 true,
                                                 USER_ID,
                                                 java.time.Instant.parse("2026-11-18T02:00:00Z"));

        OperationalDataSource operationalDataSource = operationalDataSource();

        when(projectMemberRepository.findByProjectIdAndUserId(PROJECT_ID, USER_ID)).thenAnswer(invocation -> {
            assertMetadataTransaction();

            return java.util.Optional.of(member);
        });

        when(operationalDataSourceRepository.findByProjectAndMapping(PROJECT_ID, MAPPING_ID)).thenAnswer(invocation -> {
            assertMetadataTransaction();

            return java.util.Optional.of(operationalDataSource);
        });

        return operationalDataSource;
    }

    private void assertMetadataTransaction() {

        assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

        assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
    }

    private void assertNoMetadataResources() {

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive(), "External I/O must not retain an active metadata transaction");

        assertFalse(TransactionSynchronizationManager.hasResource(metadataDataSource), "External I/O must not retain a thread-bound metadata resource");
    }

    private static OperationalDataSource operationalDataSource() {

        return new OperationalDataSource(PROJECT_ID,
                                         PROJECT_CODE,
                                         ProjectStatus.ACTIVE,
                                         "environment-1",
                                         Environment.UAT,
                                         true,
                                         false,
                                         true,
                                         MAPPING_ID,
                                         true,
                                         "source-1",
                                         DATA_SOURCE_CODE,
                                         true,
                                         DatabaseEngine.POSTGRESQL,
                                         "public",
                                         JDBC_URL,
                                         SECRET_REF);
    }
}
