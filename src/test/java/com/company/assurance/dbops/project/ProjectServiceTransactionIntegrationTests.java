package com.company.assurance.dbops.project;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.company.assurance.dbops.datasource.operational.OperationalDataSourceResolver;
import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.entity.Project;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.company.assurance.dbops.project.service.ProjectService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
public class ProjectServiceTransactionIntegrationTests {

    private static final String USER_ID = "transaction-test-user";

    @Autowired
    private ProjectService projectService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private ProjectRepository projectRepository;

    @MockitoBean
    private ProjectMemberRepository projectMemberRepository;

    @MockitoBean
    private ProjectAuthorizationService authorizationService;

    @MockitoBean
    private OperationalDataSourceResolver operationalDataSourceResolver;

    @Test
    void projectServiceIsSpringManagedProxy() {

        assertTrue(AopUtils.isAopProxy(projectService), "ProjectService must be a Spring AOP proxy");
    }

    @Test
    @WithMockUser(username = USER_ID, authorities = "PROJECT_CREATE")
    void createProjectExecutesInsideWriteTransaction() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            assertFalse(TransactionSynchronizationManager.isCurrentTransactionReadOnly());

            return null;
        }).when(projectRepository)
                .insert(any(Project.class));

        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            assertFalse(TransactionSynchronizationManager.isCurrentTransactionReadOnly());

            return null;
        }).when(projectMemberRepository)
                .insert(any(ProjectMember.class));

        var response = projectService.createProject(request());

        assertEquals(USER_ID, response.createdBy());

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @Test
    @WithMockUser(username = USER_ID)
    void listProjectsExecutesInsideReadOnlyTransaction() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        when(projectRepository.findAccessibleByUserId(USER_ID)).thenAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());

            return List.of();
        });

        assertTrue(projectService.listProjects()
                .isEmpty());

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @Test
    @WithMockUser(username = USER_ID, authorities = "PROJECT_CREATE")
    void createProjectCommitsTransactionOnSuccess() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        var completionStatus = new java.util.concurrent.atomic.AtomicInteger(-1);

        doAnswer(invocation -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

                @Override
                public void afterCompletion(int status) {
                    completionStatus.set(status);
                }
            });

            return null;
        }).when(projectRepository)
                .insert(any(Project.class));

        projectService.createProject(request());

        assertEquals(TransactionSynchronization.STATUS_COMMITTED, completionStatus.get());
    }

    @Test
    @WithMockUser(username = USER_ID, authorities = "PROJECT_CREATE")
    void createProjectRollsBackWhenCreatorMembershipFails() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        var completionStatus = new java.util.concurrent.atomic.AtomicInteger(-1);

        doAnswer(invocation -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

                @Override
                public void afterCompletion(int status) {
                    completionStatus.set(status);
                }
            });

            return null;
        }).when(projectRepository)
                .insert(any(Project.class));

        doAnswer(invocation -> {
            throw new IllegalStateException("Simulated membership persistence failure");
        }).when(projectMemberRepository)
                .insert(any(ProjectMember.class));

        assertThrows(IllegalStateException.class, () -> projectService.createProject(request()));

        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, completionStatus.get());

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @Test
    @WithMockUser(username = USER_ID, authorities = "DATASOURCE_CATALOG_MANAGE")
    void unauthorizedProjectCreationDoesNotReachBusinessDependencies() {

        assertThrows(AccessDeniedException.class, () -> projectService.createProject(request()));

        verifyNoInteractions(authorizationService, projectRepository, projectMemberRepository);

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @Test
    @WithMockUser(username = USER_ID)
    void connectionTestRejectsExistingMetadataTransaction() {

        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);

        transactionTemplate.executeWithoutResult(status -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            assertThrows(IllegalTransactionStateException.class, () -> projectService.testDataSourceConnection("project-1", "mapping-1"));

            verifyNoInteractions(authorizationService, operationalDataSourceResolver);
        });

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    private static CreateProjectRequest request() {

        return new CreateProjectRequest("transaction_test",
                                        "Transaction Test Project",
                                        "Test Team");
    }
}
