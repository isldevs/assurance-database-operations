package com.company.assurance.dbops.project.service.impl;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.authorization.ProjectPermission;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.data.request.ProjectMemberRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberRoleRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberStatusRequest;
import com.company.assurance.dbops.project.data.response.ProjectMemberResponse;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.exception.LastProjectAdministratorException;
import com.company.assurance.dbops.project.exception.ProjectMemberAlreadyExistsException;
import com.company.assurance.dbops.project.exception.ProjectMemberNotFoundException;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.service.ProjectMemberService;

@Service
public class ProjectMemberServiceImpl implements ProjectMemberService {

    private static final Logger logger = LoggerFactory.getLogger(ProjectMemberServiceImpl.class);

    private final ProjectMemberRepository memberRepository;
    private final ProjectAuthorizationService authorizationService;
    private final Clock clock;

    public ProjectMemberServiceImpl(ProjectMemberRepository memberRepository,
                                    ProjectAuthorizationService authorizationService,
                                    Clock clock) {
        this.memberRepository = memberRepository;
        this.authorizationService = authorizationService;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    @Override
    public List<ProjectMemberResponse> listMembers(String projectId) {
        authorizationService.requirePermission(projectId, ProjectPermission.MEMBER_MANAGE);

        return memberRepository.findByProjectId(projectId)
                .stream()
                .map(ProjectMemberServiceImpl::toResponse)
                .toList();
    }

    @Transactional
    @Override
    public ProjectMemberResponse addMember(String projectId,
                                           ProjectMemberRequest request) {
        authorizationService.requirePermission(projectId, ProjectPermission.MEMBER_MANAGE);

        String actorId = authorizationService.requireAuthenticatedUserId();

        memberRepository.lockProject(projectId);

        authorizationService.requirePermission(projectId, ProjectPermission.MEMBER_MANAGE);

        String targetUserId = request.userId()
                .strip();

        /*
         * TODO:
         * platform.
         *
         * Requirements: 1. Verify that the user exists in the authoritative IAM
         * directory. 2. Verify that the user account is active and eligible for access.
         * 3. Use an immutable, globally unique IAM user identifier. 4. Do not rely on
         * display names or email addresses as identifiers. 5. Reject unknown, disabled,
         * or ineligible users. 6. Fail closed if IAM validation is unavailable. 7.
         * Never log IAM credentials, access tokens, or sensitive user data.
         *
         * Current POC behavior: The userId is accepted without IAM directory
         * validation. This must be implemented before production deployment.
         */
        if (memberRepository.findByProjectIdAndUserId(projectId, targetUserId)
                .isPresent()) {
            throw new ProjectMemberAlreadyExistsException();
        }

        ProjectMember member = new ProjectMember(UUID.randomUUID()
                .toString(),
                                                 projectId,
                                                 targetUserId,
                                                 request.role(),
                                                 true,
                                                 actorId,
                                                 clock.instant());

        memberRepository.insert(member);

        return toResponse(member);
    }

    @Transactional
    @Override
    public ProjectMemberResponse updateRole(String projectId,
                                            String memberId,
                                            ProjectMemberRoleRequest request) {
        authorizationService.requirePermission(projectId, ProjectPermission.MEMBER_MANAGE);

        memberRepository.lockProject(projectId);

        // Recheck under the lock to avoid acting on revoked authority.
        authorizationService.requirePermission(projectId, ProjectPermission.MEMBER_MANAGE);

        ProjectMember member = requireMember(projectId, memberId);
        ProjectRole newRole = request.role();

        if (member.role() == newRole) {
            return toResponse(member);
        }

        if (member.enabled() && member.role() == ProjectRole.PROJECT_ADMIN) {
            requireAnotherActiveAdministrator(projectId);
        }

        if (!memberRepository.updateRole(projectId, member.id(), newRole)) {
            logger.warn("Project member fails to update role with projectId: {}, memberId: {}", projectId, member.id());
            throw new ProjectMemberNotFoundException(projectId,
                                                     member.id());
        }

        return toResponse(new ProjectMember(member.id(),
                                            member.projectId(),
                                            member.userId(),
                                            newRole,
                                            member.enabled(),
                                            member.createdBy(),
                                            member.createdAt()));
    }

    @Transactional
    @Override
    public ProjectMemberResponse updateStatus(String projectId,
                                              String memberId,
                                              ProjectMemberStatusRequest request) {
        authorizationService.requirePermission(projectId, ProjectPermission.MEMBER_MANAGE);

        memberRepository.lockProject(projectId);

        authorizationService.requirePermission(projectId, ProjectPermission.MEMBER_MANAGE);

        ProjectMember member = requireMember(projectId, memberId);
        boolean enabled = request.enabled();

        if (member.enabled() == enabled) {
            return toResponse(member);
        }

        if (member.enabled() && member.role() == ProjectRole.PROJECT_ADMIN) {
            requireAnotherActiveAdministrator(projectId);
        }

        if (!memberRepository.updateEnabled(projectId, member.id(), enabled)) {
            logger.warn("Project member fails to update status with projectId: {}, memberId: {}", projectId, member.id());
            throw new ProjectMemberNotFoundException(projectId,
                                                     member.id());
        }

        return toResponse(new ProjectMember(member.id(),
                                            member.projectId(),
                                            member.userId(),
                                            member.role(),
                                            enabled,
                                            member.createdBy(),
                                            member.createdAt()));
    }

    private ProjectMember requireMember(String projectId,
                                        String memberId) {

        return memberRepository.findByProjectIdAndMemberId(projectId, memberId)
                .orElseThrow(() -> new ProjectMemberNotFoundException(projectId,
                                                                      memberId));
    }

    private void requireAnotherActiveAdministrator(String projectId) {
        if (memberRepository.countActiveAdministrators(projectId) <= 1) {
            throw new LastProjectAdministratorException();
        }
    }

    private static ProjectMemberResponse toResponse(ProjectMember member) {
        return new ProjectMemberResponse(member.id(),
                                         member.projectId(),
                                         member.userId(),
                                         member.role(),
                                         member.enabled(),
                                         member.createdBy(),
                                         member.createdAt());
    }
}
