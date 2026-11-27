package com.company.assurance.dbops.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("Security Authentication Integration Tests")
public class SecurityAuthenticationIntegrationTests {
    private static final String PROJECTS_URL = "/api/v1/projects";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Anonymous user cannot read projects")
    void anonymousUser_cannotReadProjects() throws Exception {

        mockMvc.perform(get(PROJECTS_URL))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Anonymous user cannot create a project")
    void anonymousUser_cannotCreateProject() throws Exception {

        mockMvc.perform(post(PROJECTS_URL))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Authenticated user without permission cannot create a project")
    void authenticatedUserWithoutPermission_cannotCreateProject() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user("viewer").authorities(new SimpleGrantedAuthority("PROJECT_READ"))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Unrelated authority cannot grant project creation permission")
    void unrelatedAuthority_cannotCreateProject() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user("catalog-manager").authorities(new SimpleGrantedAuthority("DATASOURCE_CATALOG_MANAGE"))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Forged identity headers cannot bypass project creation permission")
    void forgedIdentityHeaders_cannotBypassAuthorization() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user("viewer"))
                .header("X-User-Id", "admin")
                .header("X-User-Role", "PROJECT_ADMIN")
                .header("X-Authority", "PROJECT_CREATE"))
                .andExpect(status().isForbidden());
    }
}
