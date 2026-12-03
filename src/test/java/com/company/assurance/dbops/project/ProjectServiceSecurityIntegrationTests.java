package com.company.assurance.dbops.project;

import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.entity.Project;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.company.assurance.dbops.project.service.ProjectService;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SpringBootTest
@ActiveProfiles("test")
public class ProjectServiceSecurityIntegrationTests {

    private static final String USER_ID = "test-user";

    @Autowired
    private ProjectService projectService;

    @MockitoBean
    private ProjectRepository projectRepository;

    @MockitoBean
    private ProjectMemberRepository projectMemberRepository;

    @MockitoBean
    private ProjectAuthorizationService authorizationService;

    @Test
    void createProjectRejectsMissingAuthentication() {

        assertThrows(AuthenticationCredentialsNotFoundException.class, () -> projectService.createProject(request()));

        verifyNoInteractions(authorizationService, projectRepository, projectMemberRepository);
    }

    @Test
    @WithMockUser(authorities = "DATASOURCE_CATALOG_MANAGE")
    void createProjectRejectsMissingProjectCreateAuthority() {

        assertThrows(AccessDeniedException.class, () -> projectService.createProject(request()));

        verifyNoInteractions(authorizationService, projectRepository, projectMemberRepository);
    }

    @Test
    @WithMockUser(username = USER_ID, authorities = "PROJECT_CREATE")
    void createProjectAcceptsProjectCreateAuthority() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        var response = projectService.createProject(request());

        assertEquals("WING_CORE", response.projectCode());
        assertEquals(USER_ID, response.createdBy());

        verify(projectRepository).insert(any(Project.class));

        verify(projectMemberRepository).insert(any(ProjectMember.class));
    }

    @Test
    void listProjectsRejectsMissingAuthentication() {

        SecurityContextHolder.clearContext();

        assertThrows(AuthenticationCredentialsNotFoundException.class, () -> projectService.listProjects());

        verifyNoInteractions(authorizationService, projectRepository);
    }

    @Test
    void projectServiceIsSpringManagedProxy() {

        assertTrue(AopUtils.isAopProxy(projectService), "ProjectService must be a Spring-managed proxy");
    }

    @Test
    @WithMockUser(username = USER_ID)
    void listProjectsAcceptsAuthenticatedUser() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        when(projectRepository.findAccessibleByUserId(USER_ID)).thenReturn(java.util.List.of());

        var response = projectService.listProjects();

        assertTrue(response.isEmpty());

        verify(authorizationService).requireAuthenticatedUserId();

        verify(projectRepository).findAccessibleByUserId(USER_ID);
    }

    private static CreateProjectRequest request() {

        return new CreateProjectRequest("wing_core",
                                        "Core Banking",
                                        "Core Team");
    }
}
