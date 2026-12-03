package com.company.assurance.dbops.project;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.entity.Project;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.company.assurance.dbops.project.service.ProjectService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest
@ActiveProfiles("test")
@WithMockUser(username = "persistence-test-user", authorities = "PROJECT_CREATE")
public class ProjectServicePersistenceIntegrationTests {

    private static final String USER_ID = "persistence-test-user";

    @Autowired
    private ProjectService projectService;

    @Autowired
    private ProjectRepository projectRepository;

    @MockitoSpyBean
    private ProjectMemberRepository projectMemberRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void verifyIsolatedDatabase() throws Exception {

        try (var connection = dataSource.getConnection()) {

            String url = connection.getMetaData()
                    .getURL();

            assertTrue(url.startsWith("jdbc:h2:mem:"), "Persistence tests require isolated in-memory H2");
        }

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @Test
    void createProjectCommitsProjectAndCreatorMembership() {

        String projectCode = newProjectCode();

        try {

            var response = projectService.createProject(request(projectCode));

            Project project = projectRepository.findByCode(projectCode)
                    .orElseThrow();

            ProjectMember member = projectMemberRepository.findByProjectIdAndUserId(project.id(), USER_ID)
                    .orElseThrow();

            assertEquals(response.projectCode(), project.projectCode());

            assertEquals(USER_ID, project.createdBy());
            assertEquals(project.id(), member.projectId());
            assertEquals(USER_ID, member.userId());
            assertEquals(USER_ID, member.createdBy());
            assertEquals(ProjectRole.PROJECT_ADMIN, member.role());

            assertTrue(member.enabled());

            assertEquals(1L, countProjects(projectCode));
            assertEquals(1L, countMemberships(project.id()));

            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        } finally {

            cleanup(projectCode);
        }
    }

    @Test
    void createProjectRollsBackBothRowsWhenMembershipOperationFails() {

        String projectCode = newProjectCode();

        var insertedProjectId = new AtomicReference<String>();

        doAnswer(invocation -> {
            ProjectMember member = invocation.getArgument(0);

            insertedProjectId.set(member.projectId());

            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            // Perform the actual membership INSERT.
            invocation.callRealMethod();

            // Confirm both rows exist inside the transaction.
            assertEquals(1L, countProjects(projectCode));
            assertEquals(1L, countMemberships(member.projectId()));

            // Simulate failure after both INSERT operations.
            throw new IllegalStateException("Simulated failure after membership insertion");
        }).when(projectMemberRepository)
                .insert(any(ProjectMember.class));

        try {

            assertThrows(IllegalStateException.class, () -> projectService.createProject(request(projectCode)));

            assertNotNull(insertedProjectId.get());

            // These queries execute after the service transaction ends.
            assertEquals(0L, countProjects(projectCode));

            assertEquals(0L, countMemberships(insertedProjectId.get()));

            assertTrue(projectRepository.findByCode(projectCode)
                    .isEmpty());

            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        } finally {

            cleanup(projectCode);
        }
    }

    private long countProjects(String projectCode) {

        return jdbcClient.sql("""
                              SELECT COUNT(*)
                              FROM db_project
                              WHERE project_code = :projectCode
                              """)
                .param("projectCode", projectCode)
                .query(Long.class)
                .single();
    }

    private long countMemberships(String projectId) {

        return jdbcClient.sql("""
                              SELECT COUNT(*)
                              FROM db_project_member
                              WHERE project_id = :projectId
                              """)
                .param("projectId", projectId)
                .query(Long.class)
                .single();
    }

    private void cleanup(String projectCode) {

        jdbcClient.sql("""
                       DELETE FROM db_project_member
                       WHERE project_id IN (
                           SELECT id
                           FROM db_project
                           WHERE project_code = :projectCode
                       )
                       """)
                .param("projectCode", projectCode)
                .update();

        jdbcClient.sql("""
                       DELETE FROM db_project
                       WHERE project_code = :projectCode
                       """)
                .param("projectCode", projectCode)
                .update();
    }

    private static CreateProjectRequest request(String projectCode) {

        return new CreateProjectRequest(projectCode,
                                        "Persistence Integration Test",
                                        "Test Team");
    }

    private static String newProjectCode() {

        return "TX_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(Locale.ROOT);
    }
}
