package com.company.assurance.dbops.security;

import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ProjectCreationIntegrityIntegrationTests {

    private static final String PROJECTS_URL = "/api/v1/projects";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private ProjectMemberRepository memberRepository;

    private String projectCode;

    private String creatorId;

    @BeforeEach
    void setUp() {

        String suffix = UUID.randomUUID()
                .toString()
                .replace("-", "");

        projectCode = "INTEGRITY_" + suffix.toUpperCase(Locale.ROOT);

        creatorId = "creator_" + suffix;
    }

    @AfterEach
    void tearDown() {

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
    void createProject_automaticallyCreatesAdministratorMembership() throws Exception {

        createProject();

        var project = projectRepository.findByCode(projectCode)
                .orElseThrow();

        var membership = memberRepository.findByProjectIdAndUserId(project.id(), creatorId)
                .orElseThrow();

        assertThat(project.createdBy()).isEqualTo(creatorId);

        assertThat(membership.projectId()).isEqualTo(project.id());

        assertThat(membership.userId()).isEqualTo(creatorId);

        assertThat(membership.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);

        assertThat(membership.enabled()).isTrue();

        assertThat(membership.createdBy()).isEqualTo(creatorId);

        assertThat(membership.createdAt()).isEqualTo(project.createdAt());

        assertThat(memberRepository.findByProjectId(project.id())).containsExactly(membership);

        assertThat(memberRepository.countActiveAdministrators(project.id())).isEqualTo(1L);
    }

    @Test
    void createProject_forgedIdentityHeaderCannotChangeCreator() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user(creatorId).authorities(new SimpleGrantedAuthority("PROJECT_CREATE")))
                .header("X-User-Id", "forged_administrator")
                .contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true));

        var project = projectRepository.findByCode(projectCode)
                .orElseThrow();

        assertThat(project.createdBy()).isEqualTo(creatorId);

        assertThat(memberRepository.findByProjectIdAndUserId(project.id(), creatorId)).isPresent();

        assertThat(memberRepository.findByProjectIdAndUserId(project.id(), "forged_administrator")).isEmpty();
    }

    @Test
    void createProject_duplicateCode_doesNotCreateAdditionalMembership() throws Exception {

        createProject();

        var project = projectRepository.findByCode(projectCode)
                .orElseThrow();

        var before = memberRepository.findByProjectId(project.id());

        String secondCreator = creatorId + "_second";

        mockMvc.perform(post(PROJECTS_URL).with(user(secondCreator).authorities(new SimpleGrantedAuthority("PROJECT_CREATE")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest()))
                .andExpect(status().isConflict());

        assertThat(projectRepository.findByCode(projectCode)).contains(project);

        assertThat(memberRepository.findByProjectId(project.id())).containsExactlyInAnyOrderElementsOf(before);

        assertThat(memberRepository.findByProjectIdAndUserId(project.id(), secondCreator)).isEmpty();
    }

    @Test
    void createProject_withoutGlobalPermission_persistsNothing() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user(creatorId))
                .contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest()))
                .andExpect(status().isForbidden());

        assertThat(projectRepository.findByCode(projectCode)).isEmpty();
    }

    private void createProject() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user(creatorId).authorities(new SimpleGrantedAuthority("PROJECT_CREATE")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true));
    }

    private String projectRequest() {

        return """
               {
                   "projectCode": "%s",
                   "projectName": "Membership Integrity Test",
                   "ownerName": "Security Test Team",
                   "promotionMode": "SEQUENTIAL"
               }
               """.formatted(projectCode);
    }
}
