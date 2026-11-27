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
import org.springframework.test.web.servlet.MockMvc;

import com.company.assurance.dbops.fixture.ProjectMembershipFixture;
import com.company.assurance.dbops.fixture.ProjectMembershipFixtureConfiguration;
import com.company.assurance.dbops.fixture.ProjectMembershipTestFixture;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;

import static org.assertj.core.api.Assertions.assertThat;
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
class ProjectMembershipAuthorizationIntegrationTests {

    private static final String MEMBERS_URL = "/api/v1/projects/{projectId}/members";

    private static final String MEMBER_ROLE_URL = MEMBERS_URL + "/{memberId}/role";

    private static final String MEMBER_STATUS_URL = MEMBERS_URL + "/{memberId}/status";

    private static final String PROJECT_ACCESS_DENIED = "PROJECT_ACCESS_DENIED";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ProjectMembershipTestFixture fixtureService;

    @Autowired
    private ProjectMemberRepository memberRepository;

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
    // Authentication
    // =====================================================

    @Test
    void listMembers_anonymousUser_returns401() throws Exception {

        mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void addMember_anonymousUser_returns401() throws Exception {

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(newUserId(), ProjectRole.VIEWER)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    // =====================================================
    // Membership listing
    // =====================================================

    @Test
    void listMembers_projectAdministrator_returns200() throws Exception {

        mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(5));
    }

    @ParameterizedTest(name = "{0} cannot list project members")
    @EnumSource(UnauthorizedActor.class)
    void listMembers_unauthorizedActor_returns403(UnauthorizedActor actor) throws Exception {

        mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()).with(user(resolveActor(actor))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    // =====================================================
    // Membership creation
    // =====================================================

    @Test
    void addMember_projectAdministrator_returns201() throws Exception {

        String targetUserId = newUserId();

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(targetUserId, ProjectRole.VIEWER)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.projectId").value(fixture.projectAId()))
                .andExpect(jsonPath("$.data.userId").value(targetUserId))
                .andExpect(jsonPath("$.data.role").value("VIEWER"))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.createdBy").value(fixture.adminA()));

        var persisted = requireMember(fixture.projectAId(), targetUserId);

        assertThat(persisted.role()).isEqualTo(ProjectRole.VIEWER);
        assertThat(persisted.enabled()).isTrue();
        assertThat(persisted.createdBy()).isEqualTo(fixture.adminA());
    }

    @ParameterizedTest(name = "{0} cannot add project members")
    @EnumSource(UnauthorizedActor.class)
    void addMember_unauthorizedActor_returns403(UnauthorizedActor actor) throws Exception {

        String targetUserId = newUserId();

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(resolveActor(actor)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(targetUserId, ProjectRole.PROJECT_ADMIN)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));

        assertThat(memberRepository.findByProjectIdAndUserId(fixture.projectAId(), targetUserId)).isEmpty();

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyElementsOf(before);
    }

    // =====================================================
    // Role updates
    // =====================================================

    @Test
    void updateRole_projectAdministrator_returns200() throws Exception {

        var member = requireMember(fixture.projectAId(), fixture.viewerA());

        mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectAId(), member.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "DBA"
                         }
                         """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.memberId").value(member.id()))
                .andExpect(jsonPath("$.data.role").value("DBA"));

        var persisted = requireMember(fixture.projectAId(), fixture.viewerA());

        assertThat(persisted.role()).isEqualTo(ProjectRole.DBA);
        assertThat(persisted.enabled()).isTrue();
    }

    @ParameterizedTest(name = "{0} cannot update project member roles")
    @EnumSource(UnauthorizedActor.class)
    void updateRole_unauthorizedActor_returns403(UnauthorizedActor actor) throws Exception {

        var member = requireMember(fixture.projectAId(), fixture.viewerA());

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectAId(), member.id()).with(user(resolveActor(actor)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "PROJECT_ADMIN"
                         }
                         """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));

        assertThat(requireMember(fixture.projectAId(), fixture.viewerA())).isEqualTo(member);

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyElementsOf(before);
    }

    // =====================================================
    // Membership status updates
    // =====================================================

    @Test
    void updateStatus_projectAdministrator_disablesMember() throws Exception {

        var member = requireMember(fixture.projectAId(), fixture.viewerA());

        mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), member.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "enabled": false
                         }
                         """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.enabled").value(false));

        var persisted = requireMember(fixture.projectAId(), fixture.viewerA());

        assertThat(persisted.enabled()).isFalse();
        assertThat(persisted.role()).isEqualTo(ProjectRole.VIEWER);
    }

    @Test
    void updateStatus_projectAdministrator_enablesMember() throws Exception {

        var member = requireMember(fixture.projectAId(), fixture.disabledA());

        mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), member.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "enabled": true
                         }
                         """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true));

        assertThat(requireMember(fixture.projectAId(), fixture.disabledA()).enabled()).isTrue();
    }

    @ParameterizedTest(name = "{0} cannot disable project members")
    @EnumSource(UnauthorizedActor.class)
    void updateStatus_unauthorizedActor_returns403(UnauthorizedActor actor) throws Exception {

        var member = requireMember(fixture.projectAId(), fixture.viewerA());

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), member.id()).with(user(resolveActor(actor)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "enabled": false
                         }
                         """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));

        assertThat(requireMember(fixture.projectAId(), fixture.viewerA())).isEqualTo(member);

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyElementsOf(before);
    }

    // =====================================================
    // Identity spoofing
    // =====================================================

    @Test
    void listMembers_forgedAdministratorHeaders_returns403() throws Exception {

        mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()).with(user(fixture.nonMember()))
                .header("X-User-Id", fixture.adminA())
                .header("X-User-Role", "PROJECT_ADMIN"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));
    }

    @Test
    void listMembers_globalAuthorityCannotReplaceProjectMembership() throws Exception {

        mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()).with(user(fixture.nonMember()).roles("PROJECT_ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));
    }

    // =====================================================
    // Resource existence protection
    // =====================================================

    @Test
    void listMembers_unknownProject_returns403() throws Exception {

        mockMvc.perform(get(MEMBERS_URL,
                            UUID.randomUUID()
                                    .toString()).with(user(fixture.adminA())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));
    }

    @Test
    void updateRole_unknownMember_returns404() throws Exception {

        mockMvc.perform(patch(MEMBER_ROLE_URL,
                              fixture.projectAId(),
                              UUID.randomUUID()
                                      .toString()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "DBA"
                         }
                         """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_NOT_FOUND"));
    }

    // =====================================================
    // Test helpers
    // =====================================================

    private ProjectMember requireMember(String projectId,
                                        String userId) {

        return memberRepository.findByProjectIdAndUserId(projectId, userId)
                .orElseThrow();
    }

    private String resolveActor(UnauthorizedActor actor) {

        return switch (actor) {
            case NON_MEMBER -> fixture.nonMember();
            case DISABLED_MEMBER -> fixture.disabledA();
            case VIEWER -> fixture.viewerA();
            case DBA -> fixture.dbaA();
            case OTHER_PROJECT_ADMIN -> fixture.adminB();
        };
    }

    private static String newUserId() {

        return "test_user_" + UUID.randomUUID();
    }

    private static String memberRequest(String userId,
                                        ProjectRole role) {

        return """
               {
                   "userId": "%s",
                   "role": "%s"
               }
               """.formatted(userId, role.name());
    }

    private enum UnauthorizedActor {
        NON_MEMBER, DISABLED_MEMBER, VIEWER, DBA, OTHER_PROJECT_ADMIN
    }
}
