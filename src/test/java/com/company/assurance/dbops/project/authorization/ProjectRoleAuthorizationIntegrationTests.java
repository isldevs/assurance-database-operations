package com.company.assurance.dbops.security;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import com.company.assurance.dbops.fixture.ProjectMembershipFixture;
import com.company.assurance.dbops.fixture.ProjectMembershipFixtureConfiguration;
import com.company.assurance.dbops.fixture.ProjectMembershipTestFixture;
import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.authorization.ProjectPermission;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.exception.ProjectAccessDeniedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Import(ProjectMembershipFixtureConfiguration.class)
class ProjectRoleAuthorizationIntegrationTests {

    @Autowired
    private ProjectAuthorizationService authorizationService;

    @Autowired
    private ProjectMembershipTestFixture fixtureService;

    private ProjectMembershipFixture fixture;

    @BeforeEach
    void setUp() {

        SecurityContextHolder.clearContext();

        fixture = fixtureService.create();
    }

    @AfterEach
    void tearDown() {

        SecurityContextHolder.clearContext();

        if (fixture != null) {
            fixtureService.cleanup(fixture);
        }
    }

    @ParameterizedTest(name = "{0} / {1} / allowed={2}")
    @MethodSource("com.company.assurance.dbops.project.authorization.ProjectPermissionMatrix#permissionCases")
    void requirePermission_enforcesPersistedMembershipRole(ProjectRole role,
                                                           ProjectPermission permission,
                                                           boolean expected) {

        authenticate(resolveUser(role));

        if (expected) {

            assertThatCode(() -> authorizationService.requirePermission(fixture.projectAId(), permission)).doesNotThrowAnyException();

        } else {

            assertThatThrownBy(() -> authorizationService.requirePermission(fixture.projectAId(), permission)).isInstanceOf(ProjectAccessDeniedException.class);
        }

        assertThat(authorizationService.hasPermission(fixture.projectAId(), permission)).isEqualTo(expected);
    }

    @ParameterizedTest
    @EnumSource(ProjectPermission.class)
    void requirePermission_disabledMember_isAlwaysDenied(ProjectPermission permission) {

        authenticate(fixture.disabledA());

        assertDenied(fixture.projectAId(), permission);
    }

    @ParameterizedTest
    @EnumSource(ProjectPermission.class)
    void requirePermission_nonMember_isAlwaysDenied(ProjectPermission permission) {

        authenticate(fixture.nonMember());

        assertDenied(fixture.projectAId(), permission);
    }

    @ParameterizedTest
    @EnumSource(ProjectPermission.class)
    void requirePermission_otherProjectAdministrator_isAlwaysDenied(ProjectPermission permission) {

        authenticate(fixture.adminB());

        assertDenied(fixture.projectAId(), permission);
    }

    @ParameterizedTest
    @EnumSource(ProjectPermission.class)
    void requirePermission_unauthenticatedUser_isAlwaysDenied(ProjectPermission permission) {

        SecurityContextHolder.clearContext();

        assertDenied(fixture.projectAId(), permission);
    }

    @ParameterizedTest
    @EnumSource(ProjectPermission.class)
    void requirePermission_globalAuthoritiesCannotOverrideMembership(ProjectPermission permission) {

        authenticate(fixture.nonMember(), "ROLE_PROJECT_ADMIN", "PROJECT_CREATE", permission.name());

        assertDenied(fixture.projectAId(), permission);
    }

    @Test
    void requirePermission_viewerCannotElevateUsingGlobalAuthority() {

        authenticate(fixture.viewerA(), "ROLE_PROJECT_ADMIN", "MEMBER_MANAGE");

        assertDenied(fixture.projectAId(), ProjectPermission.MEMBER_MANAGE);

        assertThat(authorizationService.hasPermission(fixture.projectAId(), ProjectPermission.PROJECT_READ)).isTrue();
    }

    @Test
    void requirePermission_nullPermission_failsClosed() {

        authenticate(fixture.adminA());

        assertThatThrownBy(() -> authorizationService.requirePermission(fixture.projectAId(), null)).isInstanceOf(NullPointerException.class);

        assertThat(authorizationService.hasPermission(fixture.projectAId(), null)).isFalse();
    }

    @Test
    void requirePermission_blankProjectId_isDenied() {

        authenticate(fixture.adminA());

        assertDenied(" ", ProjectPermission.PROJECT_READ);
    }

    @Test
    void requirePermission_nullProjectId_isDenied() {

        authenticate(fixture.adminA());

        assertDenied(null, ProjectPermission.PROJECT_READ);
    }

    @Test
    void requireMembership_returnsAuthenticatedUsersMembership() {

        authenticate(fixture.operatorA());

        var member = authorizationService.requireMembership(fixture.projectAId());

        assertThat(member.projectId()).isEqualTo(fixture.projectAId());

        assertThat(member.userId()).isEqualTo(fixture.operatorA());

        assertThat(member.role()).isEqualTo(ProjectRole.OPERATOR);

        assertThat(member.enabled()).isTrue();
    }

    private void assertDenied(String projectId,
                              ProjectPermission permission) {

        assertThatThrownBy(() -> authorizationService.requirePermission(projectId, permission)).isInstanceOf(ProjectAccessDeniedException.class);

        assertThat(authorizationService.hasPermission(projectId, permission)).isFalse();
    }

    private String resolveUser(ProjectRole role) {

        return switch (role) {
            case PROJECT_ADMIN -> fixture.adminA();
            case DBA -> fixture.dbaA();
            case OPERATOR -> fixture.operatorA();
            case VIEWER -> fixture.viewerA();
        };
    }

    private static void authenticate(String userId,
                                     String... authorities) {

        var grantedAuthorities = List.of(authorities)
                .stream()
                .map(SimpleGrantedAuthority::new)
                .toList();

        var authentication = UsernamePasswordAuthenticationToken.authenticated(userId, null, grantedAuthorities);

        var context = SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }
}
