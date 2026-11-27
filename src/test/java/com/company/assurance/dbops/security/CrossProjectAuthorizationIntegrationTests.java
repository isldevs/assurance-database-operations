package com.company.assurance.dbops.security;

import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ProjectMembershipFixtureConfiguration.class)
class CrossProjectAuthorizationIntegrationTests {

    private static final String PROJECTS_URL = "/api/v1/projects";

    private static final String PROJECT_URL = PROJECTS_URL + "/{projectId}";

    private static final String MEMBERS_URL = PROJECT_URL + "/members";

    private static final String MEMBER_ROLE_URL = MEMBERS_URL + "/{memberId}/role";

    private static final String MEMBER_STATUS_URL = MEMBERS_URL + "/{memberId}/status";

    private static final String ENVIRONMENTS_URL = PROJECT_URL + "/environments";

    private static final String DATA_SOURCES_URL = PROJECT_URL + "/data-sources";

    private static final String CONNECTION_TEST_URL = DATA_SOURCES_URL + "/{projectDataSourceId}/test-connection";

    private static final String PROJECT_ACCESS_DENIED = "PROJECT_ACCESS_DENIED";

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
    // Project discovery isolation
    // =====================================================

    @ParameterizedTest(name = "{0} can discover only their own project")
    @EnumSource(ProjectAActor.class)
    void listProjects_returnsOnlyAccessibleProjects(ProjectAActor actor) throws Exception {

        mockMvc.perform(get(PROJECTS_URL).with(user(resolveActor(actor))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].projectId").value(fixture.projectAId()))
                .andExpect(jsonPath("$.data[0].projectCode").value(fixture.projectACode()));
    }

    @Test
    void listProjects_projectBAdministrator_returnsOnlyProjectB() throws Exception {

        mockMvc.perform(get(PROJECTS_URL).with(user(fixture.adminB())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].projectId").value(fixture.projectBId()));
    }

    @Test
    void listProjects_nonMember_returnsEmptyList() throws Exception {

        mockMvc.perform(get(PROJECTS_URL).with(user(fixture.nonMember())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void listProjects_disabledMember_returnsEmptyList() throws Exception {

        mockMvc.perform(get(PROJECTS_URL).with(user(fixture.disabledA())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray())
                .andExpect(jsonPath("$.data").isEmpty());
    }

    // =====================================================
    // Project detail isolation
    // =====================================================

    @ParameterizedTest(name = "{0} cannot read Project B")
    @EnumSource(ProjectAActor.class)
    void getProject_otherProject_returns403(ProjectAActor actor) throws Exception {

        expectProjectAccessDenied(mockMvc.perform(get(PROJECT_URL, fixture.projectBId()).with(user(resolveActor(actor)))));
    }

    @ParameterizedTest(name = "{0} can read their own project")
    @EnumSource(ProjectAActor.class)
    void getProject_ownProject_returns200(ProjectAActor actor) throws Exception {

        mockMvc.perform(get(PROJECT_URL, fixture.projectAId()).with(user(resolveActor(actor))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.projectCode").value(fixture.projectACode()));
    }

    @Test
    void getProject_projectBAdministratorCannotReadProjectA() throws Exception {

        expectProjectAccessDenied(mockMvc.perform(get(PROJECT_URL, fixture.projectAId()).with(user(fixture.adminB()))));
    }

    @Test
    void getProject_unknownProjectDoesNotExposeExistence() throws Exception {

        expectProjectAccessDenied(mockMvc.perform(get(PROJECT_URL,
                                                      UUID.randomUUID()
                                                              .toString()).with(user(fixture.adminA()))));
    }

    // =====================================================
    // Cross-project membership listing
    // =====================================================

    @ParameterizedTest(name = "{0} cannot list Project B members")
    @EnumSource(ProjectAActor.class)
    void listMembers_otherProject_returns403(ProjectAActor actor) throws Exception {

        expectProjectAccessDenied(mockMvc.perform(get(MEMBERS_URL, fixture.projectBId()).with(user(resolveActor(actor)))));
    }

    // =====================================================
    // Cross-project membership creation
    // =====================================================

    @Test
    void addMember_projectAAdministratorCannotModifyProjectB() throws Exception {

        var before = memberRepository.findByProjectId(fixture.projectBId());

        String targetUserId = "cross_project_" + UUID.randomUUID();

        mockMvc.perform(post(MEMBERS_URL, fixture.projectBId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "userId": "%s",
                             "role": "PROJECT_ADMIN"
                         }
                         """.formatted(targetUserId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));

        assertThat(memberRepository.findByProjectIdAndUserId(fixture.projectBId(), targetUserId)).isEmpty();

        assertThat(memberRepository.findByProjectId(fixture.projectBId())).containsExactlyElementsOf(before);
    }

    @Test
    void addMember_projectBAdministratorCannotModifyProjectA() throws Exception {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminB()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "userId": "%s",
                             "role": "PROJECT_ADMIN"
                         }
                         """.formatted(fixture.adminB())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyElementsOf(before);
    }

    // =====================================================
    // Cross-project member ID substitution
    // =====================================================

    @Test
    void updateRole_foreignMemberId_returns404() throws Exception {

        var foreignMember = requireMember(fixture.projectBId(), fixture.viewerB());

        var beforeA = memberRepository.findByProjectId(fixture.projectAId());

        var beforeB = memberRepository.findByProjectId(fixture.projectBId());

        mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectAId(), foreignMember.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "PROJECT_ADMIN"
                         }
                         """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_NOT_FOUND"))
                .andExpect(jsonPath("$.data").doesNotExist());

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyElementsOf(beforeA);

        assertThat(memberRepository.findByProjectId(fixture.projectBId())).containsExactlyElementsOf(beforeB);
    }

    @Test
    void updateStatus_foreignMemberId_returns404() throws Exception {

        var foreignMember = requireMember(fixture.projectBId(), fixture.viewerB());

        var beforeA = memberRepository.findByProjectId(fixture.projectAId());

        var beforeB = memberRepository.findByProjectId(fixture.projectBId());

        mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), foreignMember.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "enabled": false
                         }
                         """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_NOT_FOUND"));

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyElementsOf(beforeA);

        assertThat(memberRepository.findByProjectId(fixture.projectBId())).containsExactlyElementsOf(beforeB);
    }

    // =====================================================
    // Cross-project path substitution
    // =====================================================

    @Test
    void updateRole_foreignProjectId_returns403() throws Exception {

        var foreignMember = requireMember(fixture.projectBId(), fixture.viewerB());

        expectProjectAccessDenied(mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectBId(), foreignMember.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "PROJECT_ADMIN"
                         }
                         """)));

        assertThat(requireMember(fixture.projectBId(), fixture.viewerB())).isEqualTo(foreignMember);
    }

    @Test
    void updateStatus_foreignProjectId_returns403() throws Exception {

        var foreignMember = requireMember(fixture.projectBId(), fixture.viewerB());

        expectProjectAccessDenied(mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectBId(), foreignMember.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "enabled": false
                         }
                         """)));

        assertThat(requireMember(fixture.projectBId(), fixture.viewerB())).isEqualTo(foreignMember);
    }

    @Test
    void updateStatus_projectBAdministratorCannotModifyProjectA() throws Exception {

        var member = requireMember(fixture.projectAId(), fixture.viewerA());

        expectProjectAccessDenied(mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), member.id()).with(user(fixture.adminB()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "enabled": false
                         }
                         """)));

        assertThat(requireMember(fixture.projectAId(), fixture.viewerA())).isEqualTo(member);
    }

    // =====================================================
    // Environment isolation
    // =====================================================

    @ParameterizedTest(name = "{0} cannot list Project B environments")
    @EnumSource(ProjectAActor.class)
    void listEnvironments_otherProject_returns403(ProjectAActor actor) throws Exception {

        expectProjectAccessDenied(mockMvc.perform(get(ENVIRONMENTS_URL, fixture.projectBId()).with(user(resolveActor(actor)))));
    }

    @Test
    void mapEnvironment_otherProject_returns403() throws Exception {

        var before = projectRepository.findEnvironments(fixture.projectBId());

        var projectBefore = projectRepository.findById(fixture.projectBId())
                .orElseThrow();

        expectProjectAccessDenied(mockMvc.perform(post(ENVIRONMENTS_URL, fixture.projectBId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "environment": "UAT",
                             "enabled": true
                         }
                         """)));

        assertThat(projectRepository.findEnvironments(fixture.projectBId())).containsExactlyElementsOf(before);

        assertThat(projectRepository.findById(fixture.projectBId())).contains(projectBefore);
    }

    // =====================================================
    // Datasource isolation
    // =====================================================

    @ParameterizedTest(name = "{0} cannot list Project B datasources")
    @EnumSource(ProjectAActor.class)
    void listDataSources_otherProject_returns403(ProjectAActor actor) throws Exception {

        expectProjectAccessDenied(mockMvc.perform(get(DATA_SOURCES_URL, fixture.projectBId()).with(user(resolveActor(actor)))));
    }

    @ParameterizedTest(name = "{0} cannot map Project B datasources")
    @EnumSource(value = ProjectAActor.class, names = {"ADMIN", "DBA"})
    void mapDataSource_otherProject_returns403(ProjectAActor actor) throws Exception {

        var before = projectRepository.findDataSources(fixture.projectBId());

        var projectBefore = projectRepository.findById(fixture.projectBId())
                .orElseThrow();

        expectProjectAccessDenied(mockMvc.perform(post(DATA_SOURCES_URL, fixture.projectBId()).with(user(resolveActor(actor)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "environment": "UAT",
                             "dataSourceCode": "SECURITY_CORE_DB",
                             "schemaName": "public",
                             "jdbcUrl": "jdbc:postgresql://127.0.0.1:1/security_test",
                             "enabled": true
                         }
                         """)));

        assertThat(projectRepository.findDataSources(fixture.projectBId())).containsExactlyElementsOf(before);

        assertThat(projectRepository.findById(fixture.projectBId())).contains(projectBefore);

        verifyNoInteractions(secretResolver, connectionTester);
    }

    @ParameterizedTest(name = "{0} cannot test Project B connections")
    @EnumSource(value = ProjectAActor.class, names = {"ADMIN", "DBA"})
    void testConnection_otherProject_returns403(ProjectAActor actor) throws Exception {

        expectProjectAccessDenied(mockMvc.perform(post(CONNECTION_TEST_URL,
                                                       fixture.projectBId(),
                                                       UUID.randomUUID()
                                                               .toString()).with(user(resolveActor(actor)))));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =====================================================
    // Metadata leakage protection
    // =====================================================

    @Test
    void getProject_deniedResponseDoesNotExposeProjectMetadata() throws Exception {

        var response = mockMvc.perform(get(PROJECT_URL, fixture.projectBId()).with(user(fixture.adminA())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn()
                .getResponse();

        assertNoSensitiveInformation(response.getContentAsString());
    }

    @Test
    void listDataSources_deniedResponseDoesNotExposeCredentials() throws Exception {

        var response = mockMvc.perform(get(DATA_SOURCES_URL, fixture.projectBId()).with(user(fixture.dbaA())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn()
                .getResponse();

        assertNoSensitiveInformation(response.getContentAsString());

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =====================================================
    // Test helpers
    // =====================================================

    private void expectProjectAccessDenied(ResultActions result) throws Exception {

        result.andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    private ProjectMember requireMember(String projectId,
                                        String userId) {

        return memberRepository.findByProjectIdAndUserId(projectId, userId)
                .orElseThrow();
    }

    private String resolveActor(ProjectAActor actor) {

        return switch (actor) {
            case ADMIN -> fixture.adminA();
            case DBA -> fixture.dbaA();
            case VIEWER -> fixture.viewerA();
        };
    }

    private void assertNoSensitiveInformation(String responseBody) {

        assertThat(responseBody).doesNotContain(fixture.projectBId())
                .doesNotContain(fixture.projectBCode())
                .doesNotContain(fixture.adminB())
                .doesNotContain(fixture.viewerB())
                .doesNotContain(fixture.dbaB())
                .doesNotContainIgnoringCase("jdbc:postgresql:")
                .doesNotContainIgnoringCase("jdbc:oracle:")
                .doesNotContainIgnoringCase("password")
                .doesNotContainIgnoringCase("secretRef")
                .doesNotContainIgnoringCase("vaultToken")
                .doesNotContainIgnoringCase("accessToken")
                .doesNotContainIgnoringCase("stackTrace");
    }

    private enum ProjectAActor {
        ADMIN, DBA, VIEWER
    }
}
