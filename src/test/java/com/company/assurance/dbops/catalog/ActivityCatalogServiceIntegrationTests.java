package com.company.assurance.dbops.catalog;

import java.time.Instant;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.company.assurance.dbops.catalog.data.request.MainActivityRequest;
import com.company.assurance.dbops.catalog.entity.ActivityRiskClass;
import com.company.assurance.dbops.catalog.repository.ActivityCatalogRepository;
import com.company.assurance.dbops.catalog.service.ActivityCatalogService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;

@SpringBootTest
@ActiveProfiles("test")
class ActivityCatalogServiceIntegrationTests {
    @Autowired
    private ActivityCatalogService service;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private DataSource dataSource;
    @MockitoSpyBean
    private ActivityCatalogRepository repository;

    @BeforeEach
    void guard() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertTrue(connection.getMetaData()
                    .getURL()
                    .startsWith("jdbc:h2:mem:"));
        }
        clearInvocations(repository);
    }

    @Test
    @WithMockUser(authorities = "PROJECT_CREATE")
    void methodSecurityRejectsDirectServiceCall() {
        assertTrue(AopUtils.isAopProxy(service));
        assertThrows(AccessDeniedException.class, () -> service.createMain(request("TEST_DENIED")));
        assertThrows(AccessDeniedException.class, () -> service.listMain(true, 0, 10));
        verifyNoInteractions(repository);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @Test
    @WithMockUser(username = "catalog-rollback-test", authorities = "ACTIVITY_CATALOG_MANAGE")
    void auditFailureRollsBackCatalogInsertAndAuditInsert() {
        String code = "TEST_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(java.util.Locale.ROOT);
        var id = new java.util.concurrent.atomic.AtomicReference<String>();
        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertFalse(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            id.set(invocation.getArgument(5));
            invocation.callRealMethod();
            assertEquals(1L, count(code));
            throw new InjectedFailure();
        }).when(repository)
                .audit(anyString(),
                       anyString(),
                       nullable(String.class),
                       nullable(String.class),
                       anyString(),
                       anyString(),
                       nullable(String.class),
                       anyString(),
                       any(Instant.class));
        assertThrows(InjectedFailure.class, () -> service.createMain(request(code)));
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertEquals(0L, count(code));
        assertTrue(id.get() != null);
        assertEquals(0L,
                     jdbc.sql("SELECT COUNT(*) FROM db_audit_event WHERE details_redacted LIKE :prefix")
                             .param("prefix", "catalogId=" + id.get() + ";%")
                             .query(Long.class)
                             .single());
    }

    @Test
    @WithMockUser
    void listUsesReadOnlyTransaction() {
        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            return invocation.callRealMethod();
        }).when(repository)
                .listMain(false, 0, 10);
        service.listMain(false, 0, 10);
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    private long count(String code) {
        return jdbc.sql("SELECT COUNT(*) FROM db_activity_type WHERE code = :code")
                .param("code", code)
                .query(Long.class)
                .single();
    }

    private static MainActivityRequest request(String code) {
        return new MainActivityRequest(code,
                                       "Test",
                                       null,
                                       ActivityRiskClass.STANDARD,
                                       true);
    }

    private static final class InjectedFailure extends RuntimeException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;
    }
}
