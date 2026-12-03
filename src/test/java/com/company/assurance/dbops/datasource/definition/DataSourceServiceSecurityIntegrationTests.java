package com.company.assurance.dbops.datasource.definition;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.company.assurance.dbops.datasource.api.data.request.DataSourceRequest;
import com.company.assurance.dbops.datasource.api.entity.DataSource;
import com.company.assurance.dbops.datasource.api.repository.DataSourceRepository;
import com.company.assurance.dbops.datasource.api.service.DataSourceService;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
class DataSourceServiceSecurityIntegrationTests {

    private static final String USER_ID = "catalog-test-user";

    private static final String DATA_SOURCE_ID = "source-1";

    private static final String DATA_SOURCE_CODE = "CORE_DB";

    private static final Instant NOW = Instant.parse("2026-11-18T02:00:00Z");

    @Autowired
    private DataSourceService service;

    @MockitoBean
    private DataSourceRepository repository;

    @MockitoSpyBean
    private PlatformTransactionManager transactionManager;

    @Test
    void dataSourceServiceIsSpringManagedProxy() {

        assertTrue(AopUtils.isAopProxy(service), "Datasource service must be a Spring AOP proxy");
    }

    @Test
    void createRejectsMissingAuthentication() {

        SecurityContextHolder.clearContext();

        clearInvocations(transactionManager);

        assertThrows(AuthenticationCredentialsNotFoundException.class, () -> service.create(request()));

        verifyNoBusinessExecution();
    }

    @Test
    @WithMockUser(username = USER_ID, authorities = "PROJECT_CREATE")
    void createRejectsMissingCatalogManagementAuthority() {

        clearInvocations(transactionManager);

        assertThrows(AccessDeniedException.class, () -> service.create(request()));

        verifyNoBusinessExecution();
    }

    @Test
    void listRejectsMissingAuthentication() {

        SecurityContextHolder.clearContext();

        clearInvocations(transactionManager);

        assertThrows(AuthenticationCredentialsNotFoundException.class, () -> service.list());

        verifyNoBusinessExecution();
    }

    @Test
    void getRejectsMissingAuthentication() {

        SecurityContextHolder.clearContext();

        clearInvocations(transactionManager);

        assertThrows(AuthenticationCredentialsNotFoundException.class, () -> service.get(DATA_SOURCE_ID));

        verifyNoBusinessExecution();
    }

    @Test
    @WithMockUser(username = USER_ID, authorities = "DATASOURCE_CATALOG_MANAGE")
    void createExecutesInsideWriteTransaction() {

        doAnswer(invocation -> {
            assertActiveTransaction(false);

            DataSource definition = invocation.getArgument(0);

            assertEquals(USER_ID, definition.createdBy());

            assertEquals(DATA_SOURCE_CODE, definition.dataSourceCode());

            return null;
        }).when(repository)
                .insert(any(DataSource.class));

        var response = service.create(request());

        assertEquals(DATA_SOURCE_CODE, response.dataSourceCode());

        assertEquals(USER_ID, response.createdBy());

        verify(repository).insert(any(DataSource.class));

        assertNoActiveTransaction();
    }

    @Test
    @WithMockUser(username = USER_ID)
    void listAllowsAuthenticatedUserInsideReadOnlyTransaction() {

        when(repository.findAll()).thenAnswer(invocation -> {
            assertActiveTransaction(true);

            return List.of(definition());
        });

        var response = service.list();

        assertEquals(1, response.size());

        assertEquals(DATA_SOURCE_CODE,
                     response.getFirst()
                             .dataSourceCode());

        verify(repository).findAll();

        assertNoActiveTransaction();
    }

    @Test
    @WithMockUser(username = USER_ID)
    void getAllowsAuthenticatedUserInsideReadOnlyTransaction() {

        when(repository.findById(DATA_SOURCE_ID)).thenAnswer(invocation -> {
            assertActiveTransaction(true);

            return Optional.of(definition());
        });

        var response = service.get(DATA_SOURCE_ID);

        assertEquals(DATA_SOURCE_ID, response.dataSourceId());

        assertEquals(DATA_SOURCE_CODE, response.dataSourceCode());

        verify(repository).findById(DATA_SOURCE_ID);

        assertNoActiveTransaction();
    }

    private void verifyNoBusinessExecution() {

        verifyNoInteractions(repository);

        verify(transactionManager, never()).getTransaction(any());

        verify(transactionManager, never()).commit(any());

        verify(transactionManager, never()).rollback(any());

        assertNoActiveTransaction();
    }

    private static void assertActiveTransaction(boolean readOnly) {

        assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

        assertEquals(readOnly, TransactionSynchronizationManager.isCurrentTransactionReadOnly());
    }

    private static void assertNoActiveTransaction() {

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    private static DataSourceRequest request() {

        return new DataSourceRequest("core_db",
                                     "Core Banking",
                                     DatabaseEngine.POSTGRESQL,
                                     "Test datasource",
                                     true);
    }

    private static DataSource definition() {

        return new DataSource(DATA_SOURCE_ID,
                              DATA_SOURCE_CODE,
                              "Core Banking",
                              DatabaseEngine.POSTGRESQL,
                              "Test datasource",
                              true,
                              USER_ID,
                              NOW,
                              NOW);
    }
}
