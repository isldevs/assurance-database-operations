package com.company.assurance.dbops.common.api;

import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(addFilters = true)
@ActiveProfiles("test")
@Transactional
@Import(CorrelationIdIntegrationTests.ControlledFailureController.class)
class CorrelationIdIntegrationTests {

    private static final String PROJECTS_URL = "/api/v1/projects";

    private static final String MEMBERS_URL = PROJECTS_URL + "/{projectId}/members";

    private static final String MEMBER_ROLE_URL = MEMBERS_URL + "/{memberId}/role";

    private static final String FAILURE_URL = "/api/v1/test-support/correlation-id/failure";

    private static final String HEADER = CorrelationIdFilter.HEADER;

    private static final String ADMIN_USER = "correlation-test-admin";
    private static final String VIEWER_USER = "correlation-test-viewer";
    private static final String PROJECT_CREATE = "PROJECT_CREATE";

    private static final String CORRELATION_ID = "79c3e403-22f2-438f-a987-483108a0a721";

    private static final String SECOND_CORRELATION_ID = "96d18492-81c2-45c0-9464-5f7c929f87b4";

    private static final String INTERNAL_FAILURE_MESSAGE = "Controlled internal failure containing private diagnostic information";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    // ---------------------------------------------------------
    // Successful responses
    // ---------------------------------------------------------

    @Test
    void successfulRequestPreservesCorrelationId() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    @Test
    void createdResponsePreservesCorrelationId() throws Exception {

        MvcResult result = mockMvc.perform(post(PROJECTS_URL).with(user(ADMIN_USER).authorities(new SimpleGrantedAuthority(PROJECT_CREATE)))
                .header(HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest(newProjectCode())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.projectId").isNotEmpty())
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    // ---------------------------------------------------------
    // HTTP 400 - Request validation
    // ---------------------------------------------------------

    @Test
    void validationFailurePreservesCorrelationId() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(post(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "userId": "",
                             "role": null
                         }
                         """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.message").value("Request validation failed"))
                .andExpect(jsonPath("$.error.details.length()").value(2))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    @Test
    void malformedJsonPreservesCorrelationId() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(post(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "userId": "test-user",
                             "role":
                         """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST_BODY"))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    @Test
    void invalidEnumValuePreservesCorrelationId() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(post(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest("test-user", "INVALID_ROLE")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST_BODY"))
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    // ---------------------------------------------------------
    // HTTP 401 - Authentication
    // ---------------------------------------------------------

    @Test
    void unauthenticatedRequestPreservesCorrelationId() throws Exception {

        String projectId = createProject();

        mockMvc.perform(get(MEMBERS_URL, projectId).header(HEADER, CORRELATION_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HEADER, CORRELATION_ID));

        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void unauthenticatedRequestWithoutHeaderGeneratesCorrelationId() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(HEADER))
                .andReturn();

        assertUuidV4(result.getResponse()
                .getHeader(HEADER));

        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    // ---------------------------------------------------------
    // HTTP 403 - Authorization
    // ---------------------------------------------------------

    @Test
    void missingGlobalAuthorityPreservesCorrelationId() throws Exception {

        mockMvc.perform(post(PROJECTS_URL).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest(newProjectCode())))
                .andExpect(status().isForbidden())
                .andExpect(header().string(HEADER, CORRELATION_ID));

        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY));
    }

    @Test
    void projectAuthorizationFailurePreservesCorrelationId() throws Exception {

        String projectId = createProject();

        addMember(projectId, VIEWER_USER, "VIEWER");

        MvcResult result = mockMvc.perform(post(MEMBERS_URL, projectId).with(user(VIEWER_USER))
                .header(HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest("unauthorized-user", "DBA")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_ACCESS_DENIED"))
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    @Test
    void nonMemberAccessDeniedPreservesCorrelationId() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId).with(user("non-member"))
                .header(HEADER, CORRELATION_ID))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_ACCESS_DENIED"))
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    // ---------------------------------------------------------
    // HTTP 404 - Resource not found
    // ---------------------------------------------------------

    @Test
    void memberNotFoundPreservesCorrelationId() throws Exception {

        String projectId = createProject();
        String missingMemberId = UUID.randomUUID()
                .toString();

        MvcResult result = mockMvc.perform(patch(MEMBER_ROLE_URL, projectId, missingMemberId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "role": "DBA"
                         }
                         """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_NOT_FOUND"))
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    // ---------------------------------------------------------
    // HTTP 409 - Business conflict
    // ---------------------------------------------------------

    @Test
    void duplicateMembershipPreservesCorrelationId() throws Exception {

        String projectId = createProject();

        addMember(projectId, VIEWER_USER, "VIEWER");

        MvcResult result = mockMvc.perform(post(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(VIEWER_USER, "VIEWER")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_ALREADY_EXISTS"))
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);
    }

    // ---------------------------------------------------------
    // HTTP 500 - Controlled unexpected failure
    // ---------------------------------------------------------

    @Test
    void unexpectedExceptionPreservesCorrelationId() throws Exception {

        MvcResult result = mockMvc.perform(get(FAILURE_URL).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"))
                .andExpect(jsonPath("$.error.message").value("An unexpected error occurred."))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andReturn();

        assertCorrelationId(result, CORRELATION_ID);

        String responseBody = result.getResponse()
                .getContentAsString();

        assertFalse(responseBody.contains(INTERNAL_FAILURE_MESSAGE), "Internal exception message must not be exposed");

        assertFalse(responseBody.contains("IllegalStateException"), "Internal exception class must not be exposed");

        assertFalse(responseBody.contains("stackTrace"), "Stack trace must not be exposed");
    }

    @Test
    void unexpectedExceptionWithoutHeaderGeneratesCorrelationId() throws Exception {

        MvcResult result = mockMvc.perform(get(FAILURE_URL).with(user(ADMIN_USER)))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"))
                .andReturn();

        assertGeneratedCorrelationId(result);
    }

    // ---------------------------------------------------------
    // Missing and invalid correlation IDs
    // ---------------------------------------------------------

    @Test
    void missingCorrelationIdGeneratesUuid() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();

        assertGeneratedCorrelationId(result);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "request 123", "-request", "_request", "request/123", "request:123", "request,123", "<script>alert(1)</script>"})
    void invalidCorrelationIdIsSafelyReplaced(String invalidId) throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, invalidId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();

        String generatedId = assertGeneratedCorrelationId(result);

        assertNotEquals(invalidId, generatedId, "Invalid correlation ID must not be propagated");
    }

    @ParameterizedTest
    @ValueSource(ints = {65, 128, 1024})
    void oversizedCorrelationIdIsSafelyReplaced(int length) throws Exception {

        String projectId = createProject();
        String oversizedId = "A".repeat(length);

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, oversizedId))
                .andExpect(status().isOk())
                .andReturn();

        String generatedId = assertGeneratedCorrelationId(result);

        assertNotEquals(oversizedId, generatedId);
    }

    @Test
    void maximumLengthCorrelationIdIsPreserved() throws Exception {

        String projectId = createProject();
        String maximumLengthId = "A".repeat(64);

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, maximumLengthId))
                .andExpect(status().isOk())
                .andReturn();

        assertCorrelationId(result, maximumLengthId);
    }

    @Test
    void duplicateCorrelationIdHeadersAreSafelyReplaced() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID, SECOND_CORRELATION_ID))
                .andExpect(status().isOk())
                .andReturn();

        String generatedId = assertGeneratedCorrelationId(result);

        assertNotEquals(CORRELATION_ID, generatedId);
        assertNotEquals(SECOND_CORRELATION_ID, generatedId);
    }

    @Test
    void identicalDuplicateCorrelationIdHeadersAreSafelyReplaced() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID, CORRELATION_ID))
                .andExpect(status().isOk())
                .andReturn();

        assertNotEquals(CORRELATION_ID, assertGeneratedCorrelationId(result));
    }

    // ---------------------------------------------------------
    // Request isolation
    // ---------------------------------------------------------

    @Test
    void independentRequestsPreserveTheirOwnCorrelationIds() throws Exception {

        String projectId = createProject();

        MvcResult firstResult = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID))
                .andExpect(status().isOk())
                .andReturn();

        assertCorrelationId(firstResult, CORRELATION_ID);

        MvcResult secondResult = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .header(HEADER, SECOND_CORRELATION_ID))
                .andExpect(status().isOk())
                .andReturn();

        assertCorrelationId(secondResult, SECOND_CORRELATION_ID);

        assertNotEquals(firstResult.getResponse()
                .getHeader(HEADER),
                        secondResult.getResponse()
                                .getHeader(HEADER));
    }

    @Test
    void independentRequestsWithoutHeadersGenerateDifferentIds() throws Exception {

        String projectId = createProject();

        MvcResult firstResult = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER)))
                .andExpect(status().isOk())
                .andReturn();

        String firstId = assertGeneratedCorrelationId(firstResult);

        MvcResult secondResult = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER)))
                .andExpect(status().isOk())
                .andReturn();

        String secondId = assertGeneratedCorrelationId(secondResult);

        assertNotEquals(firstId, secondId, "Independent requests must receive different generated IDs");
    }

    @Test
    void failedRequestDoesNotLeakCorrelationIdIntoNextRequest() throws Exception {

        String projectId = createProject();

        MvcResult failedResult = mockMvc.perform(get(FAILURE_URL).with(user(ADMIN_USER))
                .header(HEADER, CORRELATION_ID))
                .andExpect(status().isInternalServerError())
                .andReturn();

        assertCorrelationId(failedResult, CORRELATION_ID);

        MvcResult successfulResult = mockMvc.perform(get(MEMBERS_URL, projectId).with(user(ADMIN_USER)))
                .andExpect(status().isOk())
                .andReturn();

        String generatedId = assertGeneratedCorrelationId(successfulResult);

        assertNotEquals(CORRELATION_ID, generatedId, "Failed request correlation ID must not leak into another request");
    }

    // ---------------------------------------------------------
    // Test fixtures
    // ---------------------------------------------------------

    private String createProject() throws Exception {

        MvcResult result = mockMvc.perform(post(PROJECTS_URL).with(user(ADMIN_USER).authorities(new SimpleGrantedAuthority(PROJECT_CREATE)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest(newProjectCode())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.projectId").isNotEmpty())
                .andReturn();

        return objectMapper.readTree(result.getResponse()
                .getContentAsString())
                .path("data")
                .path("projectId")
                .asString();
    }

    private void addMember(String projectId,
                           String userId,
                           String role) throws Exception {

        mockMvc.perform(post(MEMBERS_URL, projectId).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(userId, role)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true));
    }

    private static String newProjectCode() {

        return "CID_IT_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(Locale.ROOT);
    }

    private static String projectRequest(String projectCode) {

        return """
               {
                   "projectCode": "%s",
                   "projectName": "Correlation ID Integration Test",
                   "ownerName": "Security Team",
                   "promotionMode": "INDEPENDENT"
               }
               """.formatted(projectCode);
    }

    private static String memberRequest(String userId,
                                        String role) {

        return """
               {
                   "userId": "%s",
                   "role": "%s"
               }
               """.formatted(userId, role);
    }

    // ---------------------------------------------------------
    // Correlation ID assertions
    // ---------------------------------------------------------

    private void assertCorrelationId(MvcResult result,
                                     String expectedCorrelationId) throws Exception {

        String headerCorrelationId = result.getResponse()
                .getHeader(HEADER);

        String bodyCorrelationId = objectMapper.readTree(result.getResponse()
                .getContentAsString())
                .path("correlationId")
                .asString();

        assertNotNull(headerCorrelationId, "Correlation ID response header must be present");

        assertEquals(expectedCorrelationId, headerCorrelationId, "Unexpected response header correlation ID");

        assertEquals(expectedCorrelationId, bodyCorrelationId, "Unexpected response body correlation ID");

        assertEquals(headerCorrelationId, bodyCorrelationId, "Response header and body correlation IDs must match");

        assertEquals(1,
                     result.getResponse()
                             .getHeaders(HEADER)
                             .size(),
                     "Response must contain exactly one correlation ID header");

        assertEquals(expectedCorrelationId,
                     result.getRequest()
                             .getAttribute(CorrelationIdFilter.REQUEST_ATTRIBUTE),
                     "Request attribute must match the response correlation ID");

        assertNull(MDC.get(CorrelationIdFilter.MDC_KEY), "MDC must be cleaned after request processing");
    }

    private String assertGeneratedCorrelationId(MvcResult result) throws Exception {

        String correlationId = result.getResponse()
                .getHeader(HEADER);

        assertUuidV4(correlationId);
        assertCorrelationId(result, correlationId);

        return correlationId;
    }

    private static void assertUuidV4(String correlationId) {

        assertNotNull(correlationId, "Generated correlation ID must not be null");

        UUID uuid = assertDoesNotThrow(() -> UUID.fromString(correlationId), "Generated correlation ID must be a valid UUID");

        assertEquals(4, uuid.version(), "Generated correlation ID must be a version 4 UUID");

        assertEquals(2, uuid.variant(), "Generated correlation ID must use the RFC UUID variant");

        assertEquals(uuid.toString(), correlationId, "Generated correlation ID must use canonical UUID format");
    }

    // ---------------------------------------------------------
    // Test-only controller for controlled HTTP 500 responses
    // ---------------------------------------------------------

    @RestController
    static class ControlledFailureController {

        @GetMapping(FAILURE_URL)
        public void triggerUnexpectedException() {

            throw new IllegalStateException(INTERNAL_FAILURE_MESSAGE);
        }
    }
}
