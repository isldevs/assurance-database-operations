package com.company.assurance.dbops.project.authorization;

import java.util.Objects;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationTrustResolver;
import org.springframework.security.authentication.AuthenticationTrustResolverImpl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.exception.ProjectAccessDeniedException;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;

@Service
public class ProjectAuthorizationService {

    private final ProjectMemberRepository memberRepository;
    private final AuthenticationTrustResolver trustResolver = new AuthenticationTrustResolverImpl();

    public ProjectAuthorizationService(ProjectMemberRepository memberRepository) {
        this.memberRepository = memberRepository;
    }

    public String requireAuthenticatedUserId() {

        Authentication authentication = SecurityContextHolder.getContext()
                .getAuthentication();

        if (authentication == null || !authentication.isAuthenticated() || trustResolver.isAnonymous(
                                                                                                     authentication) || authentication instanceof AnonymousAuthenticationToken) {
            throw new ProjectAccessDeniedException();
        }

        String userId = authentication.getName();

        if (userId == null || userId.isBlank() || userId.length() > 128) {
            throw new ProjectAccessDeniedException();
        }

        return userId;
    }

    @Transactional(readOnly = true)
    public ProjectMember requireMembership(String projectId) {

        String userId = requireAuthenticatedUserId();

        if (projectId == null || projectId.isBlank()) {
            throw new ProjectAccessDeniedException();
        }

        ProjectMember member = memberRepository.findByProjectIdAndUserId(projectId, userId)
                .orElseThrow(ProjectAccessDeniedException::new);

        if (!member.enabled()) {
            throw new ProjectAccessDeniedException();
        }

        return member;
    }

    @Transactional(readOnly = true)
    public void requirePermission(String projectId,
                                  ProjectPermission permission) {

        Objects.requireNonNull(permission, "permission must not be null");

        ProjectMember member = requireMembership(projectId);

        if (!member.hasPermission(permission)) {
            throw new ProjectAccessDeniedException();
        }
    }

    @Transactional(readOnly = true)
    public boolean hasPermission(String projectId,
                                 ProjectPermission permission) {

        if (permission == null) {
            return false;
        }

        try {
            requirePermission(projectId, permission);
            return true;
        } catch (ProjectAccessDeniedException ex) {
            return false;
        }
    }
}
