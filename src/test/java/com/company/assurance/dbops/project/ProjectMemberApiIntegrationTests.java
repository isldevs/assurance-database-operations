package com.company.assurance.dbops.project;

import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.company.assurance.dbops.common.api.CorrelationIdFilter;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
public class ProjectMemberApiIntegrationTests {

    private static final String PROJECTS_URL = "/api/v1/projects";
    private static final String BASE_URL = PROJECTS_URL + "/{projectId}/members";
    private static final String ROLE_URL = BASE_URL + "/{memberId}/role";
    private static final String STATUS_URL = BASE_URL + "/{memberId}/status";

    private static final String ADMIN_USER = "test-admin";
    private static final String PROJECT_CREATE = "PROJECT_CREATE";

    private static final String CORRELATION_ID = "79c3e403-22f2-438f-a987-483108a0a721";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void creatorCanListMembers() throws Exception {

        String projectId = createProject();

        mockMvc.perform(get(BASE_URL, projectId).with(user(ADMIN_USER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].userId").value(ADMIN_USER))
                .andExpect(jsonPath("$.data[0].role").value("PROJECT_ADMIN"));
    }

    @Test
    void adminCanAddMember() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(post(BASE_URL, projectId).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest("test-dba", "DBA")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.userId").value("test-dba"))
                .andExpect(jsonPath("$.data.role").value("DBA"))
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andReturn();

        String memberId = dataField(result, "memberId");

        Integer count = jdbcTemplate.queryForObject("""
                                                    SELECT COUNT(*)
                                                    FROM db_project_member
                                                    WHERE id = ?
                                                      AND project_id = ?
                                                      AND user_id = ?
                                                      AND role_code = 'DBA'
                                                      AND enabled = TRUE
                                                    """, Integer.class, memberId, projectId, "test-dba");

        assertEquals(1, count);
    }

    @Test
    void duplicateMemberReturnsConflict() throws Exception {

        String projectId = createProject();

        addMember(projectId, "test-dba", "DBA");

        mockMvc.perform(post(BASE_URL, projectId).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest("test-dba", "DBA")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_ALREADY_EXISTS"));
    }

    @Test
    void adminCanChangeMemberRole() throws Exception {

        String projectId = createProject();
        String memberId = addMember(projectId, "test-dba", "DBA");

        mockMvc.perform(patch(ROLE_URL, projectId, memberId).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(roleRequest("OPERATOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.role").value("OPERATOR"));

        String role = jdbcTemplate.queryForObject("""
                                                  SELECT role_code
                                                  FROM db_project_member
                                                  WHERE id = ?
                                                  """, String.class, memberId);

        assertEquals("OPERATOR", role);
    }

    @Test
    void adminCanDisableAndReenableMember() throws Exception {

        String projectId = createProject();
        String memberId = addMember(projectId, "test-viewer", "VIEWER");

        updateStatus(projectId, memberId, false);

        assertFalse(isMemberEnabled(memberId));

        updateStatus(projectId, memberId, true);

        assertTrue(isMemberEnabled(memberId));
    }

    @Test
    void cannotDisableLastAdministrator() throws Exception {

        String projectId = createProject();

        String adminMemberId = jdbcTemplate.queryForObject("""
                                                           SELECT id
                                                           FROM db_project_member
                                                           WHERE project_id = ?
                                                             AND user_id = ?
                                                           """, String.class, projectId, ADMIN_USER);

        mockMvc.perform(patch(STATUS_URL, projectId, adminMemberId).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(statusRequest(false)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("LAST_PROJECT_ADMINISTRATOR"));

        assertTrue(isMemberEnabled(adminMemberId));
    }

    @Test
    void viewerCannotAddMembers() throws Exception {

        String projectId = createProject();

        addMember(projectId, "test-viewer", "VIEWER");

        mockMvc.perform(post(BASE_URL, projectId).with(user("test-viewer"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest("unauthorized-target", "DBA")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_ACCESS_DENIED"));

        Integer count = jdbcTemplate.queryForObject("""
                                                    SELECT COUNT(*)
                                                    FROM db_project_member
                                                    WHERE project_id = ?
                                                      AND user_id = ?
                                                    """, Integer.class, projectId, "unauthorized-target");

        assertEquals(0, count);
    }

    @Test
    void cannotModifyMemberFromAnotherProject() throws Exception {

        String projectA = createProject();
        String projectB = createProject();

        String memberB = addMember(projectB, "other-member", "VIEWER");

        mockMvc.perform(patch(ROLE_URL, projectA, memberB).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(roleRequest("DBA")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_NOT_FOUND"));

        String role = jdbcTemplate.queryForObject("""
                                                  SELECT role_code
                                                  FROM db_project_member
                                                  WHERE id = ?
                                                  """, String.class, memberB);

        assertEquals("VIEWER", role);
    }

    @Test
    void unauthenticatedUserCannotListMembers() throws Exception {

        String projectId = createProject();

        mockMvc.perform(get(BASE_URL, projectId).header(CorrelationIdFilter.HEADER, CORRELATION_ID))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(CorrelationIdFilter.HEADER, CORRELATION_ID));
    }

    @Test
    void invalidMemberRequestReturnsBadRequest() throws Exception {

        String projectId = createProject();

        mockMvc.perform(post(BASE_URL, projectId).with(user(ADMIN_USER))
                .header(CorrelationIdFilter.HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidMemberRequest()))
                .andExpect(status().isBadRequest())
                .andExpect(header().string(CorrelationIdFilter.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.message").value("Request validation failed"))
                .andExpect(jsonPath("$.error.details.length()").value(2))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void invalidMemberRequestWithoutCorrelationIdGeneratesCorrelationId() throws Exception {

        String projectId = createProject();

        MvcResult result = mockMvc.perform(post(BASE_URL, projectId).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidMemberRequest()))
                .andExpect(status().isBadRequest())
                .andExpect(header().exists(CorrelationIdFilter.HEADER))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andReturn();

        String headerCorrelationId = result.getResponse()
                .getHeader(CorrelationIdFilter.HEADER);

        String bodyCorrelationId = objectMapper.readTree(result.getResponse()
                .getContentAsString())
                .path("correlationId")
                .asString();

        assertNotNull(headerCorrelationId, "Correlation ID response header must be present");

        assertEquals(headerCorrelationId, bodyCorrelationId, "Response header and body correlation IDs must match");

        UUID generatedId = assertDoesNotThrow(() -> UUID.fromString(headerCorrelationId), "Generated correlation ID must be a valid UUID");

        assertEquals(4, generatedId.version(), "Generated correlation ID must be a version 4 UUID");

        assertEquals(generatedId.toString(), headerCorrelationId, "Generated correlation ID must use canonical UUID format");
    }

    private String createProject() throws Exception {

        String projectCode = "P_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(Locale.ROOT);

        MvcResult result = mockMvc.perform(post(PROJECTS_URL).with(user(ADMIN_USER).authorities(new SimpleGrantedAuthority(PROJECT_CREATE)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(projectRequest(projectCode)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.projectId").isNotEmpty())
                .andReturn();

        return dataField(result, "projectId");
    }

    private String addMember(String projectId,
                             String userId,
                             String role) throws Exception {

        MvcResult result = mockMvc.perform(post(BASE_URL, projectId).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberRequest(userId, role)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.memberId").isNotEmpty())
                .andReturn();

        return dataField(result, "memberId");
    }

    private void updateStatus(String projectId,
                              String memberId,
                              boolean enabled) throws Exception {

        mockMvc.perform(patch(STATUS_URL, projectId, memberId).with(user(ADMIN_USER))
                .contentType(MediaType.APPLICATION_JSON)
                .content(statusRequest(enabled)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.enabled").value(enabled));
    }

    private boolean isMemberEnabled(String memberId) {

        Boolean enabled = jdbcTemplate.queryForObject("""
                                                      SELECT enabled
                                                      FROM db_project_member
                                                      WHERE id = ?
                                                      """, Boolean.class, memberId);

        assertNotNull(enabled, "Project member enabled status must not be null");

        return enabled;
    }

    private String dataField(MvcResult result,
                             String field) throws Exception {

        return objectMapper.readTree(result.getResponse()
                .getContentAsString())
                .path("data")
                .path(field)
                .asString();
    }

    private static String projectRequest(String projectCode) {

        return """
               {
                   "projectCode": "%s",
                   "projectName": "Membership Test Project",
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

    private static String roleRequest(String role) {

        return """
               {
                   "role": "%s"
               }
               """.formatted(role);
    }

    private static String statusRequest(boolean enabled) {

        return """
               {
                   "enabled": %s
               }
               """.formatted(enabled);
    }

    private static String invalidMemberRequest() {

        return """
               {
                   "userId": "",
                   "role": null
               }
               """;
    }
}
