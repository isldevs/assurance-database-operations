package com.company.assurance.dbops.project;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import com.company.assurance.dbops.common.api.CorrelationIdFilter;
import com.company.assurance.dbops.datasource.DataSourceSecretResolver;
import com.company.assurance.dbops.datasource.connection.DataSourceConnectionTester;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyRejectionReason;

import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@WithMockUser(username = "test-user", authorities = {"PROJECT_CREATE", "DATASOURCE_CATALOG_MANAGE"})
@Transactional
class ProjectTargetSecurityIntegrationTests {

    private static final String PROJECTS_URL = "/api/v1/projects";

    private static final String DATA_SOURCES_URL = "/api/v1/data-sources";

    private static final String ENVIRONMENTS_URL = "/api/v1/projects/{id}/environments";

    private static final String MAPPINGS_URL = "/api/v1/projects/{id}/data-sources";

    private static final String TEST_CONNECTION_URL = "/api/v1/projects/{id}/data-sources/{mappingId}/test-connection";

    private static final String APPROVED_URL = "jdbc:postgresql://127.0.0.1:1/security_test";

    private static final String UNAPPROVED_URL = "jdbc:postgresql://unapproved.invalid:5432/security_test";

    private static final String ERROR_CODE = "TARGET_NOT_REGISTERED";

    private static final String ERROR_MESSAGE = "Data source target policy mismatches with this JDBC URL";

    private static final String CORRELATION_ID = "79c3e403-22f2-438f-a987-483108a0a721";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private CorrelationIdFilter correlationIdFilter;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private DataSourceSecretResolver secretResolver;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private DataSourceConnectionTester connectionTester;

    private MockMvc mockMvc;

    private String projectId;

    private String committedDataSourceId;

    @BeforeEach
    void setUp() throws Exception {

        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .addFilters(correlationIdFilter)
                .apply(springSecurity())
                .build();

        projectId = createProject("SECURITY_TEST");

        createEnvironment(projectId, "UAT");

        createDataSource();
    }

    // =========================================================
    // Approved target mapping
    // =========================================================

    @Test
    void approvedTargetCanBeMapped() throws Exception {

        mockMvc.perform(post(MAPPINGS_URL, projectId).header(CorrelationIdFilter.HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mappingRequest(APPROVED_URL)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.projectDataSourceId").isNotEmpty())
                .andExpect(jsonPath("$.data.jdbcUrl").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist())
                .andExpect(jsonPath("$.data.username").doesNotExist())
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                .andExpect(header().string(CorrelationIdFilter.HEADER, CORRELATION_ID));

        assertEquals(1L, countProjectMappings(projectId));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =========================================================
    // Unapproved target mapping
    // =========================================================

    @Test
    void unapprovedTargetReturnsForbiddenWithoutPersistence() throws Exception {

        assertTargetNotApproved(mockMvc.perform(post(MAPPINGS_URL, projectId).header(CorrelationIdFilter.HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mappingRequest(UNAPPROVED_URL))));

        assertEquals(0L, countProjectMappings(projectId));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:postgresql://unapproved.invalid:1/security_test", "jdbc:postgresql://127.0.0.1:5432/security_test", "jdbc:postgresql://127.0.0.1:1/other_database", "jdbc:postgresql://localhost:1/security_test", "jdbc:postgresql://127.0.0.1:1/security_test?sslmode=disable", "jdbc:postgresql://127.0.0.1:1/security_test?sslmode=require", "jdbc:postgresql://127.0.0.1:1/security_test?user=admin", "jdbc:postgresql://127.0.0.1:1/security_test?password=test-secret", "jdbc:postgresql://127.0.0.1:1/security_test?currentSchema=other", "jdbc:postgresql://127.0.0.1:1,unapproved.invalid:5432/security_test"})
    void modifiedJdbcUrlCannotBePersisted(String jdbcUrl) throws Exception {

        MvcResult result = assertTargetNotApproved(mockMvc.perform(post(MAPPINGS_URL, projectId).header(CorrelationIdFilter.HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mappingRequest(jdbcUrl))));

        String responseBody = result.getResponse()
                .getContentAsString();
        System.out.println("TARGET APPROVAL RESPONSE: " + responseBody);

        assertFalse(responseBody.contains(jdbcUrl));

        assertEquals(0L, countProjectMappings(projectId));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =========================================================
    // Environment and project isolation
    // =========================================================

    @Test
    void approvalForUatCannotBeUsedInStage() throws Exception {

        createEnvironment(projectId, "STAGE");

        assertTargetNotApproved(mockMvc.perform(post(MAPPINGS_URL, projectId).header(CorrelationIdFilter.HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mappingRequest("STAGE", APPROVED_URL))));

        assertEquals(0L, countProjectMappings(projectId));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    @Test
    void approvalForOneProjectCannotBeUsedInAnotherProject() throws Exception {

        String anotherProjectId = createProject("SECURITY_OTHER");

        createEnvironment(anotherProjectId, "UAT");

        assertTargetNotApproved(mockMvc.perform(post(MAPPINGS_URL, anotherProjectId).header(CorrelationIdFilter.HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mappingRequest(APPROVED_URL))));

        assertEquals(0L, countProjectMappings(projectId));

        assertEquals(0L, countProjectMappings(anotherProjectId));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =========================================================
    // Stored target tampering
    // =========================================================

    @Test
    void storedUnapprovedTargetCannotRetrieveVaultCredentials() throws Exception {

        String mappingId = createApprovedMapping();

        replaceStoredJdbcUrl(mappingId, UNAPPROVED_URL);

        commitStoredTargetFixture(mappingId);

        assertTargetNotApproved(mockMvc.perform(post(TEST_CONNECTION_URL, projectId, mappingId).header(CorrelationIdFilter.HEADER, CORRELATION_ID)));

        assertEquals(1L, countProjectMappings(projectId));

        assertEquals(UNAPPROVED_URL, findStoredJdbcUrl(mappingId));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    @ParameterizedTest
    @ValueSource(strings = {"jdbc:postgresql://unapproved.invalid:1/security_test", "jdbc:postgresql://127.0.0.1:5432/security_test", "jdbc:postgresql://127.0.0.1:1/another_database", "jdbc:postgresql://127.0.0.1:1/security_test?sslmode=disable", "jdbc:postgresql://127.0.0.1:1/security_test?user=admin", "jdbc:postgresql://127.0.0.1:1/security_test?password=test-secret"})
    void tamperedStoredTargetCannotRetrieveVaultCredentials(String jdbcUrl) throws Exception {

        String mappingId = createApprovedMapping();

        replaceStoredJdbcUrl(mappingId, jdbcUrl);

        commitStoredTargetFixture(mappingId);

        MvcResult result = assertTargetNotApproved(mockMvc.perform(post(TEST_CONNECTION_URL, projectId, mappingId).header(CorrelationIdFilter.HEADER,
                                                                                                                          CORRELATION_ID)));

        assertFalse(result.getResponse()
                .getContentAsString()
                .contains(jdbcUrl));

        assertEquals(1L, countProjectMappings(projectId));

        assertEquals(jdbcUrl, findStoredJdbcUrl(mappingId));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =========================================================
    // Sensitive information protection
    // =========================================================

    @Test
    void rejectionResponseDoesNotExposeSensitiveConnectionInformation() throws Exception {

        String sensitiveUrl = "jdbc:postgresql://private-db.invalid:5432/security_test" + "?user=admin&password=test-secret";

        MvcResult result = assertTargetNotApproved(mockMvc.perform(post(MAPPINGS_URL, projectId).header(CorrelationIdFilter.HEADER, CORRELATION_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mappingRequest(sensitiveUrl))));

        String responseBody = result.getResponse()
                .getContentAsString();

        var response = objectMapper.readTree(responseBody);
        var error = response.path("error");

        assertEquals(ERROR_CODE,
                     error.path("code")
                             .asString());

        assertEquals(ERROR_MESSAGE,
                     error.path("message")
                             .asString());

        assertFalse(error.has("reason"), "Response exposes internal rejection reason");

        assertEquals(0,
                     error.path("details")
                             .size(),
                     "Response exposes unexpected error details");

        assertFalse(responseBody.contains(sensitiveUrl), "Response exposes requested JDBC URL");

        assertFalse(responseBody.contains("private-db.invalid"), "Response exposes database hostname");

        assertFalse(responseBody.contains("test-secret"), "Response exposes database password");

        assertFalse(responseBody.contains("user=admin"), "Response exposes database username");

        assertFalse(responseBody.contains(APPROVED_URL), "Response exposes approved JDBC URL");

        assertFalse(responseBody.contains("JDBC_URL_MISMATCH"), "Response exposes internal JDBC URL rejection reason");

        assertFalse(responseBody.contains("ENGINE_MISMATCH"), "Response exposes internal engine rejection reason");

        assertFalse(responseBody.contains("UNSPECIFIED"), "Response exposes unspecified rejection reason");

        assertFalse(responseBody.contains("OperationalDataSourceNotAllowedException"), "Response exposes internal exception class");

        assertEquals(0L, countProjectMappings(projectId));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    // =========================================================
    // Test fixtures
    // =========================================================

    /**
     * Persist the tampered fixture before invoking the non-transactional API. The other tests
     * retain their normal automatic rollback behavior.
     */
    private void commitStoredTargetFixture(String mappingId) {

        committedDataSourceId = jdbcTemplate.queryForObject("""
                                                            SELECT data_source_id
                                                            FROM db_project_env_datasource
                                                            WHERE id = ?
                                                            """, String.class, mappingId);

        assertNotNull(committedDataSourceId);

        TestTransaction.flagForCommit();
        TestTransaction.end();

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    }

    @AfterEach
    void cleanCommittedFixture() {

        if (committedDataSourceId == null) {
            return;
        }

        // Delete only this test's committed fixture, in foreign-key order.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbcTemplate.update("""
                                DELETE FROM db_project_env_datasource
                                WHERE project_environment_id IN (
                                    SELECT id FROM db_project_environment WHERE project_id = ?
                                )
                                """, projectId);

            jdbcTemplate.update("DELETE FROM db_project_environment WHERE project_id = ?", projectId);
            jdbcTemplate.update("DELETE FROM db_project_member WHERE project_id = ?", projectId);
            jdbcTemplate.update("DELETE FROM db_project WHERE id = ?", projectId);
            jdbcTemplate.update("DELETE FROM db_data_source WHERE id = ?", committedDataSourceId);
        });
    }

    private String createProject(String projectCode) throws Exception {

        MvcResult result = mockMvc.perform(post(PROJECTS_URL).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "projectCode": "%s",
                             "projectName": "Security Test",
                             "ownerName": "Security Team"
                         }
                         """.formatted(projectCode)))
                .andExpect(status().isCreated())
                .andReturn();

        String id = objectMapper.readTree(result.getResponse()
                .getContentAsString())
                .path("data")
                .path("projectId")
                .asString();

        assertNotNull(id);
        assertFalse(id.isBlank());

        return id;
    }

    private void createEnvironment(String targetProjectId,
                                   String environment) throws Exception {

        mockMvc.perform(post(ENVIRONMENTS_URL, targetProjectId).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "environment": "%s"
                         }
                         """.formatted(environment)))
                .andExpect(status().isCreated());
    }

    private void createDataSource() throws Exception {

        mockMvc.perform(post(DATA_SOURCES_URL).contentType(MediaType.APPLICATION_JSON)
                .content("""
                         {
                             "dataSourceCode": "SECURITY_CORE_DB",
                             "dataSourceName": "Security Test DB",
                             "engine": "POSTGRESQL"
                         }
                         """))
                .andExpect(status().isCreated());
    }

    private String createApprovedMapping() throws Exception {

        MvcResult result = mockMvc.perform(post(MAPPINGS_URL, projectId).contentType(MediaType.APPLICATION_JSON)
                .content(mappingRequest(APPROVED_URL)))
                .andExpect(status().isCreated())
                .andReturn();

        String mappingId = objectMapper.readTree(result.getResponse()
                .getContentAsString())
                .path("data")
                .path("projectDataSourceId")
                .asString();

        assertNotNull(mappingId);
        assertFalse(mappingId.isBlank());

        assertEquals(1L, countProjectMappings(projectId));

        return mappingId;
    }

    private void replaceStoredJdbcUrl(String mappingId,
                                      String jdbcUrl) {

        int updated = jdbcTemplate.update("""
                                          UPDATE db_project_env_datasource
                                          SET jdbc_url = ?
                                          WHERE id = ?
                                          """, jdbcUrl, mappingId);

        assertEquals(1, updated);
    }

    private String findStoredJdbcUrl(String mappingId) {

        return jdbcTemplate.queryForObject("""
                                           SELECT jdbc_url
                                           FROM db_project_env_datasource
                                           WHERE id = ?
                                           """, String.class, mappingId);
    }

    private long countProjectMappings(String targetProjectId) {

        Long count = jdbcTemplate.queryForObject("""
                                                 SELECT COUNT(*)
                                                 FROM db_project_env_datasource ds
                                                 JOIN db_project_environment env
                                                   ON env.id = ds.project_environment_id
                                                 WHERE env.project_id = ?
                                                 """, Long.class, targetProjectId);

        assertNotNull(count);

        return count;
    }

    // =========================================================
    // Request builders
    // =========================================================

    private static String mappingRequest(String jdbcUrl) {

        return mappingRequest("UAT", jdbcUrl);
    }

    private static String mappingRequest(String environment,
                                         String jdbcUrl) {

        return """
               {
                   "environment": "%s",
                   "dataSourceCode": "SECURITY_CORE_DB",
                   "schemaName": "public",
                   "jdbcUrl": "%s",
                   "enabled": true
               }
               """.formatted(environment, jdbcUrl);
    }

    // =========================================================
    // Common security assertions
    // =========================================================

    private static MvcResult assertTargetNotApproved(ResultActions result) throws Exception {

        return result.andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED.name()))
                .andExpect(jsonPath("$.error.message").value(ERROR_MESSAGE))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION_ID))
                .andExpect(header().string(CorrelationIdFilter.HEADER, CORRELATION_ID))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.error.reason").doesNotExist())
                .andReturn();
    }
}
