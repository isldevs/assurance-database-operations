package com.company.assurance.dbops.security;

import java.util.List;

import com.company.assurance.dbops.fixture.ProjectMembershipFixture;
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
import org.springframework.test.web.servlet.ResultActions;

import com.company.assurance.dbops.fixture.ProjectMembershipFixtureConfiguration;
import com.company.assurance.dbops.fixture.ProjectMembershipTestFixture;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ProjectMembershipFixtureConfiguration.class)
class LastProjectAdministratorIntegrationTests {

    private static final String MEMBER_ROLE_URL = "/api/v1/projects/{projectId}/members/{memberId}/role";

    private static final String MEMBER_STATUS_URL = "/api/v1/projects/{projectId}/members/{memberId}/status";

    private static final String LAST_ADMINISTRATOR_ERROR = "LAST_PROJECT_ADMINISTRATOR";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ProjectMemberRepository memberRepository;

    @Autowired
    private ProjectMembershipTestFixture testFixture;

    private ProjectMembershipFixture fixture;

    @BeforeEach
    void setUp() {

        fixture = testFixture.create();

        assertThat(memberRepository.countActiveAdministrators(fixture.projectAId())).isEqualTo(1L);

        assertThat(memberRepository.countActiveAdministrators(fixture.projectBId())).isEqualTo(1L);
    }

    @AfterEach
    void tearDown() {

        if (fixture != null) {
            testFixture.cleanup(fixture);
        }
    }

    // ---------------------------------------------------------
    // Last administrator protection
    // ---------------------------------------------------------

    @Test
    void disableLastAdministrator_returns409() throws Exception {

        var administrator = requireMember(fixture.adminA());
        var before = snapshotMemberships();

        updateStatus(fixture.adminA(), administrator.id(), false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(LAST_ADMINISTRATOR_ERROR))
                .andExpect(jsonPath("$.error.message").value("At least one enabled project administrator is required"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        assertMembershipsUnchanged(before);
        assertActiveAdministratorCount(1L);
    }

    @ParameterizedTest
    @EnumSource(value = ProjectRole.class, names = {"DBA", "OPERATOR", "VIEWER"})
    void demoteLastAdministrator_returns409(ProjectRole targetRole) throws Exception {

        var administrator = requireMember(fixture.adminA());
        var before = snapshotMemberships();

        updateRole(fixture.adminA(), administrator.id(), targetRole).andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(LAST_ADMINISTRATOR_ERROR));

        assertMembershipsUnchanged(before);
        assertActiveAdministratorCount(1L);
    }

    // ---------------------------------------------------------
    // Disabled administrator exclusion
    // ---------------------------------------------------------

    @Test
    void disableLastAdministrator_whenOtherAdministratorDisabled_returns409() throws Exception {

        prepareDisabledAdministrator();

        var administrator = requireMember(fixture.adminA());
        var before = snapshotMemberships();

        updateStatus(fixture.adminA(), administrator.id(), false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value(LAST_ADMINISTRATOR_ERROR));

        assertMembershipsUnchanged(before);
        assertActiveAdministratorCount(1L);
    }

    @Test
    void demoteLastAdministrator_whenOtherAdministratorDisabled_returns409() throws Exception {

        prepareDisabledAdministrator();

        var administrator = requireMember(fixture.adminA());
        var before = snapshotMemberships();

        updateRole(fixture.adminA(), administrator.id(), ProjectRole.DBA).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value(LAST_ADMINISTRATOR_ERROR));

        assertMembershipsUnchanged(before);
        assertActiveAdministratorCount(1L);
    }

    // ---------------------------------------------------------
    // Cross-project administrator isolation
    // ---------------------------------------------------------

    @Test
    void disableLastAdministrator_whenAnotherProjectHasAdministrator_returns409() throws Exception {

        var administrator = requireMember(fixture.adminA());

        var beforeA = snapshotMemberships();
        var beforeB = memberRepository.findByProjectId(fixture.projectBId());

        updateStatus(fixture.adminA(), administrator.id(), false).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value(LAST_ADMINISTRATOR_ERROR));

        assertMembershipsUnchanged(beforeA);

        assertThat(memberRepository.findByProjectId(fixture.projectBId())).containsExactlyInAnyOrderElementsOf(beforeB);

        assertActiveAdministratorCount(1L);

        assertThat(memberRepository.countActiveAdministrators(fixture.projectBId())).isEqualTo(1L);
    }

    @Test
    void demoteLastAdministrator_whenAnotherProjectHasAdministrator_returns409() throws Exception {

        var administrator = requireMember(fixture.adminA());

        var beforeA = snapshotMemberships();
        var beforeB = memberRepository.findByProjectId(fixture.projectBId());

        updateRole(fixture.adminA(), administrator.id(), ProjectRole.VIEWER).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value(LAST_ADMINISTRATOR_ERROR));

        assertMembershipsUnchanged(beforeA);

        assertThat(memberRepository.findByProjectId(fixture.projectBId())).containsExactlyInAnyOrderElementsOf(beforeB);

        assertActiveAdministratorCount(1L);

        assertThat(memberRepository.countActiveAdministrators(fixture.projectBId())).isEqualTo(1L);
    }

    // ---------------------------------------------------------
    // Multiple enabled administrators
    // ---------------------------------------------------------

    @Test
    void disableAdministrator_whenAnotherAdministratorEnabled_returns200() throws Exception {

        promoteViewerToAdministrator();

        var before = requireMember(fixture.adminA());

        updateStatus(fixture.adminA(), before.id(), false).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.enabled").value(false));

        var after = requireMember(fixture.adminA());

        assertThat(after.enabled()).isFalse();
        assertThat(after.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);

        assertCreationAuditUnchanged(before, after);
        assertActiveAdministratorCount(1L);

        assertThat(requireMember(fixture.viewerA()).enabled()).isTrue();
        assertThat(requireMember(fixture.viewerA()).role()).isEqualTo(ProjectRole.PROJECT_ADMIN);
    }

    @Test
    void demoteAdministrator_whenAnotherAdministratorEnabled_returns200() throws Exception {

        promoteViewerToAdministrator();

        var before = requireMember(fixture.adminA());

        updateRole(fixture.adminA(), before.id(), ProjectRole.DBA).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.role").value("DBA"));

        var after = requireMember(fixture.adminA());

        assertThat(after.role()).isEqualTo(ProjectRole.DBA);
        assertThat(after.enabled()).isTrue();

        assertCreationAuditUnchanged(before, after);
        assertActiveAdministratorCount(1L);

        assertThat(requireMember(fixture.viewerA()).role()).isEqualTo(ProjectRole.PROJECT_ADMIN);
    }

    // ---------------------------------------------------------
    // Idempotent updates
    // ---------------------------------------------------------

    @Test
    void updateLastAdministratorWithSameRole_returns200() throws Exception {

        var administrator = requireMember(fixture.adminA());
        var before = snapshotMemberships();

        updateRole(fixture.adminA(), administrator.id(), ProjectRole.PROJECT_ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.role").value("PROJECT_ADMIN"));

        assertMembershipsUnchanged(before);
        assertActiveAdministratorCount(1L);
    }

    @Test
    void updateLastAdministratorWithSameStatus_returns200() throws Exception {

        var administrator = requireMember(fixture.adminA());
        var before = snapshotMemberships();

        updateStatus(fixture.adminA(), administrator.id(), true).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.enabled").value(true));

        assertMembershipsUnchanged(before);
        assertActiveAdministratorCount(1L);
    }

    // ---------------------------------------------------------
    // Administrator promotion and recovery
    // ---------------------------------------------------------

    @Test
    void promoteEnabledMemberToAdministrator_returns200() throws Exception {

        var before = requireMember(fixture.viewerA());

        updateRole(fixture.adminA(), before.id(), ProjectRole.PROJECT_ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.role").value("PROJECT_ADMIN"));

        var after = requireMember(fixture.viewerA());

        assertThat(after.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);
        assertThat(after.enabled()).isTrue();

        assertCreationAuditUnchanged(before, after);
        assertActiveAdministratorCount(2L);
    }

    @Test
    void reEnableDisabledAdministrator_returns200() throws Exception {

        prepareDisabledAdministrator();

        var before = requireMember(fixture.disabledA());

        updateStatus(fixture.adminA(), before.id(), true).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.enabled").value(true));

        var after = requireMember(fixture.disabledA());

        assertThat(after.enabled()).isTrue();
        assertThat(after.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);

        assertCreationAuditUnchanged(before, after);
        assertActiveAdministratorCount(2L);
    }

    @Test
    void demoteDisabledAdministrator_returns200() throws Exception {

        prepareDisabledAdministrator();

        var before = requireMember(fixture.disabledA());

        updateRole(fixture.adminA(), before.id(), ProjectRole.VIEWER).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.role").value("VIEWER"));

        var after = requireMember(fixture.disabledA());

        assertThat(after.role()).isEqualTo(ProjectRole.VIEWER);
        assertThat(after.enabled()).isFalse();

        assertCreationAuditUnchanged(before, after);
        assertActiveAdministratorCount(1L);
    }

    // ---------------------------------------------------------
    // Revoked administrator authority
    // ---------------------------------------------------------

    @Test
    void disabledAdministratorCannotManageMemberships_returns403() throws Exception {

        promoteViewerToAdministrator();

        var administrator = requireMember(fixture.adminA());

        updateStatus(fixture.viewerA(), administrator.id(), false).andExpect(status().isOk());

        assertThat(requireMember(fixture.adminA()).enabled()).isFalse();

        var before = snapshotMemberships();
        var remainingAdministrator = requireMember(fixture.viewerA());

        updateRole(fixture.adminA(), remainingAdministrator.id(), ProjectRole.VIEWER).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_ACCESS_DENIED"));

        assertMembershipsUnchanged(before);
        assertActiveAdministratorCount(1L);
    }

    @Test
    void demotedAdministratorCannotManageMemberships_returns403() throws Exception {

        promoteViewerToAdministrator();

        var administrator = requireMember(fixture.adminA());

        updateRole(fixture.viewerA(), administrator.id(), ProjectRole.DBA).andExpect(status().isOk());

        assertThat(requireMember(fixture.adminA()).role()).isEqualTo(ProjectRole.DBA);

        var before = snapshotMemberships();
        var remainingAdministrator = requireMember(fixture.viewerA());

        updateStatus(fixture.adminA(), remainingAdministrator.id(), false).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_ACCESS_DENIED"));

        assertMembershipsUnchanged(before);
        assertActiveAdministratorCount(1L);
    }

    // ---------------------------------------------------------
    // Fixture preparation
    // ---------------------------------------------------------

    private void promoteViewerToAdministrator() throws Exception {

        var member = requireMember(fixture.viewerA());

        updateRole(fixture.adminA(), member.id(), ProjectRole.PROJECT_ADMIN).andExpect(status().isOk());

        var promoted = requireMember(fixture.viewerA());

        assertThat(promoted.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);
        assertThat(promoted.enabled()).isTrue();

        assertActiveAdministratorCount(2L);
    }

    private void prepareDisabledAdministrator() throws Exception {

        var member = requireMember(fixture.disabledA());

        assertThat(member.enabled()).isFalse();

        updateRole(fixture.adminA(), member.id(), ProjectRole.PROJECT_ADMIN).andExpect(status().isOk());

        var administrator = requireMember(fixture.disabledA());

        assertThat(administrator.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);
        assertThat(administrator.enabled()).isFalse();

        assertActiveAdministratorCount(1L);
    }

    // ---------------------------------------------------------
    // HTTP request helpers
    // ---------------------------------------------------------

    private ResultActions updateRole(String actorId,
                                     String memberId,
                                     ProjectRole role) throws Exception {

        return mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectAId(), memberId).with(user(actorId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {"role": "%s"}
                         """.formatted(role.name())));
    }

    private ResultActions updateStatus(String actorId,
                                       String memberId,
                                       boolean enabled) throws Exception {

        return mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), memberId).with(user(actorId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {"enabled": %s}
                         """.formatted(enabled)));
    }

    // ---------------------------------------------------------
    // Database assertion helpers
    // ---------------------------------------------------------

    private ProjectMember requireMember(String userId) {

        return memberRepository.findByProjectIdAndUserId(fixture.projectAId(), userId)
                .orElseThrow(() -> new AssertionError("Expected fixture membership does not exist: " + userId));
    }

    private List<ProjectMember> snapshotMemberships() {

        return memberRepository.findByProjectId(fixture.projectAId());
    }

    private void assertMembershipsUnchanged(List<ProjectMember> before) {

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyInAnyOrderElementsOf(before);
    }

    private void assertActiveAdministratorCount(long expected) {

        assertThat(memberRepository.countActiveAdministrators(fixture.projectAId())).isEqualTo(expected);
    }

    private static void assertCreationAuditUnchanged(ProjectMember before,
                                                     ProjectMember after) {

        assertThat(after.id()).isEqualTo(before.id());
        assertThat(after.projectId()).isEqualTo(before.projectId());
        assertThat(after.userId()).isEqualTo(before.userId());
        assertThat(after.createdBy()).isEqualTo(before.createdBy());
        assertThat(after.createdAt()).isEqualTo(before.createdAt());
    }
}
