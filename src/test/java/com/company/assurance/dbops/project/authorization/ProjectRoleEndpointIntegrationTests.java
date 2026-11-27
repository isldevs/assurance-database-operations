package com.company.assurance.dbops.security;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.company.assurance.dbops.datasource.DataSourceSecretResolver;
import com.company.assurance.dbops.datasource.connection.DataSourceConnectionTester;
import com.company.assurance.dbops.fixture.ProjectMembershipFixture;
import com.company.assurance.dbops.fixture.ProjectMembershipFixtureConfiguration;
import com.company.assurance.dbops.fixture.ProjectMembershipTestFixture;
import com.company.assurance.dbops.project.authorization.ProjectPermission;
import com.company.assurance.dbops.project.authorization.ProjectPermissionMatrix;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ProjectMembershipFixtureConfiguration.class)
class ProjectRoleEndpointIntegrationTests {

    private static final String PROJECT_URL = "/api/v1/projects/{projectId}";

    private static final String MEMBERS_URL = PROJECT_URL + "/members";

    private static final String ENVIRONMENTS_URL = PROJECT_URL + "/environments";

    private static final String DATA_SOURCES_URL = PROJECT_URL + "/data-sources";

    private static final String CONNECTION_TEST_URL = DATA_SOURCES_URL + "/{projectDataSourceId}/test-connection";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ProjectMembershipTestFixture fixtureService;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private ProjectMemberRepository memberRepository;

    @MockitoBean
    private DataSourceSecretResolver secretResolver;

    @MockitoBean
    private DataSourceConnectionTester connectionTester;

    private ProjectMembershipFixture fixture;

    @BeforeEach
    void setUp() {

        fixture = fixtureService.create();
    }

    @AfterEach
    void tearDown() {

        if (fixture != null) {
            fixtureService.cleanup(fixture);
        }
    }

    // =====================================================
    // PROJECT_READ
    // =====================================================

    @ParameterizedTest(name = "{0} can read project details")
    @EnumSource(ProjectRole.class)
    void getProject_allEnabledRoles_returns200(ProjectRole role) throws Exception {

        mockMvc.perform(get(PROJECT_URL, fixture.projectAId()).with(user(resolveUser(role))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.projectCode").value(fixture.projectACode()));
    }

    @ParameterizedTest(name = "{0} can list environments")
    @EnumSource(ProjectRole.class)
    void listEnvironments_allEnabledRoles_returns200(ProjectRole role) throws Exception {

        mockMvc.perform(get(ENVIRONMENTS_URL, fixture.projectAId()).with(user(resolveUser(role))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isArray());
    }

    @ParameterizedTest(name = "{0} can list datasources")
    @EnumSource(ProjectRole.class)
    void listDataSources_allEnabledRoles_returns200(ProjectRole role) throws Exception {

        mockMvc.perform(get(DATA_SOURCES_URL, fixture.projectAId()).with(user(resolveUser(role))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isArray());

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =====================================================
    // MEMBER_MANAGE
    // =====================================================

    @ParameterizedTest(name = "{0} membership listing permission")
    @EnumSource(ProjectRole.class)
    void listMembers_enforcesRolePermission(ProjectRole role) throws Exception {

        var result = mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()).with(user(resolveUser(role))));

        if (isAllowed(role, ProjectPermission.MEMBER_MANAGE)) {

            result.andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.length()").value(5));

        } else {

            expectAccessDenied(result);
        }
    }

    @ParameterizedTest(name = "{0} membership creation permission")
    @EnumSource(ProjectRole.class)
    void addMember_enforcesRolePermission(ProjectRole role) throws Exception {

        String targetUserId = "role_test_" + UUID.randomUUID();

        var before = memberRepository.findByProjectId(fixture.projectAId());

        var result = mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(resolveUser(role)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "userId": "%s",
                             "role": "VIEWER"
                         }
                         """.formatted(targetUserId)));

        if (isAllowed(role, ProjectPermission.MEMBER_MANAGE)) {

            result.andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.userId").value(targetUserId))
                    .andExpect(jsonPath("$.data.role").value("VIEWER"));

            var member = memberRepository.findByProjectIdAndUserId(fixture.projectAId(), targetUserId)
                    .orElseThrow();

            assertThat(member.role()).isEqualTo(ProjectRole.VIEWER);

            assertThat(member.enabled()).isTrue();

        } else {

            expectAccessDenied(result);

            assertThat(memberRepository.findByProjectIdAndUserId(fixture.projectAId(), targetUserId)).isEmpty();

            assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyInAnyOrderElementsOf(before);
        }
    }

    // =====================================================
    // ENVIRONMENT_MANAGE
    // =====================================================

    @ParameterizedTest(name = "{0} cannot manage environments")
    @EnumSource(value = ProjectRole.class, names = {"DBA", "OPERATOR", "VIEWER"})
    void mapEnvironment_unauthorizedRole_returns403(ProjectRole role) throws Exception {

        var before = projectRepository.findEnvironments(fixture.projectAId());

        var projectBefore = projectRepository.findById(fixture.projectAId())
                .orElseThrow();

        expectAccessDenied(mockMvc.perform(post(ENVIRONMENTS_URL, fixture.projectAId()).with(user(resolveUser(role)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "environment": "UAT",
                             "enabled": true
                         }
                         """)));

        assertThat(projectRepository.findEnvironments(fixture.projectAId())).containsExactlyInAnyOrderElementsOf(before);

        assertThat(projectRepository.findById(fixture.projectAId())).contains(projectBefore);
    }

    // =====================================================
    // DATASOURCE_MANAGE
    // =====================================================

    @ParameterizedTest(name = "{0} datasource management permission")
    @EnumSource(ProjectRole.class)
    void mapDataSource_enforcesRolePermission(ProjectRole role) throws Exception {

        String unknownDataSourceCode = "UNKNOWN_" + UUID.randomUUID()
                .toString()
                .replace("-", "");

        var before = projectRepository.findDataSources(fixture.projectAId());

        var projectBefore = projectRepository.findById(fixture.projectAId())
                .orElseThrow();

        var result = mockMvc.perform(post(DATA_SOURCES_URL, fixture.projectAId()).with(user(resolveUser(role)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "environment": "UAT",
                             "dataSourceCode": "%s",
                             "schemaName": "public",
                             "jdbcUrl": "jdbc:postgresql://127.0.0.1:1/security_test",
                             "enabled": true
                         }
                         """.formatted(unknownDataSourceCode)));

        if (isAllowed(role, ProjectPermission.DATASOURCE_MANAGE)) {

            result.andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("DATA_SOURCE_NOT_FOUND"));

        } else {

            expectAccessDenied(result);
        }

        assertThat(projectRepository.findDataSources(fixture.projectAId())).containsExactlyInAnyOrderElementsOf(before);

        assertThat(projectRepository.findById(fixture.projectAId())).contains(projectBefore);

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =====================================================
    // CONNECTION_TEST
    // =====================================================

    @ParameterizedTest(name = "{0} connection test permission")
    @EnumSource(ProjectRole.class)
    void testConnection_enforcesRolePermission(ProjectRole role) throws Exception {

        String unknownMappingId = UUID.randomUUID()
                .toString();

        var result = mockMvc.perform(post(CONNECTION_TEST_URL, fixture.projectAId(), unknownMappingId).with(user(resolveUser(role))));

        if (isAllowed(role, ProjectPermission.CONNECTION_TEST)) {

            result.andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("PROJECT_DATA_SOURCE_NOT_FOUND"));

        } else {

            expectAccessDenied(result);
        }

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =====================================================
    // Helpers
    // =====================================================

    private static boolean isAllowed(ProjectRole role,
                                     ProjectPermission permission) {

        return ProjectPermissionMatrix.isAllowed(role, permission);
    }

    private static void expectAccessDenied(ResultActions result) throws Exception {

        result.andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_ACCESS_DENIED"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    private String resolveUser(ProjectRole role) {

        return switch (role) {
            case PROJECT_ADMIN -> fixture.adminA();
            case DBA -> fixture.dbaA();
            case OPERATOR -> fixture.operatorA();
            case VIEWER -> fixture.viewerA();
        };
    }
}
