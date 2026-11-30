package com.company.assurance.dbops.security;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.company.assurance.dbops.fixture.ProjectMembershipFixture;
import com.company.assurance.dbops.fixture.ProjectMembershipFixtureConfiguration;
import com.company.assurance.dbops.fixture.ProjectMembershipTestFixture;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.support.SignedJwtTestSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles(SecurityProfiles.OAUTH2_TEST)
@Import(ProjectMembershipFixtureConfiguration.class)
public class OAuth2ResourceServerIntegrationTests extends SignedJwtTestSupport {

    private static final String PROJECTS_URL = "/api/v1/projects";

    private static final String MEMBERS_URL = "/api/v1/projects/{projectId}/members";

    private static final String MEMBER_ROLE_URL = "/api/v1/projects/{projectId}/members/{memberId}/role";

    private static final String MEMBER_STATUS_URL = "/api/v1/projects/{projectId}/members/{memberId}/status";

    private static final String PROJECT_CREATE = "PROJECT_CREATE";

    private static final String UNAUTHORIZED = "UNAUTHORIZED";

    private static final String ACCESS_DENIED = "ACCESS_DENIED";

    private static final String PROJECT_ACCESS_DENIED = "PROJECT_ACCESS_DENIED";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private ProjectMemberRepository memberRepository;

    @Autowired
    private ProjectMembershipTestFixture testFixture;

    private ProjectMembershipFixture fixture;

    @BeforeEach
    void setUp() {

        verifyIsolatedDatabase();

        fixture = testFixture.create();
    }

    @AfterEach
    void tearDown() {

        try {
            if (fixture != null) {

                testFixture.cleanup(fixture);
            }

        } finally {

            SecurityContextHolder.clearContext();
        }
    }

    // =========================================================
    // Authentication: missing and malformed credentials
    // =========================================================

    @Test
    void requestWithoutBearerToken_returns401() throws Exception {

        assertUnauthorized(mockMvc.perform(get(MEMBERS_URL, fixture.projectAId())));
    }

    @Test
    void requestWithMalformedJwt_returns401() throws Exception {

        assertUnauthorized(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), "invalid.jwt.token"));
    }

    @Test
    void requestWithRandomToken_returns401() throws Exception {

        assertUnauthorized(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()),
                                                UUID.randomUUID()
                                                        .toString()));
    }

    @Test
    void requestWithBasicAuthentication_returns401() throws Exception {

        String credentials = Base64.getEncoder()
                .encodeToString("test-user:test-password".getBytes(StandardCharsets.UTF_8));

        assertUnauthorized(mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()).header(HttpHeaders.AUTHORIZATION, "Basic " + credentials)));
    }

    // =========================================================
    // Authentication: cryptographic signature validation
    // =========================================================

    @Test
    void requestWithInvalidSignature_returns401() throws Exception {

        assertInvalidToken(invalidSignatureToken(fixture.adminA()));
    }

    @Test
    void requestWithUnknownSigningKey_returns401() throws Exception {

        assertInvalidToken(unknownSigningKeyToken(fixture.adminA()));
    }

    @Test
    void requestWithTamperedToken_returns401() throws Exception {

        String token = validToken(fixture.adminA());

        String[] parts = token.split("\\.");

        String tamperedPayload = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString("""
                                {
                                    "sub": "forged-administrator",
                                    "scope": "PROJECT_CREATE"
                                }
                                """.getBytes(StandardCharsets.UTF_8));

        String tamperedToken = parts[0] + "." + tamperedPayload + "." + parts[2];

        assertInvalidToken(tamperedToken);
    }

    // =========================================================
    // Authentication: token timestamps
    // =========================================================

    @Test
    void requestWithExpiredToken_returns401() throws Exception {

        assertInvalidToken(expiredToken(fixture.adminA()));
    }

    @Test
    void requestWithFutureNotBefore_returns401() throws Exception {

        assertInvalidToken(futureToken(fixture.adminA()));
    }

    @Test
    void requestWithMissingExpiration_returns401() throws Exception {

        assertInvalidToken(missingExpirationToken(fixture.adminA()));
    }

    // =========================================================
    // Authentication: issuer and audience
    // =========================================================

    @Test
    void requestWithInvalidIssuer_returns401() throws Exception {

        assertInvalidToken(invalidIssuerToken(fixture.adminA()));
    }

    @Test
    void requestWithInvalidAudience_returns401() throws Exception {

        assertInvalidToken(invalidAudienceToken(fixture.adminA()));
    }

    @Test
    void requestWithMissingAudience_returns401() throws Exception {

        assertInvalidToken(missingAudienceToken(fixture.adminA()));
    }

    @Test
    void requestWithMultipleAudiencesIncludingExpectedAudience_returns200() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.audience(List.of(AUDIENCE, "another-audience")));

        performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), token).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void requestWithMultipleAudiencesExcludingExpectedAudience_returns401() throws Exception {
        String token = signedToken(fixture.adminA(), claims -> claims.audience(List.of("another-application", "another-resource-server")));

        assertInvalidToken(token);
    }

    // =========================================================
    // Authentication: subject validation
    // =========================================================

    @Test
    void requestWithMissingSubject_returns401() throws Exception {

        assertInvalidToken(missingSubjectToken());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", " employee-001", "employee-001 ", "employee\t001"})
    void requestWithInvalidSubject_returns401(String subject) throws Exception {

        assertInvalidToken(validToken(subject));
    }

    @Test
    void requestWithOversizedSubject_returns401() throws Exception {

        assertInvalidToken(validToken("a".repeat(129)));
    }

    // =========================================================
    // Authorization: valid authentication and project membership
    // =========================================================

    @Test
    void administratorWithValidToken_canListProjectMembers() throws Exception {

        performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.adminA())).andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void authenticatedNonMember_cannotListProjectMembers() throws Exception {

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.nonMember())));
    }

    @Test
    void disabledMemberWithValidToken_cannotListProjectMembers() throws Exception {

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.disabledA())));
    }

    @Test
    void administratorFromAnotherProject_cannotListProjectMembers() throws Exception {

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.adminB())));
    }

    @Test
    void administratorCanAccessOwnProjectButNotAnotherProject() throws Exception {

        String token = validToken(fixture.adminA());

        performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), token).andExpect(status().isOk());

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectBId()), token));
    }

    // =========================================================
    // Authorization: database-backed project roles
    // =========================================================

    @Test
    void dbaCannotManageProjectMembers() throws Exception {

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.dbaA())));
    }

    @Test
    void operatorCannotManageProjectMembers() throws Exception {

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.operatorA())));
    }

    @Test
    void viewerCannotManageProjectMembers() throws Exception {

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.viewerA())));
    }

    @Test
    void jwtProjectAdminAuthority_doesNotGrantProjectMembership() throws Exception {

        String token = validToken(fixture.nonMember(), List.of("PROJECT_ADMIN", "MEMBER_MANAGE"));

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), token));
    }

    @Test
    void jwtProjectAdminAuthority_doesNotElevateViewer() throws Exception {

        String token = validToken(fixture.viewerA(), List.of("PROJECT_ADMIN", "MEMBER_MANAGE"));

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), token));
    }

    @Test
    void globalProjectCreateAuthority_doesNotGrantProjectAdministration() throws Exception {

        String token = validToken(fixture.nonMember(), List.of(PROJECT_CREATE));

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), token));
    }

    // =========================================================
    // Authorization: membership mutations
    // =========================================================

    @Test
    void administratorWithValidToken_canAddMember() throws Exception {

        var before = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        performAuthenticated(post(MEMBERS_URL, fixture.projectAId()).contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.nonMember(), "VIEWER")), validToken(fixture.adminA())).andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true));

        var inserted = requireMember(fixture.projectAId(), fixture.nonMember());

        assertThat(inserted.role()).isEqualTo(ProjectRole.VIEWER);

        assertThat(inserted.enabled()).isTrue();

        assertThat(inserted.createdBy()).isEqualTo(fixture.adminA());

        assertThat(snapshotMemberships(fixture.projectAId())).hasSize(before.size() + 1)
                .containsAll(before);

        assertMembershipsUnchanged(fixture.projectBId(), beforeB);
    }

    @Test
    void nonMemberCannotAddProjectMember() throws Exception {

        var before = snapshotMemberships(fixture.projectAId());

        assertProjectAccessDenied(performAuthenticated(post(MEMBERS_URL, fixture.projectAId()).contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.nonMember(), "PROJECT_ADMIN")), validToken(fixture.nonMember())));

        assertMembershipsUnchanged(fixture.projectAId(), before);
    }

    @Test
    void viewerCannotPromoteOwnMembership() throws Exception {

        var before = snapshotMemberships(fixture.projectAId());

        var viewer = requireMember(fixture.projectAId(), fixture.viewerA());

        assertProjectAccessDenied(performAuthenticated(patch(MEMBER_ROLE_URL, fixture.projectAId(), viewer.id()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "PROJECT_ADMIN"
                         }
                         """), validToken(fixture.viewerA())));

        assertMembershipsUnchanged(fixture.projectAId(), before);
    }

    @Test
    void disabledMemberCannotChangeAnotherMemberStatus() throws Exception {

        var before = snapshotMemberships(fixture.projectAId());

        var target = requireMember(fixture.projectAId(), fixture.viewerA());

        assertProjectAccessDenied(performAuthenticated(patch(MEMBER_STATUS_URL, fixture.projectAId(), target.id()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "enabled": false
                         }
                         """), validToken(fixture.disabledA())));

        assertMembershipsUnchanged(fixture.projectAId(), before);
    }

    @Test
    void administratorCannotMutateMembershipInAnotherProject() throws Exception {

        var beforeA = snapshotMemberships(fixture.projectAId());
        var beforeB = snapshotMemberships(fixture.projectBId());

        assertProjectAccessDenied(performAuthenticated(post(MEMBERS_URL, fixture.projectBId()).contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.nonMember(), "VIEWER")), validToken(fixture.adminA())));

        assertMembershipsUnchanged(fixture.projectAId(), beforeA);
        assertMembershipsUnchanged(fixture.projectBId(), beforeB);
    }

    // =========================================================
    // Authorization: global PROJECT_CREATE authority
    // =========================================================

    @Test
    void authenticatedUserWithoutProjectCreateAuthority_returns403() throws Exception {

        long before = countProjects();

        assertGlobalAccessDenied(performAuthenticated(post(PROJECTS_URL).contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest(newProjectCode())), validToken(fixture.adminA())));

        assertThat(countProjects()).isEqualTo(before);
    }

    @Test
    void userWithProjectCreateAuthority_canCreateProject() throws Exception {

        String projectCode = newProjectCode();

        String token = validToken(fixture.nonMember(), List.of(PROJECT_CREATE));

        try {
            performAuthenticated(post(PROJECTS_URL).contentType(MediaType.APPLICATION_JSON)
                    .content(projectRequest(projectCode)), token).andDo(result -> {
                        String requestBody = result.getRequest()
                                .getContentAsString();

                        assertThat(requestBody).contains("\"projectCode\"")
                                .contains("\"projectName\"")
                                .contains("\"ownerName\"")
                                .contains("\"promotionMode\"");

                        System.out.println("REQUEST BODY: " + requestBody);
                        System.out.println("RESPONSE BODY: " + result.getResponse()
                                .getContentAsString());
                    })
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success").value(true));

            String projectId = findProjectId(projectCode);

            var creator = requireMember(projectId, fixture.nonMember());

            assertThat(creator.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);

            assertThat(creator.enabled()).isTrue();

            assertThat(creator.createdBy()).isEqualTo(fixture.nonMember());

            assertThat(memberRepository.countActiveAdministrators(projectId)).isEqualTo(1L);

        } finally {

            cleanupCreatedProject(projectCode);
        }
    }

    @Test
    void unknownGlobalAuthority_cannotCreateProject() throws Exception {

        long before = countProjects();

        String token = validToken(fixture.adminA(), List.of("SUPER_ADMIN", "ROLE_ADMIN"));

        assertGlobalAccessDenied(performAuthenticated(post(PROJECTS_URL).contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest(newProjectCode())), token));

        assertThat(countProjects()).isEqualTo(before);
    }

    private void assertCannotCreateProject(String token) throws Exception {

        long before = countProjects();

        String projectCode = newProjectCode();

        try {

            assertGlobalAccessDenied(performAuthenticated(post(PROJECTS_URL).contentType(MediaType.APPLICATION_JSON)
                    .content(projectRequest(projectCode)), token));

            assertThat(countProjects()).isEqualTo(before);

        } finally {

            cleanupCreatedProject(projectCode);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", " PROJECT_CREATE", "PROJECT_CREATE ", "PROJECT_CREATE  UNKNOWN", "PROJECT_CREATE\tUNKNOWN", "PROJECT_CREATE\nUNKNOWN", "PROJECT_CREATE\r\nUNKNOWN", "PROJECT_CREATE \"UNKNOWN\"", "PROJECT_CREATE UNKNOWN\\VALUE"})
    void malformedScopeClaim_cannotCreateProject(String scope) throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("scope", scope));

        assertCannotCreateProject(token);
    }

    @Test
    void collectionBasedScopeClaim_cannotCreateProject() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("scope", List.of(PROJECT_CREATE)));

        assertCannotCreateProject(token);
    }

    @Test
    void mixedScopeClaim_cannotCreateProject() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("scope", List.of(PROJECT_CREATE, 123)));

        assertCannotCreateProject(token);
    }

    @Test
    void numericScopeClaim_cannotCreateProject() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("scope", 123));

        assertCannotCreateProject(token);
    }

    @Test
    void booleanScopeClaim_cannotCreateProject() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("scope", true));

        assertCannotCreateProject(token);
    }

    @Test
    void legacyAuthoritiesClaim_cannotCreateProject() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("authorities", List.of(PROJECT_CREATE)));

        assertCannotCreateProject(token);
    }

    @Test
    void legacyStringAuthoritiesClaim_cannotCreateProject() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("authorities", PROJECT_CREATE));

        assertCannotCreateProject(token);
    }

    @Test
    void rolesClaim_cannotCreateProject() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("roles", List.of(PROJECT_CREATE)));

        assertCannotCreateProject(token);
    }

    @Test
    void scpClaim_cannotCreateProject() throws Exception {

        String token = signedToken(fixture.adminA(), claims -> claims.claim("scp", List.of(PROJECT_CREATE)));

        assertCannotCreateProject(token);
    }

    @Test
    void invalidScopeClaim_cannotFallbackToLegacyAuthorities() throws Exception {

        String token = signedToken(fixture.adminA(),
                                   claims -> claims.claim("scope", List.of(PROJECT_CREATE))
                                           .claim("authorities", List.of(PROJECT_CREATE)));

        assertCannotCreateProject(token);
    }

    @Test
    void conflictingClaims_cannotGrantAdditionalAuthorities() throws Exception {

        String token = signedToken(fixture.adminA(),
                                   claims -> claims.claim("scope", "DATASOURCE_CATALOG_MANAGE")
                                           .claim("authorities", List.of(PROJECT_CREATE))
                                           .claim("roles", List.of(PROJECT_CREATE))
                                           .claim("scp", List.of(PROJECT_CREATE)));

        assertCannotCreateProject(token);
    }

    @Test
    void caseInsensitiveScope_cannotCreateProject() throws Exception {

        String token = validToken(fixture.adminA(), List.of("project_create"));

        assertCannotCreateProject(token);
    }

    @Test
    void standardOidcScopes_cannotCreateProject() throws Exception {

        String token = validToken(fixture.adminA(), List.of("openid", "profile", "email"));

        assertCannotCreateProject(token);
    }

    @Test
    void catalogManageScope_cannotCreateProject() throws Exception {

        String token = validToken(fixture.adminA(), List.of("DATASOURCE_CATALOG_MANAGE"));

        assertCannotCreateProject(token);
    }

    @Test
    void validScopeWithUnknownScopes_canCreateProject() throws Exception {

        String projectCode = newProjectCode();

        String token = validToken(fixture.nonMember(), List.of("openid", PROJECT_CREATE, "UNKNOWN", "profile"));

        try {

            performAuthenticated(post(PROJECTS_URL).contentType(MediaType.APPLICATION_JSON)
                    .content(projectRequest(projectCode)), token).andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success").value(true));

            String projectId = findProjectId(projectCode);

            var creator = requireMember(projectId, fixture.nonMember());

            assertThat(creator.role()).isEqualTo(ProjectRole.PROJECT_ADMIN);
            assertThat(creator.enabled()).isTrue();
            assertThat(creator.createdBy()).isEqualTo(fixture.nonMember());

            assertThat(memberRepository.countActiveAdministrators(projectId)).isEqualTo(1L);

        } finally {

            cleanupCreatedProject(projectCode);
        }
    }

    // =========================================================
    // Identity spoofing
    // =========================================================

    @Test
    void spoofedIdentityHeaders_cannotOverrideJwtSubject() throws Exception {

        var before = snapshotMemberships(fixture.projectAId());

        assertProjectAccessDenied(performAuthenticated(post(MEMBERS_URL, fixture.projectAId()).header("X-User-Id", fixture.adminA())
                .header("X-Username", fixture.adminA())
                .header("X-Authenticated-User", fixture.adminA())
                .header("X-Forwarded-User", fixture.adminA())
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.nonMember(), "PROJECT_ADMIN")), validToken(fixture.viewerA())));

        assertMembershipsUnchanged(fixture.projectAId(), before);
    }

    @Test
    void spoofedIdentityHeadersWithoutJwt_cannotAuthenticate() throws Exception {

        assertUnauthorized(mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()).header("X-User-Id", fixture.adminA())
                .header("X-Username", fixture.adminA())
                .header("X-Authenticated-User", fixture.adminA())
                .header("X-Forwarded-User", fixture.adminA())));
    }

    @Test
    void spoofedIdentityHeaders_doNotChangeMembershipAuditIdentity() throws Exception {

        performAuthenticated(post(MEMBERS_URL, fixture.projectAId()).header("X-User-Id", fixture.adminB())
                .header("X-Username", fixture.adminB())
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(fixture.nonMember(), "VIEWER")), validToken(fixture.adminA())).andExpect(status().isCreated());

        var member = requireMember(fixture.projectAId(), fixture.nonMember());

        assertThat(member.createdBy()).isEqualTo(fixture.adminA())
                .isNotEqualTo(fixture.adminB());
    }

    // =========================================================
    // Authorization revocation with an existing valid JWT
    // =========================================================

    @Test
    void existingValidJwt_cannotBypassMembershipRevocation() throws Exception {

        String administratorToken = validToken(fixture.adminA());
        String viewerToken = validToken(fixture.viewerA());

        var viewer = requireMember(fixture.projectAId(), fixture.viewerA());

        performAuthenticated(patch(MEMBER_ROLE_URL, fixture.projectAId(), viewer.id()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "PROJECT_ADMIN"
                         }
                         """), administratorToken).andExpect(status().isOk());

        performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), viewerToken).andExpect(status().isOk());

        performAuthenticated(patch(MEMBER_STATUS_URL, fixture.projectAId(), viewer.id()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "enabled": false
                         }
                         """), administratorToken).andExpect(status().isOk());

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), viewerToken));

        assertThat(requireMember(fixture.projectAId(), fixture.viewerA()).enabled()).isFalse();
    }

    @Test
    void existingValidJwt_cannotBypassProjectRoleDemotion() throws Exception {

        String administratorToken = validToken(fixture.adminA());
        String viewerToken = validToken(fixture.viewerA());

        var viewer = requireMember(fixture.projectAId(), fixture.viewerA());

        performAuthenticated(patch(MEMBER_ROLE_URL, fixture.projectAId(), viewer.id()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "PROJECT_ADMIN"
                         }
                         """), administratorToken).andExpect(status().isOk());

        performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), viewerToken).andExpect(status().isOk());

        performAuthenticated(patch(MEMBER_ROLE_URL, fixture.projectAId(), viewer.id()).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "VIEWER"
                         }
                         """), administratorToken).andExpect(status().isOk());

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), viewerToken));

        assertThat(requireMember(fixture.projectAId(), fixture.viewerA()).role()).isEqualTo(ProjectRole.VIEWER);
    }

    // =========================================================
    // Security error responses
    // =========================================================

    @Test
    void authenticationFailure_returnsSanitizedJsonResponse() throws Exception {

        String token = invalidSignatureToken(fixture.adminA());

        assertUnauthorized(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), token)).andExpect(content().string(not(containsString(token))))
                .andExpect(content().string(not(containsString("JOSEException"))))
                .andExpect(content().string(not(containsString("JwtException"))))
                .andExpect(content().string(not(containsString("stackTrace"))))
                .andExpect(content().string(not(containsString("java.lang"))));
    }

    @Test
    void authenticationFailure_returnsBearerChallenge() throws Exception {

        assertUnauthorized(mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()))).andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    @Test
    void invalidToken_returnsSanitizedBearerChallenge() throws Exception {

        assertUnauthorized(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), expiredToken(fixture.adminA()))).andExpect(header().string(
                                                                                                                                                   HttpHeaders.WWW_AUTHENTICATE,
                                                                                                                                                   "Bearer error=\"invalid_token\""));
    }

    @Test
    void authenticationFailure_preventsResponseCaching() throws Exception {

        assertUnauthorized(mockMvc.perform(get(MEMBERS_URL, fixture.projectAId()))).andExpect(header().string(HttpHeaders.CACHE_CONTROL,
                                                                                                              containsString("no-store")));
    }

    @Test
    void authorizationFailure_doesNotExposeInternalDetails() throws Exception {

        assertProjectAccessDenied(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.nonMember()))).andExpect(content().string(not(
                                                                                                                                                                containsString("stackTrace"))))
                .andExpect(content().string(not(containsString("java.lang"))))
                .andExpect(content().string(not(containsString("SELECT "))));
    }

    // =========================================================
    // Stateless authentication
    // =========================================================

    @Test
    void authenticatedRequest_doesNotCreateAuthenticatedSession() throws Exception {

        var result = performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), validToken(fixture.adminA())).andExpect(status().isOk())
                .andReturn();

        assertThat(result.getRequest()
                .getSession(false)).isNull();

        assertUnauthorized(mockMvc.perform(get(MEMBERS_URL, fixture.projectAId())));
    }

    // =========================================================
    // HTTP request helpers
    // =========================================================

    private ResultActions performAuthenticated(MockHttpServletRequestBuilder request,
                                               String token) throws Exception {

        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .accept(MediaType.APPLICATION_JSON));
    }

    private static ResultActions assertUnauthorized(ResultActions result) throws Exception {

        return result.andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(UNAUTHORIZED))
                .andExpect(jsonPath("$.error.message").value("Authentication is required"))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, startsWith("Bearer")));
    }

    private void assertInvalidToken(String token) throws Exception {

        assertUnauthorized(performAuthenticated(get(MEMBERS_URL, fixture.projectAId()), token));
    }

    private static ResultActions assertProjectAccessDenied(ResultActions result) throws Exception {

        return result.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(PROJECT_ACCESS_DENIED));
    }

    private static ResultActions assertGlobalAccessDenied(ResultActions result) throws Exception {

        return result.andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(ACCESS_DENIED));
    }

    // =========================================================
    // Request payload helpers
    // =========================================================

    private static String memberRequest(String userId,
                                        String role) {

        return """
               {
                   "userId": "%s",
                   "role": "%s"
               }
               """.formatted(userId, role);
    }

    private static String projectRequest(String projectCode) {

        return """
               {
                   "projectCode": "%s",
                   "projectName": "OAuth2 Integration Test Project",
                   "ownerName": "Security Test Owner",
                   "promotionMode": "INDEPENDENT"
               }
               """.formatted(projectCode);
    }

    private static String newProjectCode() {

        return "OAUTH2_IT_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(java.util.Locale.ROOT);
    }

    // =========================================================
    // Database helpers
    // =========================================================

    private void verifyIsolatedDatabase() {

        String database = jdbcClient.sql("SELECT DATABASE()")
                .query(String.class)
                .single();

        assertThat(database).as("OAuth2 tests must use the isolated H2 database")
                .isEqualToIgnoringCase("dbops_oauth2");
    }

    private ProjectMember requireMember(String projectId,
                                        String userId) {

        return memberRepository.findByProjectIdAndUserId(projectId, userId)
                .orElseThrow(() -> new AssertionError("Expected project membership does not exist"));
    }

    private List<ProjectMember> snapshotMemberships(String projectId) {

        return List.copyOf(memberRepository.findByProjectId(projectId));
    }

    private void assertMembershipsUnchanged(String projectId,
                                            List<ProjectMember> expected) {

        assertThat(memberRepository.findByProjectId(projectId)).containsExactlyInAnyOrderElementsOf(expected);
    }

    private long countProjects() {

        return jdbcClient.sql("""
                              SELECT COUNT(*)
                              FROM db_project
                              """)
                .query(Long.class)
                .single();
    }

    private String findProjectId(String projectCode) {

        return jdbcClient.sql("""
                              SELECT id
                              FROM db_project
                              WHERE project_code = :projectCode
                              """)
                .param("projectCode", projectCode)
                .query(String.class)
                .single();
    }

    private void cleanupCreatedProject(String projectCode) {

        if (!projectCode.startsWith("OAUTH2_IT_")) {

            throw new IllegalArgumentException("Refusing to delete a non-test project");
        }

        var projectId = jdbcClient.sql("""
                                       SELECT id
                                       FROM db_project
                                       WHERE project_code = :projectCode
                                       """)
                .param("projectCode", projectCode)
                .query(String.class)
                .optional();

        projectId.ifPresent(id -> {
            jdbcClient.sql("""
                           DELETE FROM db_project_member
                           WHERE project_id = :projectId
                           """)
                    .param("projectId", id)
                    .update();

            jdbcClient.sql("""
                           DELETE FROM db_project
                           WHERE id = :projectId
                             AND project_code = :projectCode
                           """)
                    .param("projectId", id)
                    .param("projectCode", projectCode)
                    .update();
        });
    }
}
