package com.company.assurance.dbops.security;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.company.assurance.dbops.fixture.ProjectMembershipFixture;
import com.company.assurance.dbops.fixture.ProjectMembershipFixtureConfiguration;
import com.company.assurance.dbops.fixture.ProjectMembershipTestFixture;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ProjectMembershipFixtureConfiguration.class)
class ProjectMembershipIntegrityIntegrationTests {

    private static final String MEMBERS_URL = "/api/v1/projects/{projectId}/members";

    private static final String MEMBER_ROLE_URL = MEMBERS_URL + "/{memberId}/role";

    private static final String MEMBER_STATUS_URL = MEMBERS_URL + "/{memberId}/status";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbcClient;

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
    // Duplicate membership protection
    // =====================================================

    @Test
    void addMember_existingMember_returns409() throws Exception {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.viewerA(), ProjectRole.VIEWER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_ALREADY_EXISTS"));

        assertMembershipsUnchanged(before);
    }

    @Test
    void addMember_existingMemberWithDifferentRole_returns409() throws Exception {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.viewerA(), ProjectRole.PROJECT_ADMIN)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_ALREADY_EXISTS"));

        assertMembershipsUnchanged(before);

        assertThat(requireMember(fixture.viewerA()).role()).isEqualTo(ProjectRole.VIEWER);
    }

    @Test
    void addMember_disabledMember_returns409() throws Exception {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.disabledA(), ProjectRole.PROJECT_ADMIN)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_ALREADY_EXISTS"));

        assertMembershipsUnchanged(before);

        assertThat(requireMember(fixture.disabledA()).enabled()).isFalse();
    }

    @Test
    void addMember_existingUserWithSurroundingWhitespace_returns409() throws Exception {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest("  " + fixture.viewerA() + "  ", ProjectRole.VIEWER)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_ALREADY_EXISTS"));

        assertMembershipsUnchanged(before);
    }

    @Test
    void addMember_userBelongingToAnotherProject_returns201() throws Exception {

        var originalMembership = memberRepository.findByProjectIdAndUserId(fixture.projectBId(), fixture.viewerB())
                .orElseThrow();

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.viewerB(), ProjectRole.OPERATOR)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.userId").value(fixture.viewerB()))
                .andExpect(jsonPath("$.data.role").value("OPERATOR"));

        assertThat(requireMember(fixture.viewerB()).role()).isEqualTo(ProjectRole.OPERATOR);

        assertThat(memberRepository.findByProjectIdAndUserId(fixture.projectBId(), fixture.viewerB())).contains(originalMembership);
    }

    // =====================================================
    // Request validation
    // =====================================================

    @ParameterizedTest
    @MethodSource("invalidMemberRequests")
    void addMember_invalidRequest_returns400(String request) throws Exception {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").isNotEmpty())
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        assertMembershipsUnchanged(before);
    }

    private static Stream<String> invalidMemberRequests() {

        return Stream.of("""
                         {"userId": "", "role": "VIEWER"}
                         """, """
                              {"userId": "   ", "role": "VIEWER"}
                              """, """
                                   {"userId": null, "role": "VIEWER"}
                                   """, """
                                        {"role": "VIEWER"}
                                        """, """
                                             {"userId": "test_user", "role": null}
                                             """, """
                                                  {"userId": "test_user"}
                                                  """, """
                                                       {"userId": "test_user", "role": "SUPER_ADMIN"}
                                                       """, """
                                                            {"userId": "%s", "role": "VIEWER"}
                                                            """.formatted("x".repeat(129)), """
                                                                                            {"userId":
                                                                                            """);
    }

    @ParameterizedTest
    @MethodSource("invalidRoleRequests")
    void updateRole_invalidRequest_returns400(String request) throws Exception {

        var member = requireMember(fixture.viewerA());

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectAId(), member.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").isNotEmpty())
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        assertMembershipsUnchanged(before);
    }

    private static Stream<String> invalidRoleRequests() {

        return Stream.of("{}", """
                               {"role": null}
                               """, """
                                    {"role": "SUPER_ADMIN"}
                                    """);
    }

    @ParameterizedTest
    @MethodSource("invalidStatusRequests")
    void updateStatus_invalidRequest_returns400(String request) throws Exception {

        var member = requireMember(fixture.viewerA());

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), member.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(request))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").isNotEmpty())
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        assertMembershipsUnchanged(before);
    }

    private static Stream<String> invalidStatusRequests() {

        return Stream.of("{}", """
                               {"enabled": null}
                               """);
    }

    // =====================================================
    // Database constraint verification
    // =====================================================

    @Test
    void insert_duplicateProjectAndUser_violatesUniqueConstraint() {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        assertThatThrownBy(() -> insertRawMember(UUID.randomUUID()
                .toString(), fixture.projectAId(), fixture.viewerA(), "PROJECT_ADMIN")).isInstanceOf(DuplicateKeyException.class);

        assertMembershipsUnchanged(before);
    }

    @Test
    void insert_unknownProject_violatesForeignKeyConstraint() {

        String unknownProjectId = UUID.randomUUID()
                .toString();
        String memberId = UUID.randomUUID()
                .toString();

        assertThatThrownBy(() -> insertRawMember(memberId, unknownProjectId, fixture.nonMember(), "VIEWER")).isInstanceOf(
                                                                                                                          DataIntegrityViolationException.class);

        assertThat(memberRepository.findByProjectId(unknownProjectId)).isEmpty();
    }

    @Test
    void insert_duplicateMemberId_violatesPrimaryKeyConstraint() {

        var existing = requireMember(fixture.viewerA());

        var before = memberRepository.findByProjectId(fixture.projectAId());

        assertThatThrownBy(() -> insertRawMember(existing.id(), fixture.projectAId(), fixture.nonMember(), "VIEWER")).isInstanceOf(DuplicateKeyException.class);

        assertMembershipsUnchanged(before);
    }

    @Test
    void updateRole_promoteViewerToAdministrator_returns200() throws Exception {

        var before = requireMember(fixture.viewerA());

        mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectAId(), before.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {"role": "PROJECT_ADMIN"}
                         """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.role").value("PROJECT_ADMIN"));

        var after = requireMember(fixture.viewerA());

        assertThat(after.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);
        assertThat(after.enabled()).isTrue();

        assertThat(memberRepository.countActiveAdministrators(fixture.projectAId())).isEqualTo(2L);

        assertCreationAuditUnchanged(before, after);
    }

    // =====================================================
    // Audit field integrity
    // =====================================================

    @Test
    void updateRole_preservesOriginalCreationAuditFields() throws Exception {

        var member = requireMember(fixture.viewerA());

        // Deterministic historical timestamp.
        Instant originalCreatedAt = Instant.parse("2020-01-01T00:00:00Z");

        jdbcClient.sql("""
                       UPDATE db_project_member
                       SET created_at = :createdAt
                       WHERE project_id = :projectId
                         AND id = :memberId
                       """)
                .param("createdAt", Timestamp.from(originalCreatedAt))
                .param("projectId", fixture.projectAId())
                .param("memberId", member.id())
                .update();

        var before = requireMember(fixture.viewerA());

        mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectAId(), before.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {"role": "DBA"}
                         """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("DBA"));

        var after = requireMember(fixture.viewerA());

        assertThat(after.role()).isEqualTo(ProjectRole.DBA);
        assertThat(after.enabled()).isEqualTo(before.enabled());

        assertCreationAuditUnchanged(before, after);
    }

    @Test
    void updateStatus_preservesOriginalCreationAuditFields() throws Exception {

        var before = requireMember(fixture.viewerA());

        mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), before.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {"enabled": false}
                         """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));

        var after = requireMember(fixture.viewerA());

        assertThat(after.enabled()).isFalse();
        assertThat(after.role()).isEqualTo(before.role());

        assertCreationAuditUnchanged(before, after);
    }

    @Test
    void updateRole_sameRole_doesNotModifyMembership() throws Exception {

        var before = requireMember(fixture.viewerA());

        mockMvc.perform(patch(MEMBER_ROLE_URL, fixture.projectAId(), before.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {"role": "VIEWER"}
                         """))
                .andExpect(status().isOk());

        assertThat(requireMember(fixture.viewerA())).isEqualTo(before);
    }

    @Test
    void updateStatus_sameStatus_doesNotModifyMembership() throws Exception {

        var before = requireMember(fixture.viewerA());

        mockMvc.perform(patch(MEMBER_STATUS_URL, fixture.projectAId(), before.id()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {"enabled": true}
                         """))
                .andExpect(status().isOk());

        assertThat(requireMember(fixture.viewerA())).isEqualTo(before);
    }

    @Test
    void insert_unsupportedRole_violatesCheckConstraint() {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        assertThatThrownBy(() -> insertRawMember(UUID.randomUUID()
                .toString(), fixture.projectAId(), fixture.nonMember(), "SUPER_ADMIN")).isInstanceOf(DataIntegrityViolationException.class);

        assertMembershipsUnchanged(before);
    }

    @Test
    void insert_nullRole_violatesNotNullConstraint() {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        assertThatThrownBy(() -> insertRawMember(UUID.randomUUID()
                .toString(), fixture.projectAId(), fixture.nonMember(), null)).isInstanceOf(DataIntegrityViolationException.class);

        assertMembershipsUnchanged(before);
    }

    @Test
    void inspectMembershipDatabaseConstraints() {

        var constraints = jdbcClient.sql("""
                                         SELECT tc.constraint_name,
                                                tc.constraint_type,
                                                cc.check_clause
                                         FROM information_schema.table_constraints tc
                                         LEFT JOIN information_schema.check_constraints cc
                                                ON tc.constraint_catalog = cc.constraint_catalog
                                               AND tc.constraint_schema = cc.constraint_schema
                                               AND tc.constraint_name = cc.constraint_name
                                         WHERE LOWER(tc.table_name) = 'db_project_member'
                                         ORDER BY tc.constraint_type,
                                                  tc.constraint_name
                                         """)
                .query()
                .listOfRows();

        constraints.forEach(System.out::println);

        assertThat(constraints).isNotEmpty();
    }

    @Test
    void addMember_unsupportedRole_returnsInvalidRequestBody() throws Exception {

        var before = memberRepository.findByProjectId(fixture.projectAId());

        mockMvc.perform(post(MEMBERS_URL, fixture.projectAId()).with(user(fixture.adminA()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "userId": "test_user",
                             "role": "SUPER_ADMIN"
                         }
                         """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST_BODY"))
                .andExpect(jsonPath("$.error.message").value("Request body is malformed or contains invalid values."))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        assertMembershipsUnchanged(before);
    }

    // =====================================================
    // Test helpers
    // =====================================================

    private ProjectMember requireMember(String userId) {

        return memberRepository.findByProjectIdAndUserId(fixture.projectAId(), userId)
                .orElseThrow();
    }

    private void assertMembershipsUnchanged(java.util.List<ProjectMember> before) {

        assertThat(memberRepository.findByProjectId(fixture.projectAId())).containsExactlyInAnyOrderElementsOf(before);
    }

    private static void assertCreationAuditUnchanged(ProjectMember before,
                                                     ProjectMember after) {

        assertThat(after.id()).isEqualTo(before.id());
        assertThat(after.projectId()).isEqualTo(before.projectId());
        assertThat(after.userId()).isEqualTo(before.userId());
        assertThat(after.createdBy()).isEqualTo(before.createdBy());
        assertThat(after.createdAt()).isEqualTo(before.createdAt());
    }

    private void insertRawMember(String memberId,
                                 String projectId,
                                 String userId,
                                 String role) {

        jdbcClient.sql("""
                       INSERT INTO db_project_member (
                           id,
                           project_id,
                           user_id,
                           role_code,
                           enabled,
                           created_by,
                           created_at
                       )
                       VALUES (
                           :id,
                           :projectId,
                           :userId,
                           :role,
                           :enabled,
                           :createdBy,
                           :createdAt
                       )
                       """)
                .param("id", memberId)
                .param("projectId", projectId)
                .param("userId", userId)
                .param("role", role)
                .param("enabled", true)
                .param("createdBy", fixture.adminA())
                .param("createdAt", Timestamp.from(Instant.now()))
                .update();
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
}
