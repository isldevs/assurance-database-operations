package com.company.assurance.dbops.project;

import org.junit.jupiter.api.Test;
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

import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.company.assurance.dbops.project.service.ProjectService;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@SpringBootTest
@ActiveProfiles("test")
public class ProjectServiceTransactionOrderingTests {

    @Autowired
    private ProjectService projectService;

    @MockitoSpyBean
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private ProjectAuthorizationService authorizationService;

    @MockitoBean
    private ProjectRepository projectRepository;

    @MockitoBean
    private ProjectMemberRepository projectMemberRepository;

    @Test
    void missingAuthenticationRejectsBeforeTransactionAcquisition() {

        SecurityContextHolder.clearContext();

        clearInvocations(transactionManager);

        assertThrows(AuthenticationCredentialsNotFoundException.class, () -> projectService.createProject(request()));

        verifyNoTransactionAcquired();

        verifyNoInteractions(authorizationService, projectRepository, projectMemberRepository);
    }

    @Test
    @WithMockUser(username = "unauthorized-user", authorities = "DATASOURCE_CATALOG_MANAGE")
    void missingAuthorityRejectsBeforeTransactionAcquisition() {

        clearInvocations(transactionManager);

        assertThrows(AccessDeniedException.class, () -> projectService.createProject(request()));

        verifyNoTransactionAcquired();

        verifyNoInteractions(authorizationService, projectRepository, projectMemberRepository);
    }

    @Test
    void unauthenticatedReadRejectsBeforeTransactionAcquisition() {

        SecurityContextHolder.clearContext();

        clearInvocations(transactionManager);

        assertThrows(AuthenticationCredentialsNotFoundException.class, () -> projectService.listProjects());

        verifyNoTransactionAcquired();

        verifyNoInteractions(authorizationService, projectRepository);
    }

    private void verifyNoTransactionAcquired() {

        verify(transactionManager, never()).getTransaction(any());

        verify(transactionManager, never()).commit(any());

        verify(transactionManager, never()).rollback(any());

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    private static CreateProjectRequest request() {

        return new CreateProjectRequest("transaction_order",
                                        "Transaction Ordering Test",
                                        "Test Team");
    }
}
