package com.company.assurance.dbops.project;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@ActiveProfiles("test")
public class ProjectMemberApiIntegrationTests {
    private static final String BASE_URL = "/api/v1/projects/{projectId}/members";

    @Autowired private WebApplicationContext webApplicationContext;

    @Autowired private ObjectMapper objectMapper;

    @Autowired private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc =
                MockMvcBuilders.webAppContextSetup(webApplicationContext)
                        .apply(springSecurity())
                        .build();
    }

    @Test
    void creatorCanListMembers() throws Exception {
        String projectId = createProject();

        mockMvc.perform(get(BASE_URL, projectId).with(user("test-admin")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].userId").value("test-admin"))
                .andExpect(jsonPath("$.data[0].role").value("PROJECT_ADMIN"));
    }

    @Test
    void adminCanAddMember() throws Exception {
        String projectId = createProject();

        MvcResult result =
                mockMvc.perform(
                                post(BASE_URL, projectId)
                                        .with(user("test-admin"))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "userId": "test-dba",
                                                  "role": "DBA"
                                                }
                                                """))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.userId").value("test-dba"))
                        .andExpect(jsonPath("$.data.role").value("DBA"))
                        .andExpect(jsonPath("$.data.enabled").value(true))
                        .andReturn();

        String memberId = dataField(result, "memberId");

        Integer count =
                jdbcTemplate.queryForObject(
                        """
                SELECT COUNT(*)
                FROM db_project_member
                WHERE id = ?
                  AND project_id = ?
                  AND user_id = ?
                  AND role_code = 'DBA'
                  AND enabled = TRUE
                """,
                        Integer.class,
                        memberId,
                        projectId,
                        "test-dba");

        assertEquals(1, count);
    }

    @Test
    void duplicateMemberReturnsConflict() throws Exception {
        String projectId = createProject();

        addMember(projectId, "test-dba", "DBA");

        mockMvc.perform(
                        post(BASE_URL, projectId)
                                .with(user("test-admin"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                    {
                                      "userId": "test-dba",
                                      "role": "DBA"
                                    }
                                    """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("PROJECT_MEMBER_ALREADY_EXISTS"));
    }

    @Test
    void adminCanChangeMemberRole() throws Exception {
        String projectId = createProject();
        String memberId = addMember(projectId, "test-dba", "DBA");

        mockMvc.perform(
                        patch(BASE_URL + "/{memberId}/role", projectId, memberId)
                                .with(user("test-admin"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "role": "OPERATOR"
                                        }
                                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("OPERATOR"));

        String role =
                jdbcTemplate.queryForObject(
                        "SELECT role_code FROM db_project_member WHERE id = ?",
                        String.class,
                        memberId);

        assertEquals("OPERATOR", role);
    }

    @Test
    void adminCanDisableAndReenableMember() throws Exception {
        String projectId = createProject();
        String memberId = addMember(projectId, "test-viewer", "VIEWER");

        updateStatus(projectId, memberId, false);

        Boolean disabled =
                jdbcTemplate.queryForObject(
                        "SELECT enabled FROM db_project_member WHERE id = ?",
                        Boolean.class,
                        memberId);

        assertFalse(disabled);

        updateStatus(projectId, memberId, true);

        Boolean enabled =
                jdbcTemplate.queryForObject(
                        "SELECT enabled FROM db_project_member WHERE id = ?",
                        Boolean.class,
                        memberId);

        assertTrue(enabled);
    }

    @Test
    void cannotDisableLastAdministrator() throws Exception {
        String projectId = createProject();

        String adminMemberId =
                jdbcTemplate.queryForObject(
                        """
                SELECT id
                FROM db_project_member
                WHERE project_id = ?
                  AND user_id = 'test-admin'
                """,
                        String.class,
                        projectId);

        mockMvc.perform(
                        patch(BASE_URL + "/{memberId}/status", projectId, adminMemberId)
                                .with(user("test-admin"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "enabled": false
                                        }
                                        """))
                .andExpect(status().isConflict());

        Boolean enabled =
                jdbcTemplate.queryForObject(
                        "SELECT enabled FROM db_project_member WHERE id = ?",
                        Boolean.class,
                        adminMemberId);

        assertTrue(enabled);
    }

    @Test
    void viewerCannotAddMembers() throws Exception {
        String projectId = createProject();
        addMember(projectId, "test-viewer", "VIEWER");

        mockMvc.perform(
                        post(BASE_URL, projectId)
                                .with(user("test-viewer"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "userId": "unauthorized-target",
                                          "role": "DBA"
                                        }
                                        """))
                .andExpect(status().isForbidden());

        Integer count =
                jdbcTemplate.queryForObject(
                        """
                SELECT COUNT(*)
                FROM db_project_member
                WHERE project_id = ?
                  AND user_id = 'unauthorized-target'
                """,
                        Integer.class,
                        projectId);

        assertEquals(0, count);
    }

    @Test
    void cannotModifyMemberFromAnotherProject() throws Exception {
        String projectA = createProject();
        String projectB = createProject();

        String memberB = addMember(projectB, "other-member", "VIEWER");

        mockMvc.perform(
                        patch(BASE_URL + "/{memberId}/role", projectA, memberB)
                                .with(user("test-admin"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "role": "DBA"
                                        }
                                        """))
                .andExpect(status().isNotFound());

        String role =
                jdbcTemplate.queryForObject(
                        "SELECT role_code FROM db_project_member WHERE id = ?",
                        String.class,
                        memberB);

        assertEquals("VIEWER", role);
    }

    @Test
    void unauthenticatedUserCannotListMembers() throws Exception {
        String projectId = createProject();

        mockMvc.perform(get(BASE_URL, projectId)).andExpect(status().isUnauthorized());
    }

    @Test
    void invalidMemberRequestReturnsBadRequest() throws Exception {
        String projectId = createProject();

        mockMvc.perform(
                        post(BASE_URL, projectId)
                                .with(user("test-admin"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "userId": "",
                                          "role": null
                                        }
                                        """))
                .andExpect(status().isBadRequest());
    }

    private String createProject() throws Exception {
        String code =
                "P_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();

        MvcResult result =
                mockMvc.perform(
                                post("/api/v1/projects")
                                        .with(
                                                user("test-admin")
                                                        .authorities(
                                                                new org.springframework.security
                                                                        .core.authority
                                                                        .SimpleGrantedAuthority(
                                                                        "PROJECT_CREATE")))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "projectCode": "%s",
                                                  "projectName": "Membership Test Project",
                                                  "ownerName": "Security Team"
                                                }
                                                """
                                                        .formatted(code)))
                        .andExpect(status().isCreated())
                        .andReturn();

        return dataField(result, "projectId");
    }

    private String addMember(String projectId, String userId, String role) throws Exception {

        MvcResult result =
                mockMvc.perform(
                                post(BASE_URL, projectId)
                                        .with(user("test-admin"))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                """
                                                {
                                                  "userId": "%s",
                                                  "role": "%s"
                                                }
                                                """
                                                        .formatted(userId, role)))
                        .andExpect(status().isCreated())
                        .andReturn();

        return dataField(result, "memberId");
    }

    private void updateStatus(String projectId, String memberId, boolean enabled) throws Exception {

        mockMvc.perform(
                        patch(BASE_URL + "/{memberId}/status", projectId, memberId)
                                .with(user("test-admin"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        """
                                        {
                                          "enabled": %s
                                        }
                                        """
                                                .formatted(enabled)))
                .andExpect(status().isOk());
    }

    private String dataField(MvcResult result, String field) throws Exception {

        return objectMapper
                .readTree(result.getResponse().getContentAsString())
                .path("data")
                .path(field)
                .asString();
    }
}
