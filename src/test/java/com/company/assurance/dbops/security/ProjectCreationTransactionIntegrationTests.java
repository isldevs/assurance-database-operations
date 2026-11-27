package com.company.assurance.dbops.security;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.company.assurance.dbops.project.service.ProjectService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

@SpringBootTest
@ActiveProfiles("test")
class ProjectCreationTransactionIntegrationTests {

    @Autowired
    private ProjectService projectService;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @MockitoSpyBean
    private ProjectMemberRepository memberRepository;

    private String projectCode;

    private String creatorId;

    @BeforeEach
    void setUp() {

        String suffix = UUID.randomUUID()
                .toString()
                .replace("-", "");

        projectCode = "ROLLBACK_" + suffix.toUpperCase(Locale.ROOT);

        creatorId = "rollback_creator_" + suffix;

        var authentication = UsernamePasswordAuthenticationToken.authenticated(creatorId, null, List.of(new SimpleGrantedAuthority("PROJECT_CREATE")));

        var context = SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }

    @AfterEach
    void tearDown() {

        SecurityContextHolder.clearContext();

        transactionTemplate.executeWithoutResult(status -> projectRepository.findByCode(projectCode)
                .ifPresent(project -> {
                    jdbcClient.sql("""
                                   DELETE FROM db_project_member
                                   WHERE project_id = :projectId
                                   """)
                            .param("projectId", project.id())
                            .update();

                    jdbcClient.sql("""
                                   DELETE FROM db_project
                                   WHERE id = :projectId
                                   """)
                            .param("projectId", project.id())
                            .update();
                }));
    }

    @Test
    void createProject_membershipInsertionFails_rollsBackProject() {

        AtomicReference<String> attemptedProjectId = new AtomicReference<>();

        doAnswer(invocation -> {
            ProjectMember membership = invocation.getArgument(0);

            attemptedProjectId.set(membership.projectId());

            // Verify that the project was inserted before the failure.
            assertThat(projectRepository.findById(membership.projectId())).isPresent();

            throw new DataIntegrityViolationException("Simulated membership insertion failure");
        }).when(memberRepository)
                .insert(any(ProjectMember.class));

        var request = new CreateProjectRequest(projectCode,
                                               "Rollback Test Project",
                                               "Security Test Team");

        assertThatThrownBy(() -> projectService.createProject(request)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("Simulated membership insertion failure");

        assertThat(attemptedProjectId.get()).isNotBlank();

        assertThat(projectRepository.findByCode(projectCode)).isEmpty();

        assertThat(projectRepository.findById(attemptedProjectId.get())).isEmpty();

        assertThat(memberRepository.findByProjectId(attemptedProjectId.get())).isEmpty();
    }

    @Test
    void createProject_failureAfterMembershipInsertion_rollsBackBothRecords() {

        AtomicReference<ProjectMember> attemptedMembership = new AtomicReference<>();

        doAnswer(invocation -> {
            ProjectMember membership = invocation.getArgument(0);

            attemptedMembership.set(membership);

            // Execute the actual repository INSERT.
            invocation.callRealMethod();

            assertThat(memberRepository.findByProjectIdAndUserId(membership.projectId(), membership.userId())).isPresent();

            throw new DataIntegrityViolationException("Simulated failure after membership insertion");
        }).when(memberRepository)
                .insert(any(ProjectMember.class));

        var request = new CreateProjectRequest(projectCode,
                                               "Atomic Rollback Test",
                                               "Security Test Team");

        assertThatThrownBy(() -> projectService.createProject(request)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("Simulated failure after membership insertion");

        assertThat(attemptedMembership.get()).isNotNull();

        var membership = attemptedMembership.get();

        assertThat(projectRepository.findById(membership.projectId())).isEmpty();

        assertThat(projectRepository.findByCode(projectCode)).isEmpty();

        assertThat(memberRepository.findByProjectIdAndUserId(membership.projectId(), membership.userId())).isEmpty();
    }
}
