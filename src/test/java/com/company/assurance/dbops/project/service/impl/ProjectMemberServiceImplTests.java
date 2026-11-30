package com.company.assurance.dbops.project.service.impl;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.authorization.ProjectPermission;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.data.request.ProjectMemberRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberRoleRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberStatusRequest;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.exception.LastProjectAdministratorException;
import com.company.assurance.dbops.project.exception.ProjectMemberAlreadyExistsException;
import com.company.assurance.dbops.project.exception.ProjectMemberNotFoundException;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.service.ProjectMemberService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class ProjectMemberServiceImplTests {
    private static final String PROJECT_ID = "project-001";
    private static final String MEMBER_ID = "member-001";
    private static final String ADMIN_ID = "admin-user";
    private static final String TARGET_ID = "target-user";
    private static final Instant NOW = Instant.parse("2026-11-26T02:00:00Z");

    @Mock
    private ProjectMemberRepository memberRepository;

    @Mock
    private ProjectAuthorizationService authorizationService;

    @Mock
    private Clock clock;

    private ProjectMemberService service;

    @BeforeEach
    void setUp() {
        service = new ProjectMemberServiceImpl(memberRepository,
                                               authorizationService,
                                               Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void listMembersReturnsProjectMembers() {
        ProjectMember member = member(MEMBER_ID, TARGET_ID, ProjectRole.VIEWER, true);

        when(memberRepository.findByProjectId(PROJECT_ID)).thenReturn(List.of(member));

        var result = service.listMembers(PROJECT_ID);

        assertEquals(1, result.size());
        assertEquals(TARGET_ID,
                     result.getFirst()
                             .userId());
        assertEquals(ProjectRole.VIEWER,
                     result.getFirst()
                             .role());

        verify(authorizationService).requirePermission(PROJECT_ID, ProjectPermission.MEMBER_MANAGE);
    }

    @Test
    void addMemberCreatesEnabledMembership() {
        when(authorizationService.requireAuthenticatedUserId()).thenReturn(ADMIN_ID);

        when(memberRepository.findByProjectIdAndUserId(PROJECT_ID, TARGET_ID)).thenReturn(Optional.empty());

        var result = service.addMember(PROJECT_ID,
                                       new ProjectMemberRequest(TARGET_ID,
                                                                ProjectRole.DBA));

        ArgumentCaptor<ProjectMember> captor = ArgumentCaptor.forClass(ProjectMember.class);

        verify(memberRepository).insert(captor.capture());

        ProjectMember created = captor.getValue();

        assertEquals(PROJECT_ID, created.projectId());
        assertEquals(TARGET_ID, created.userId());
        assertEquals(ADMIN_ID, created.createdBy());
        assertEquals(ProjectRole.DBA, created.role());
        assertTrue(created.enabled());
        assertEquals(NOW, created.createdAt());

        assertEquals(created.id(), result.memberId());
        assertEquals(ProjectRole.DBA, result.role());
    }

    @Test
    void addMemberRejectsDuplicateMembership() {
        when(authorizationService.requireAuthenticatedUserId()).thenReturn(ADMIN_ID);

        when(memberRepository.findByProjectIdAndUserId(PROJECT_ID, TARGET_ID)).thenReturn(Optional.of(member(MEMBER_ID, TARGET_ID, ProjectRole.VIEWER, true)));

        assertThrows(ProjectMemberAlreadyExistsException.class,
                     () -> service.addMember(PROJECT_ID,
                                             new ProjectMemberRequest(TARGET_ID,
                                                                      ProjectRole.DBA)));

        verify(memberRepository, never()).insert(any(ProjectMember.class));
    }

    @Test
    void updateRoleChangesDbaToOperator() {
        ProjectMember member = member(MEMBER_ID, TARGET_ID, ProjectRole.DBA, true);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(member));

        when(memberRepository.updateRole(PROJECT_ID, MEMBER_ID, ProjectRole.OPERATOR)).thenReturn(true);

        var result = service.updateRole(PROJECT_ID, MEMBER_ID, new ProjectMemberRoleRequest(ProjectRole.OPERATOR));

        verify(memberRepository).updateRole(PROJECT_ID, MEMBER_ID, ProjectRole.OPERATOR);

        assertEquals(ProjectRole.OPERATOR, result.role());
        assertTrue(result.enabled());
    }

    @Test
    void updateRoleRejectsDemotingLastAdministrator() {
        ProjectMember admin = member(MEMBER_ID, ADMIN_ID, ProjectRole.PROJECT_ADMIN, true);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(admin));

        when(memberRepository.countActiveAdministrators(PROJECT_ID)).thenReturn(1L);

        assertThrows(LastProjectAdministratorException.class,
                     () -> service.updateRole(PROJECT_ID, MEMBER_ID, new ProjectMemberRoleRequest(ProjectRole.VIEWER)));

        verify(memberRepository, never()).updateRole(any(), any(), any());
    }

    @Test
    void updateRoleAllowsDemotionWithAnotherAdministrator() {
        ProjectMember admin = member(MEMBER_ID, ADMIN_ID, ProjectRole.PROJECT_ADMIN, true);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(admin));

        when(memberRepository.countActiveAdministrators(PROJECT_ID)).thenReturn(2L);

        when(memberRepository.updateRole(PROJECT_ID, MEMBER_ID, ProjectRole.VIEWER)).thenReturn(true);

        var result = service.updateRole(PROJECT_ID, MEMBER_ID, new ProjectMemberRoleRequest(ProjectRole.VIEWER));

        assertEquals(ProjectRole.VIEWER, result.role());
        assertTrue(result.enabled());

        verify(memberRepository).updateRole(PROJECT_ID, MEMBER_ID, ProjectRole.VIEWER);
    }

    @Test
    void updateStatusDisablesViewer() {
        ProjectMember viewer = member(MEMBER_ID, TARGET_ID, ProjectRole.VIEWER, true);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(viewer));

        when(memberRepository.updateEnabled(PROJECT_ID, MEMBER_ID, false)).thenReturn(true);

        var result = service.updateStatus(PROJECT_ID, MEMBER_ID, new ProjectMemberStatusRequest(false));

        assertFalse(result.enabled());

        verify(memberRepository).updateEnabled(PROJECT_ID, MEMBER_ID, false);
    }

    @Test
    void updateStatusReenablesDisabledMember() {
        ProjectMember disabled = member(MEMBER_ID, TARGET_ID, ProjectRole.VIEWER, false);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(disabled));

        when(memberRepository.updateEnabled(PROJECT_ID, MEMBER_ID, true)).thenReturn(true);

        var result = service.updateStatus(PROJECT_ID, MEMBER_ID, new ProjectMemberStatusRequest(true));

        assertTrue(result.enabled());

        verify(memberRepository).updateEnabled(PROJECT_ID, MEMBER_ID, true);
    }

    @Test
    void updateStatusRejectsDisablingLastAdministrator() {
        ProjectMember admin = member(MEMBER_ID, ADMIN_ID, ProjectRole.PROJECT_ADMIN, true);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(admin));

        when(memberRepository.countActiveAdministrators(PROJECT_ID)).thenReturn(1L);

        assertThrows(LastProjectAdministratorException.class, () -> service.updateStatus(PROJECT_ID, MEMBER_ID, new ProjectMemberStatusRequest(false)));

        verify(memberRepository, never()).updateEnabled(any(), any(), anyBoolean());
    }

    @Test
    void updateRoleRejectsMemberFromAnotherProject() {
        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.empty());

        assertThrows(ProjectMemberNotFoundException.class, () -> service.updateRole(PROJECT_ID, MEMBER_ID, new ProjectMemberRoleRequest(ProjectRole.DBA)));

        verify(memberRepository, never()).updateRole(any(), any(), any());
    }

    @Test
    void unauthorizedUserCannotListMembers() {
        doThrow(new AccessDeniedException("Access denied")).when(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.MEMBER_MANAGE);

        assertThrows(AccessDeniedException.class, () -> service.listMembers(PROJECT_ID));

        verifyNoInteractions(memberRepository);
    }

    @Test
    void unauthorizedUserCannotAddMember() {
        doThrow(new AccessDeniedException("Access denied")).when(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.MEMBER_MANAGE);

        assertThrows(AccessDeniedException.class,
                     () -> service.addMember(PROJECT_ID,
                                             new ProjectMemberRequest(TARGET_ID,
                                                                      ProjectRole.DBA)));

        verifyNoInteractions(memberRepository);
    }

    @Test
    void updateStatusAcquiresLockBeforeReadingMember() {
        ProjectMember viewer = member(MEMBER_ID, TARGET_ID, ProjectRole.VIEWER, true);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(viewer));

        when(memberRepository.updateEnabled(PROJECT_ID, MEMBER_ID, false)).thenReturn(true);

        service.updateStatus(PROJECT_ID, MEMBER_ID, new ProjectMemberStatusRequest(false));

        InOrder ordered = inOrder(authorizationService, memberRepository);

        ordered.verify(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.MEMBER_MANAGE);

        ordered.verify(memberRepository)
                .lockProject(PROJECT_ID);

        ordered.verify(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.MEMBER_MANAGE);

        ordered.verify(memberRepository)
                .findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID);

        ordered.verify(memberRepository)
                .updateEnabled(PROJECT_ID, MEMBER_ID, false);
    }

    @Test
    void updateRoleRejectsWhenNoRowUpdated() {
        ProjectMember member = member(MEMBER_ID, TARGET_ID, ProjectRole.DBA, true);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(member));

        when(memberRepository.updateRole(PROJECT_ID, MEMBER_ID, ProjectRole.OPERATOR)).thenReturn(false);

        assertThrows(ProjectMemberNotFoundException.class, () -> service.updateRole(PROJECT_ID, MEMBER_ID, new ProjectMemberRoleRequest(ProjectRole.OPERATOR)));

        verify(memberRepository).updateRole(PROJECT_ID, MEMBER_ID, ProjectRole.OPERATOR);
    }

    @Test
    void updateStatusRejectsWhenNoRowUpdated() {
        ProjectMember viewer = member(MEMBER_ID, TARGET_ID, ProjectRole.VIEWER, true);

        when(memberRepository.findByProjectIdAndMemberId(PROJECT_ID, MEMBER_ID)).thenReturn(Optional.of(viewer));

        when(memberRepository.updateEnabled(PROJECT_ID, MEMBER_ID, false)).thenReturn(false);

        assertThrows(ProjectMemberNotFoundException.class, () -> service.updateStatus(PROJECT_ID, MEMBER_ID, new ProjectMemberStatusRequest(false)));

        verify(memberRepository).updateEnabled(PROJECT_ID, MEMBER_ID, false);
    }

    private static ProjectMember member(String memberId,
                                        String userId,
                                        ProjectRole role,
                                        boolean enabled) {

        return new ProjectMember(memberId,
                                 PROJECT_ID,
                                 userId,
                                 role,
                                 enabled,
                                 ADMIN_ID,
                                 NOW);
    }
}
