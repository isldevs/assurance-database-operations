package com.company.assurance.dbops.catalog;

import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import com.company.assurance.dbops.common.api.CorrelationIdFilter;

import tools.jackson.databind.ObjectMapper;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ActivityCatalogApiIntegrationTests {
    private static final String URL = "/api/v1/db/activity-catalog";
    private static final String AUTHORITY = "ACTIVITY_CATALOG_MANAGE";
    private static final String ACTOR = "catalog-test-user";
    private static final String CORRELATION = "catalog-test-correlation";
    @Autowired
    private WebApplicationContext context;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcClient jdbc;
    @Autowired
    private ObjectMapper mapper;
    @Autowired
    private CorrelationIdFilter filter;
    private MockMvc mvc;

    @BeforeEach
    void setup() throws Exception {
        try (var connection = dataSource.getConnection()) {
            assertTrue(connection.getMetaData()
                    .getURL()
                    .startsWith("jdbc:h2:mem:"));
        }
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(filter)
                .apply(springSecurity())
                .build();
    }

    @Test
    void anonymousCannotReadOrWrite() throws Exception {
        mvc.perform(get(URL))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON)
                .content(body(code(), true)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ordinaryUserCannotWriteOrReadDisabledDefinitions() throws Exception {
        String code = code();
        mvc.perform(post(URL).with(user(ACTOR))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code, true)))
                .andExpect(status().isForbidden());
        assertEquals(0L,
                     jdbc.sql("SELECT COUNT(*) FROM db_activity_type WHERE code = :code")
                             .param("code", code)
                             .query(Long.class)
                             .single());
        String parent = createMain(code, true);
        String sub = createSub(parent, "TEST_SUB", true);
        mvc.perform(put(URL + "/{id}", parent).with(user(ACTOR))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code, false)))
                .andExpect(status().isForbidden());
        mvc.perform(post(URL + "/{id}/sub-activities", parent).with(user(ACTOR))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("OTHER_SUB", true)))
                .andExpect(status().isForbidden());
        mvc.perform(put(URL + "/{id}/sub-activities/{sub}", parent, sub).with(user(ACTOR))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("TEST_SUB", false)))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user(ACTOR))
                .param("includeDisabled", "true"))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL + "/{id}/sub-activities", parent).with(user(ACTOR))
                .param("includeDisabled", "true"))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user(ACTOR)))
                .andExpect(status().isOk());
    }

    @Test
    void createsUpdatesListsAndAuditsMainAndSub() throws Exception {
        String code = code();
        String parent = extract(createMainRequest(code.toLowerCase(java.util.Locale.ROOT), true).andExpect(status().isCreated())
                .andExpect(header().string(CorrelationIdFilter.HEADER, CORRELATION))
                .andExpect(jsonPath("$.correlationId").value(CORRELATION))
                .andExpect(jsonPath("$.data.code").value(code)), "mainActivityId");
        String sub = createSub(parent, "TEST_SUB", true);
        var before = jdbc.sql("SELECT created_at FROM db_activity_type WHERE id = :id")
                .param("id", parent)
                .query((rs,
                        rowNum) -> rs.getObject(1, java.time.OffsetDateTime.class)
                                .toInstant())
                .single();
        mvc.perform(get(URL + "/{id}/sub-activities", parent).with(user(ACTOR)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].subActivityId").value(hasItem(sub)));
        mvc.perform(put(URL + "/{id}/sub-activities/{sub}", parent, sub).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("TEST_SUB", false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
        mvc.perform(get(URL + "/{id}/sub-activities", parent).with(user(ACTOR)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get(URL + "/{id}/sub-activities", parent).with(admin())
                .param("includeDisabled", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].subActivityId").value(sub));
        mvc.perform(put(URL + "/{id}", parent).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code, false)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
        mvc.perform(get(URL + "/{id}/sub-activities", parent).with(user(ACTOR)))
                .andExpect(status().isNotFound());
        mvc.perform(get(URL).with(user(ACTOR)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].mainActivityId").value(not(hasItem(parent))));
        assertEquals(before,
                     jdbc.sql("SELECT created_at FROM db_activity_type WHERE id = :id")
                             .param("id", parent)
                             .query((rs,
                                     rowNum) -> rs.getObject(1, java.time.OffsetDateTime.class)
                                             .toInstant())
                             .single());
        assertEquals(4L,
                     jdbc.sql("""
                              SELECT COUNT(*) FROM db_audit_event WHERE actor_id = :actor
                                  AND (details_redacted LIKE :main OR details_redacted LIKE :sub)
                              """)
                             .param("actor", ACTOR)
                             .param("main", "catalogId=" + parent + ";%")
                             .param("sub", "catalogId=" + sub + ";%")
                             .query(Long.class)
                             .single());
    }

    @Test
    void mainCodeIsUniqueAndImmutable() throws Exception {
        String code = code();
        String id = createMain(code, true);
        mvc.perform(put(URL + "/{id}", id).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code(), true)))
                .andExpect(status().isConflict());
        createMainRequest(code, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ACTIVITY_CATALOG_CONFLICT"));
    }

    @Test
    void subCodeIsUniqueWithinParentOnly() throws Exception {
        String first = createMain(code(), true);
        String second = createMain(code(), true);
        createSub(first, "TEST_SUB", true);
        createSub(second, "TEST_SUB", true);
        mvc.perform(post(URL + "/{id}/sub-activities", first).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("test_sub", true)))
                .andExpect(status().isConflict());
    }

    @Test
    void rejectsUnknownOrMismatchedParent() throws Exception {
        String first = createMain(code(), true);
        String second = createMain(code(), true);
        String sub = createSub(first, "TEST_SUB", true);
        mvc.perform(put(URL + "/{id}/sub-activities/{sub}", second, sub).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("TEST_SUB", false)))
                .andExpect(status().isNotFound());
        mvc.perform(put(URL + "/{id}/sub-activities/{sub}", first, sub).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("NEW_CODE", true)))
                .andExpect(status().isConflict());
        String missing = UUID.randomUUID()
                .toString();
        mvc.perform(get(URL + "/{id}/sub-activities", missing).with(admin()))
                .andExpect(status().isNotFound());
        mvc.perform(post(URL + "/{id}/sub-activities", missing).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body("TEST_SUB", true)))
                .andExpect(status().isNotFound());
        mvc.perform(put(URL + "/{id}", missing).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code(), true)))
                .andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"code\":\"INVALID CODE\",\"name\":\"Test\",\"riskClass\":\"LOW\",\"enabled\":true}", "{\"code\":\"VALID\",\"name\":\" \u0020\",\"riskClass\":\"LOW\",\"enabled\":true}", "{\"code\":\"VALID\",\"name\":\"Test\",\"riskClass\":\"UNKNOWN\",\"enabled\":true}"})
    void rejectsInvalidRequests(String body) throws Exception {
        mvc.perform(post(URL).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
                .andExpect(status().isBadRequest());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "-1", "abc"})
    void rejectsInvalidPageLimit(String limit) throws Exception {
        mvc.perform(get(URL).with(user(ACTOR))
                .param("limit", limit))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsInvalidOffsetAndSupportsBoundedPages() throws Exception {
        mvc.perform(get(URL).with(user(ACTOR))
                .param("offset", "10001"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(URL).with(user(ACTOR))
                .param("offset", "-1"))
                .andExpect(status().isBadRequest());
        createMain(code(), true);
        createMain(code(), true);
        mvc.perform(get(URL).with(user(ACTOR))
                .param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
        mvc.perform(get(URL).with(user(ACTOR))
                .param("limit", "1")
                .param("offset", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1));
    }

    private ResultActions createMainRequest(String code,
                                            boolean enabled) throws Exception {
        return mvc.perform(post(URL).with(admin())
                .header(CorrelationIdFilter.HEADER, CORRELATION)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code, enabled)));
    }

    private String createMain(String code,
                              boolean enabled) throws Exception {
        return extract(createMainRequest(code, enabled).andExpect(status().isCreated()), "mainActivityId");
    }

    private String createSub(String parent,
                             String code,
                             boolean enabled) throws Exception {
        return extract(mvc.perform(post(URL + "/{id}/sub-activities", parent).with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(code, enabled)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.mainActivityId").value(parent)), "subActivityId");
    }

    private String extract(ResultActions result,
                           String field) throws Exception {
        return mapper.readTree(result.andReturn()
                .getResponse()
                .getContentAsString())
                .path("data")
                .path(field)
                .asString();
    }

    private static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.UserRequestPostProcessor admin() {
        return user(ACTOR).authorities(new SimpleGrantedAuthority(AUTHORITY));
    }

    private static String code() {
        return "TEST_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(java.util.Locale.ROOT);
    }

    private static String body(String code,
                               boolean enabled) {
        return """
               {"code":"%s","name":"Catalog Test","description":"Synthetic fixture","riskClass":"STANDARD","enabled":%s}
               """.formatted(code, enabled);
    }
}
