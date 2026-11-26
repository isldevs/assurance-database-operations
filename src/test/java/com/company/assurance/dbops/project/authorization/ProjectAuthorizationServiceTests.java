package com.company.assurance.dbops.project.authorization;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.exception.ProjectAccessDeniedException;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

@ExtendWith(MockitoExtension.class)
class ProjectAuthorizationServiceTests {

    private static final String PROJECT_ID = "project-001";
    private static final String USER_ID = "developer-01";

    @Mock private ProjectMemberRepository memberRepository;

    private ProjectAuthorizationService authorizationService;

    @BeforeEach
    void setUp() {
        authorizationService = new ProjectAuthorizationService(memberRepository);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void resolvesAuthenticatedUserId() {

        authenticate(USER_ID);

        assertEquals(USER_ID, authorizationService.requireAuthenticatedUserId());
    }

    @Test
    void rejectsMissingAuthentication() {

        assertThrows(
                ProjectAccessDeniedException.class,
                authorizationService::requireAuthenticatedUserId);

        verifyNoInteractions(memberRepository);
    }

    @Test
    void rejectsAnonymousAuthentication() {

        var anonymous =
                new AnonymousAuthenticationToken(
                        "test-key", "anonymousUser", List.of(() -> "ROLE_ANONYMOUS"));

        SecurityContextHolder.getContext().setAuthentication(anonymous);

        assertThrows(
                ProjectAccessDeniedException.class,
                authorizationService::requireAuthenticatedUserId);

        verifyNoInteractions(memberRepository);
    }

    @Test
    void rejectsUnauthenticatedToken() {

        var authentication = UsernamePasswordAuthenticationToken.unauthenticated(USER_ID, null);

        SecurityContextHolder.getContext().setAuthentication(authentication);

        assertThrows(
                ProjectAccessDeniedException.class,
                authorizationService::requireAuthenticatedUserId);

        verifyNoInteractions(memberRepository);
    }

    @Test
    void rejectsBlankPrincipalName() {

        authenticate(" ");

        assertThrows(
                ProjectAccessDeniedException.class,
                authorizationService::requireAuthenticatedUserId);

        verifyNoInteractions(memberRepository);
    }

    @Test
    void rejectsOversizedPrincipalName() {

        authenticate("a".repeat(129));

        assertThrows(
                ProjectAccessDeniedException.class,
                authorizationService::requireAuthenticatedUserId);

        verifyNoInteractions(memberRepository);
    }

    @Test
    void allowsEnabledMemberWithRequiredPermission() {

        authenticate(USER_ID);

        when(memberRepository.findByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(Optional.of(member(ProjectRole.DBA, true)));

        authorizationService.requirePermission(PROJECT_ID, ProjectPermission.CONNECTION_TEST);

        verify(memberRepository).findByProjectIdAndUserId(PROJECT_ID, USER_ID);
    }

    @Test
    void rejectsMemberWithoutRequiredPermission() {

        authenticate(USER_ID);

        when(memberRepository.findByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(Optional.of(member(ProjectRole.VIEWER, true)));

        assertThrows(
                ProjectAccessDeniedException.class,
                () ->
                        authorizationService.requirePermission(
                                PROJECT_ID, ProjectPermission.CONNECTION_TEST));
    }

    @Test
    void rejectsDisabledAdministrator() {

        authenticate(USER_ID);

        when(memberRepository.findByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(Optional.of(member(ProjectRole.PROJECT_ADMIN, false)));

        assertThrows(
                ProjectAccessDeniedException.class,
                () ->
                        authorizationService.requirePermission(
                                PROJECT_ID, ProjectPermission.PROJECT_READ));
    }

    @Test
    void rejectsMissingMembership() {

        authenticate(USER_ID);

        when(memberRepository.findByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(Optional.empty());

        assertThrows(
                ProjectAccessDeniedException.class,
                () -> authorizationService.requireMembership(PROJECT_ID));
    }

    @Test
    void rejectsBlankProjectIdBeforeRepositoryLookup() {

        authenticate(USER_ID);

        assertThrows(
                ProjectAccessDeniedException.class,
                () -> authorizationService.requirePermission(" ", ProjectPermission.PROJECT_READ));

        verifyNoInteractions(memberRepository);
    }

    @Test
    void returnsFalseForMissingPermission() {

        authenticate(USER_ID);

        assertFalse(authorizationService.hasPermission(PROJECT_ID, null));

        verifyNoInteractions(memberRepository);
    }

    @Test
    void returnsFalseForUnauthorizedMember() {

        authenticate(USER_ID);

        when(memberRepository.findByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(Optional.of(member(ProjectRole.VIEWER, true)));

        assertFalse(
                authorizationService.hasPermission(PROJECT_ID, ProjectPermission.MEMBER_MANAGE));
    }

    @Test
    void returnsTrueForAuthorizedMember() {

        authenticate(USER_ID);

        when(memberRepository.findByProjectIdAndUserId(PROJECT_ID, USER_ID))
                .thenReturn(Optional.of(member(ProjectRole.PROJECT_ADMIN, true)));

        assertTrue(authorizationService.hasPermission(PROJECT_ID, ProjectPermission.MEMBER_MANAGE));
    }

    @Test
    void rejectsPermissionCheckWithoutAuthentication() {

        assertThrows(
                ProjectAccessDeniedException.class,
                () ->
                        authorizationService.requirePermission(
                                PROJECT_ID, ProjectPermission.PROJECT_READ));

        verify(memberRepository, never()).findByProjectIdAndUserId(PROJECT_ID, USER_ID);
    }

    private static void authenticate(String userId) {

        var authentication =
                UsernamePasswordAuthenticationToken.authenticated(
                        userId, null, List.of(() -> "ROLE_USER"));

        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private static ProjectMember member(ProjectRole role, boolean enabled) {

        return new ProjectMember(
                "member-001",
                PROJECT_ID,
                USER_ID,
                role,
                enabled,
                "security-admin",
                Instant.parse("2026-01-01T00:00:00Z"));
    }
}
