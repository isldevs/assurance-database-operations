package com.company.assurance.dbops.datasource.operational;

import java.util.Locale;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.environment.Environment;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.repository.ProjectRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class OperationalDataSourceRepositoryTests {

    private static final String USER_ID = "repository-test-user";

    @Autowired
    private OperationalDataSourceRepository repository;

    @Autowired
    private ProjectRepository projectRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private DataSource metadataDataSource;

    @BeforeEach
    void verifyIsolatedDatabase() throws Exception {

        try (var connection = metadataDataSource.getConnection()) {

            assertTrue(connection.getMetaData()
                    .getURL()
                    .startsWith("jdbc:h2:mem:"), "Repository tests require isolated in-memory H2");
        }
    }

    // =========================================================
    // Operational Metadata Mapping
    // =========================================================

    @ParameterizedTest
    @EnumSource(DatabaseEngine.class)
    void mapsCompleteOperationalDataSource(DatabaseEngine engine) {

        TargetFixture fixture = insertFixture(engine);

        OperationalDataSource target = findTarget(fixture);

        assertEquals(fixture.projectId(), target.projectId());

        assertEquals(fixture.projectCode(), target.projectCode());

        assertEquals(ProjectStatus.ACTIVE, target.projectStatus());

        assertEquals(fixture.projectEnvironmentId(), target.projectEnvironmentId());

        assertEquals(Environment.UAT, target.environment());

        assertTrue(target.environmentEnabled());

        assertFalse(target.productionEnvironment());

        assertTrue(target.projectEnvironmentEnabled());

        assertEquals(fixture.mappingId(), target.projectDataSourceId());

        assertTrue(target.projectDataSourceEnabled());

        assertEquals(fixture.dataSourceId(), target.dataSourceId());

        assertEquals(fixture.dataSourceCode(), target.dataSourceCode());

        assertTrue(target.dataSourceEnabled());

        assertEquals(engine, target.engine());

        assertEquals(fixture.schemaName(), target.schemaName());

        assertEquals(fixture.jdbcUrl(), target.jdbcUrl());

        assertEquals(fixture.secretRef(), target.secretRef());

        assertEquals(new DataSourceKey(fixture.projectCode(),
                                       Environment.UAT,
                                       fixture.dataSourceCode()), target.key());
    }

    // =========================================================
    // Project Isolation
    // =========================================================

    @Test
    void returnsEmptyWhenMappingBelongsToAnotherProject() {

        TargetFixture first = insertFixture(DatabaseEngine.POSTGRESQL);

        TargetFixture second = insertFixture(DatabaseEngine.ORACLE);

        assertTrue(repository.findByProjectAndMapping(first.projectId(), second.mappingId())
                .isEmpty());

        assertTrue(repository.findByProjectAndMapping(second.projectId(), first.mappingId())
                .isEmpty());
    }

    @Test
    void returnsEmptyWhenProjectDoesNotExist() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertTrue(repository.findByProjectAndMapping(newId(), fixture.mappingId())
                .isEmpty());
    }

    @Test
    void returnsEmptyWhenMappingDoesNotExist() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertTrue(repository.findByProjectAndMapping(fixture.projectId(), newId())
                .isEmpty());
    }

    @Test
    void resolvesOnlyRequestedMapping() {

        TargetFixture first = insertFixture(DatabaseEngine.POSTGRESQL);

        TargetFixture second = insertFixture(DatabaseEngine.POSTGRESQL);

        assertEquals(first.mappingId(), findTarget(first).projectDataSourceId());

        assertEquals(second.mappingId(), findTarget(second).projectDataSourceId());
    }

    // =========================================================
    // Operational State Mapping
    // =========================================================

    @Test
    void mapsInactiveProjectStatus() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertEquals(1,
                     jdbcClient.sql("""
                                    UPDATE db_project
                                    SET status = 'INACTIVE'
                                    WHERE id = :id
                                    """)
                             .param("id", fixture.projectId())
                             .update());

        assertEquals(ProjectStatus.INACTIVE, findTarget(fixture).projectStatus());
    }

    @Test
    void mapsDisabledEnvironment() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertEquals(1,
                     jdbcClient.sql("""
                                    UPDATE db_environment
                                    SET enabled = FALSE
                                    WHERE code = :code
                                    """)
                             .param("code", Environment.UAT.name())
                             .update());

        assertFalse(findTarget(fixture).environmentEnabled());

        assertFalse(projectRepository.isOperationalEnvironmentAllowed(Environment.UAT));
    }

    @Test
    void mapsProductionEnvironmentFlag() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertEquals(1,
                     jdbcClient.sql("""
                                    UPDATE db_environment
                                    SET is_production = TRUE
                                    WHERE code = :code
                                    """)
                             .param("code", Environment.UAT.name())
                             .update());

        assertTrue(findTarget(fixture).productionEnvironment());

        assertFalse(projectRepository.isOperationalEnvironmentAllowed(Environment.UAT));
    }

    @Test
    void mapsDisabledProjectEnvironment() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertEquals(1,
                     jdbcClient.sql("""
                                    UPDATE db_project_environment
                                    SET enabled = FALSE
                                    WHERE id = :id
                                    """)
                             .param("id", fixture.projectEnvironmentId())
                             .update());

        assertFalse(findTarget(fixture).projectEnvironmentEnabled());
    }

    @Test
    void mapsDisabledDataSourceCatalogEntry() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertEquals(1,
                     jdbcClient.sql("""
                                    UPDATE db_data_source
                                    SET enabled = FALSE
                                    WHERE id = :id
                                    """)
                             .param("id", fixture.dataSourceId())
                             .update());

        OperationalDataSource target = findTarget(fixture);

        assertFalse(target.dataSourceEnabled());

        assertTrue(target.projectDataSourceEnabled());
    }

    @Test
    void mapsDisabledProjectDataSourceMapping() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertEquals(1,
                     jdbcClient.sql("""
                                    UPDATE db_project_env_datasource
                                    SET enabled = FALSE
                                    WHERE id = :id
                                    """)
                             .param("id", fixture.mappingId())
                             .update());

        OperationalDataSource target = findTarget(fixture);

        assertFalse(target.projectDataSourceEnabled());

        assertTrue(target.dataSourceEnabled());
    }

    @Test
    void mapsNullSchemaName() {

        TargetFixture fixture = insertFixture(DatabaseEngine.POSTGRESQL);

        assertEquals(1,
                     jdbcClient.sql("""
                                    UPDATE db_project_env_datasource
                                    SET schema_name = NULL
                                    WHERE id = :id
                                    """)
                             .param("id", fixture.mappingId())
                             .update());

        assertNull(findTarget(fixture).schemaName());
    }

    // =========================================================
    // Operational Environment Qualification
    // =========================================================

    @ParameterizedTest
    @EnumSource(value = Environment.class, names = {"UAT", "STAGE", "STAGE2", "STAGE3"})
    void recognizesEnabledNonProductionEnvironment(Environment environment) {

        assertTrue(projectRepository.isOperationalEnvironmentAllowed(environment));
    }

    // =========================================================
    // Test Fixtures
    // =========================================================

    private OperationalDataSource findTarget(TargetFixture fixture) {

        return repository.findByProjectAndMapping(fixture.projectId(), fixture.mappingId())
                .orElseThrow();
    }

    private TargetFixture insertFixture(DatabaseEngine engine) {

        String projectId = newId();

        String projectCode = newCode("REPO_PROJECT_");

        String projectEnvironmentId = newId();

        String dataSourceId = newId();

        String dataSourceCode = newCode("REPO_SOURCE_");

        String mappingId = newId();

        String schemaName = switch (engine) {
            case ORACLE -> "DBOPS_TEST";
            case POSTGRESQL -> "public";
        };

        String jdbcUrl = switch (engine) {
            case ORACLE -> "jdbc:oracle:thin:@//127.0.0.1:1523/FREEPDB1";
            case POSTGRESQL -> "jdbc:postgresql://127.0.0.1:5433/core";
        };

        String secretRef = "projects/%s/environments/UAT/data-sources/%s".formatted(projectCode, dataSourceCode);

        insertProject(projectId, projectCode);

        insertProjectEnvironment(projectEnvironmentId, projectId);

        insertDataSource(dataSourceId, dataSourceCode, engine);

        insertMapping(mappingId, projectEnvironmentId, dataSourceId, schemaName, jdbcUrl, secretRef);

        return new TargetFixture(projectId,
                                 projectCode,
                                 projectEnvironmentId,
                                 dataSourceId,
                                 dataSourceCode,
                                 mappingId,
                                 schemaName,
                                 jdbcUrl,
                                 secretRef);
    }

    private void insertProject(String id,
                               String code) {

        assertEquals(1,
                     jdbcClient.sql("""
                                    INSERT INTO db_project (
                                        id,
                                        project_code,
                                        project_name,
                                        owner_name,
                                        status,
                                        promotion_mode,
                                        created_by
                                    )
                                    VALUES (
                                        :id,
                                        :code,
                                        :name,
                                        :owner,
                                        'ACTIVE',
                                        'SEQUENTIAL',
                                        :createdBy
                                    )
                                    """)
                             .param("id", id)
                             .param("code", code)
                             .param("name", "Repository Test Project")
                             .param("owner", "Test Team")
                             .param("createdBy", USER_ID)
                             .update());
    }

    private void insertProjectEnvironment(String id,
                                          String projectId) {

        assertEquals(1,
                     jdbcClient.sql("""
                                    INSERT INTO db_project_environment (
                                        id,
                                        project_id,
                                        environment_code,
                                        enabled
                                    )
                                    VALUES (
                                        :id,
                                        :projectId,
                                        'UAT',
                                        TRUE
                                    )
                                    """)
                             .param("id", id)
                             .param("projectId", projectId)
                             .update());
    }

    private void insertDataSource(String id,
                                  String code,
                                  DatabaseEngine engine) {

        assertEquals(1,
                     jdbcClient.sql("""
                                    INSERT INTO db_data_source (
                                        id,
                                        DATA_SOURCE,
                                        data_source_name,
                                        engine,
                                        enabled,
                                        created_by
                                    )
                                    VALUES (
                                        :id,
                                        :code,
                                        :name,
                                        :engine,
                                        TRUE,
                                        :createdBy
                                    )
                                    """)
                             .param("id", id)
                             .param("code", code)
                             .param("name", "Repository Test Datasource")
                             .param("engine", engine.name())
                             .param("createdBy", USER_ID)
                             .update());
    }

    private void insertMapping(String id,
                               String projectEnvironmentId,
                               String dataSourceId,
                               String schemaName,
                               String jdbcUrl,
                               String secretRef) {

        assertEquals(1,
                     jdbcClient.sql("""
                                    INSERT INTO db_project_env_datasource (
                                        id,
                                        project_environment_id,
                                        data_source_id,
                                        schema_name,
                                        jdbc_url,
                                        secret_ref,
                                        enabled
                                    )
                                    VALUES (
                                        :id,
                                        :projectEnvironmentId,
                                        :dataSourceId,
                                        :schemaName,
                                        :jdbcUrl,
                                        :secretRef,
                                        TRUE
                                    )
                                    """)
                             .param("id", id)
                             .param("projectEnvironmentId", projectEnvironmentId)
                             .param("dataSourceId", dataSourceId)
                             .param("schemaName", schemaName)
                             .param("jdbcUrl", jdbcUrl)
                             .param("secretRef", secretRef)
                             .update());
    }

    private static String newId() {

        return UUID.randomUUID()
                .toString();
    }

    private static String newCode(String prefix) {

        return prefix + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(Locale.ROOT);
    }

    private record TargetFixture(String projectId,
                                 String projectCode,
                                 String projectEnvironmentId,
                                 String dataSourceId,
                                 String dataSourceCode,
                                 String mappingId,
                                 String schemaName,
                                 String jdbcUrl,
                                 String secretRef) {
    }
}
