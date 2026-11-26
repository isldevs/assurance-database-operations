package com.company.assurance.dbops.security;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@SpringBootTest
@ActiveProfiles("test")
class AuthenticationSecurityIntegrationTests {

    @Autowired private WebApplicationContext context;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void rejectsUnauthenticatedProjectList() throws Exception {
        mockMvc.perform(get("/api/v1/projects")).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsProjectCreationWithoutGlobalAuthority() throws Exception {

        mockMvc.perform(
                        post("/api/v1/projects")
                                .with(user("viewer"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validProjectRequest()))
                .andExpect(status().isForbidden());
    }

    @Test
    void allowsAuthenticatedProjectListAtHttpBoundary() throws Exception {

        mockMvc.perform(
                        get("/api/v1/projects")
                                .with(
                                        user("developer-01")
                                                .authorities(
                                                        new SimpleGrantedAuthority(
                                                                "PROJECT_CREATE"))))
                .andExpect(status().isOk());
    }

    private static String validProjectRequest() {
        return """
                {
                  "projectCode": "SECURITY_AUTH_TEST",
                  "projectName": "Security Authentication Test",
                  "ownerName": "Security Team"
                }
                """;
    }
}
