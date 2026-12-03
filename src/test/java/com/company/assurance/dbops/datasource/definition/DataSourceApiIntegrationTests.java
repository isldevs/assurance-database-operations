package com.company.assurance.dbops.datasource.definition;

import java.util.Locale;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class DataSourceApiIntegrationTests {

    private static final String BASE_URL = "/api/v1/data-sources";

    private static final String USER_ID = "catalog-api-test-user";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private DataSource metadataDataSource;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws Exception {

        try (var connection = metadataDataSource.getConnection()) {

            assertTrue(connection.getMetaData()
                    .getURL()
                    .startsWith("jdbc:h2:mem:"), "API tests require isolated in-memory H2");
        }

        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    // =========================================================
    // Authentication
    // =========================================================

    @Test
    void createRejectsUnauthenticatedRequest() throws Exception {

        String code = newCode();

        String correlationId = UUID.randomUUID()
                .toString();

        try {

            mockMvc.perform(post(BASE_URL).requestAttr("correlationId", correlationId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(requestBody(code)))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
                    .andExpect(jsonPath("$.correlationId").value(correlationId));

            assertEquals(0L, countDataSources(code));

        } finally {

            cleanup(code);
        }
    }

    @Test
    void listRejectsUnauthenticatedRequest() throws Exception {

        mockMvc.perform(get(BASE_URL))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    @Test
    void getRejectsUnauthenticatedRequest() throws Exception {

        mockMvc.perform(get(BASE_URL + "/{id}",
                            UUID.randomUUID()
                                    .toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"));
    }

    // =========================================================
    // Global Authority
    // =========================================================

    @Test
    @WithMockUser(username = USER_ID, authorities = "PROJECT_CREATE")
    void createRejectsMissingCatalogAuthority() throws Exception {

        String code = newCode();

        try {

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON)
                    .content(requestBody(code)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));

            assertEquals(0L, countDataSources(code));

        } finally {

            cleanup(code);
        }
    }

    // =========================================================
    // Authorized Operations
    // =========================================================

    @Test
    @WithMockUser(username = USER_ID, authorities = "DATASOURCE_CATALOG_MANAGE")
    void createsAndListsCentralDataSource() throws Exception {

        String code = newCode();

        try {

            mockMvc.perform(post(BASE_URL).contentType(MediaType.APPLICATION_JSON)
                    .content(requestBody(code)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.dataSourceId").isNotEmpty())
                    .andExpect(jsonPath("$.data.dataSourceCode").value(code))
                    .andExpect(jsonPath("$.data.createdBy").value(USER_ID))
                    .andExpect(jsonPath("$.data.description").value("Reusable test database definition"))
                    .andExpect(jsonPath("$.data.engine").value("POSTGRESQL"))
                    .andExpect(jsonPath("$.data.enabled").value(true))
                    .andExpect(jsonPath("$.data.jdbcUrl").doesNotExist())
                    .andExpect(jsonPath("$.data.secretRef").doesNotExist())
                    .andExpect(jsonPath("$.data.password").doesNotExist());

            assertEquals(1L, countDataSources(code));

            String id = findDataSourceId(code);

            mockMvc.perform(get(BASE_URL))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data[*].dataSourceCode").value(hasItem(code)));

            mockMvc.perform(get(BASE_URL + "/{id}", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.dataSourceId").value(id))
                    .andExpect(jsonPath("$.data.dataSourceCode").value(code))
                    .andExpect(jsonPath("$.data.createdBy").value(USER_ID))
                    .andExpect(jsonPath("$.data.jdbcUrl").doesNotExist())
                    .andExpect(jsonPath("$.data.secretRef").doesNotExist())
                    .andExpect(jsonPath("$.data.password").doesNotExist());

        } finally {

            cleanup(code);
        }
    }

    @Test
    @WithMockUser(username = USER_ID)
    void listAllowsAuthenticatedUserWithoutCatalogAuthority() throws Exception {

        mockMvc.perform(get(BASE_URL))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    @WithMockUser(username = USER_ID)
    void getAllowsAuthenticatedUserWithoutCatalogAuthority() throws Exception {

        String code = newCode();

        String id = UUID.randomUUID()
                .toString();

        try {

            insertDataSource(id, code);

            mockMvc.perform(get(BASE_URL + "/{id}", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.data.dataSourceId").value(id))
                    .andExpect(jsonPath("$.data.dataSourceCode").value(code))
                    .andExpect(jsonPath("$.data.jdbcUrl").doesNotExist())
                    .andExpect(jsonPath("$.data.secretRef").doesNotExist())
                    .andExpect(jsonPath("$.data.password").doesNotExist());

        } finally {

            cleanup(code);
        }
    }

    @Test
    @WithMockUser(username = USER_ID)
    void getReturnsNotFoundForUnknownDataSource() throws Exception {

        mockMvc.perform(get(BASE_URL + "/{id}",
                            UUID.randomUUID()
                                    .toString()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").exists());
    }

    // =========================================================
    // Test Fixtures
    // =========================================================

    private void insertDataSource(String id,
                                  String code) {

        assertEquals(1,
                     jdbcClient.sql("""
                                    INSERT INTO db_data_source (
                                        id,
                                        DATA_SOURCE,
                                        data_source_name,
                                        engine,
                                        description,
                                        enabled,
                                        created_by
                                    )
                                    VALUES (
                                        :id,
                                        :code,
                                        :name,
                                        'POSTGRESQL',
                                        :description,
                                        TRUE,
                                        :createdBy
                                    )
                                    """)
                             .param("id", id)
                             .param("code", code)
                             .param("name", "Catalog API Test")
                             .param("description", "Test datasource")
                             .param("createdBy", USER_ID)
                             .update());
    }

    private long countDataSources(String code) {

        return jdbcClient.sql("""
                              SELECT COUNT(*)
                              FROM db_data_source
                              WHERE DATA_SOURCE = :code
                              """)
                .param("code", code)
                .query(Long.class)
                .single();
    }

    private String findDataSourceId(String code) {

        return jdbcClient.sql("""
                              SELECT id
                              FROM db_data_source
                              WHERE DATA_SOURCE = :code
                              """)
                .param("code", code)
                .query(String.class)
                .single();
    }

    private void cleanup(String code) {

        jdbcClient.sql("""
                       DELETE FROM db_data_source
                       WHERE DATA_SOURCE = :code
                         AND created_by = :createdBy
                       """)
                .param("code", code)
                .param("createdBy", USER_ID)
                .update();
    }

    private static String requestBody(String code) {

        return """
               {
                   "dataSourceCode": "%s",
                   "dataSourceName": "Reusable Test Database",
                   "engine": "POSTGRESQL",
                   "description": "Reusable test database definition"
               }
               """.formatted(code);
    }

    private static String newCode() {

        return "CATALOG_API_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(Locale.ROOT);
    }
}
