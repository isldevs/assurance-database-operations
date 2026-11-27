package com.company.assurance.dbops.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("Security Error Response Integration Tests")
public class SecurityErrorResponseIntegrationTests {
    private static final String PROJECTS_URL = "/api/v1/projects";

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("Unauthenticated request returns structured 401 response")
    void unauthenticatedRequest_returnsUnauthorizedError() throws Exception {

        mockMvc.perform(get(PROJECTS_URL).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
                .andExpect(jsonPath("$.error.message").value("Authentication is required"));
    }

    @Test
    @DisplayName("Forbidden request returns structured 403 response")
    void forbiddenRequest_returnsAccessDeniedError() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user("viewer"))
                .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"))
                .andExpect(jsonPath("$.error.message").value("You do not have permission to perform this operation"));
    }

    @Test
    @DisplayName("Unauthorized response must not be cached")
    void unauthorizedResponse_containsNoStoreHeader() throws Exception {

        mockMvc.perform(get(PROJECTS_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }

    @Test
    @DisplayName("Forbidden response must not be cached")
    void forbiddenResponse_containsNoStoreHeader() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user("viewer")))
                .andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }

    @Test
    @DisplayName("Unauthorized response includes correlation ID")
    void unauthorizedResponse_containsCorrelationId() throws Exception {

        mockMvc.perform(get(PROJECTS_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.correlationId").isString())
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    @DisplayName("Forbidden response includes correlation ID")
    void forbiddenResponse_containsCorrelationId() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user("viewer")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.correlationId").isString())
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    @Test
    @DisplayName("Unauthorized response does not expose internal information")
    void unauthorizedResponse_doesNotExposeInternalInformation() throws Exception {

        var response = mockMvc.perform(get(PROJECTS_URL))
                .andExpect(status().isUnauthorized())
                .andReturn()
                .getResponse();

        assertNoSensitiveInformation(response.getContentAsString());
    }

    @Test
    @DisplayName("Forbidden response does not expose internal information")
    void forbiddenResponse_doesNotExposeInternalInformation() throws Exception {

        var response = mockMvc.perform(post(PROJECTS_URL).with(user("viewer")))
                .andExpect(status().isForbidden())
                .andReturn()
                .getResponse();

        assertNoSensitiveInformation(response.getContentAsString());
    }

    @Test
    @DisplayName("Unauthorized response contains HTTP Basic challenge")
    void unauthorizedResponse_containsAuthenticationChallenge() throws Exception {

        mockMvc.perform(get(PROJECTS_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"dbops\""));
    }

    private static void assertNoSensitiveInformation(String responseBody) {

        assertThat(responseBody).doesNotContainIgnoringCase("stackTrace")
                .doesNotContainIgnoringCase("java.lang.")
                .doesNotContainIgnoringCase("org.springframework.")
                .doesNotContainIgnoringCase("com.company.assurance.")
                .doesNotContainIgnoringCase("SQLException")
                .doesNotContainIgnoringCase("jdbc:postgresql:")
                .doesNotContainIgnoringCase("jdbc:oracle:")
                .doesNotContainIgnoringCase("password")
                .doesNotContainIgnoringCase("vaultToken")
                .doesNotContainIgnoringCase("accessToken")
                .doesNotContainIgnoringCase("secretRef");
    }
}
