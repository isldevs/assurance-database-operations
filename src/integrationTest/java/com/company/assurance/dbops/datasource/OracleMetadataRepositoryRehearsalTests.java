package com.company.assurance.dbops.datasource;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.company.assurance.dbops.datasource.api.entity.DataSource;
import com.company.assurance.dbops.datasource.api.repository.DataSourceRepository;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.datasource.operational.OperationalDataSource;
import com.company.assurance.dbops.datasource.operational.OperationalDataSourceRepository;
import com.company.assurance.dbops.environment.Environment;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.entity.Project;
import com.company.assurance.dbops.project.entity.ProjectDataSourceMapping;
import com.company.assurance.dbops.project.entity.ProjectEnvironmentMapping;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.entity.PromotionMode;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.zaxxer.hikari.HikariDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@EnabledIfEnvironmentVariable(named = "DBOPS_METADATA_REHEARSAL", matches = "true")
public class OracleMetadataRepositoryRehearsalTests {

    private static final String ACTOR = "RUNTIME_REHEARSAL";

    private static final String RUNTIME_USER = "DBOPS_APP_RH";

    private static final String METADATA_SCHEMA = "DBOPS_META_RH";

    private static final String PDB_NAME = "FREEPDB1";

    private static final Instant NOW = Instant.parse("2026-12-01T08:00:00.123456Z");

    @Test
    void shouldExecuteMetadataRepositoriesAgainstOracle() {

        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(MetadataConfiguration.class).profiles("dev")
                .web(WebApplicationType.NONE)
                .run()) {

            assertFalse(context.getEnvironment()
                    .getRequiredProperty("spring.flyway.enabled", Boolean.class));

            HikariDataSource pool = context.getBean(HikariDataSource.class);

            JdbcClient jdbcClient = JdbcClient.create(pool);

            verifyIdentity(jdbcClient);

            ProjectRepository projects = new ProjectRepository(jdbcClient);

            ProjectMemberRepository members = new ProjectMemberRepository(jdbcClient);

            DataSourceRepository dataSources = new DataSourceRepository(jdbcClient);

            OperationalDataSourceRepository operationalDataSources = new OperationalDataSourceRepository(jdbcClient);

            TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(pool));

            String projectId = newId();
            String memberId = newId();
            String environmentId = newId();
            String dataSourceId = newId();
            String mappingId = newId();

            String disabledDataSourceId = newId();
            String disabledMappingId = newId();

            String projectCode = newCode("RH_PROJECT_");
            String dataSourceCode = newCode("RH_SOURCE_");
            String disabledDataSourceCode = newCode("RH_DISABLED_");
            String userId = newCode("RH_USER_");

            Project project = new Project(projectId,
                                          projectCode,
                                          "Oracle repository rehearsal",
                                          ACTOR,
                                          ProjectStatus.ACTIVE,
                                          PromotionMode.SEQUENTIAL,
                                          ACTOR,
                                          NOW,
                                          NOW);

            ProjectMember member = new ProjectMember(memberId,
                                                     projectId,
                                                     userId,
                                                     ProjectRole.PROJECT_ADMIN,
                                                     true,
                                                     ACTOR,
                                                     NOW);

            ProjectEnvironmentMapping environment = new ProjectEnvironmentMapping(environmentId,
                                                                                  projectId,
                                                                                  Environment.UAT,
                                                                                  true,
                                                                                  NOW);

            DataSource definition = new DataSource(dataSourceId,
                                                   dataSourceCode,
                                                   "Oracle rehearsal datasource",
                                                   DatabaseEngine.ORACLE,
                                                   null,
                                                   true,
                                                   ACTOR,
                                                   NOW,
                                                   NOW);

            DataSource disabledMappingDefinition = new DataSource(disabledDataSourceId,
                                                                  disabledDataSourceCode,
                                                                  "Oracle disabled mapping rehearsal",
                                                                  DatabaseEngine.ORACLE,
                                                                  null,
                                                                  true,
                                                                  ACTOR,
                                                                  NOW,
                                                                  NOW);

            ProjectDataSourceMapping mapping = new ProjectDataSourceMapping(mappingId,
                                                                            projectId,
                                                                            environmentId,
                                                                            Environment.UAT,
                                                                            dataSourceId,
                                                                            dataSourceCode,
                                                                            DatabaseEngine.ORACLE,
                                                                            "TEST_SCHEMA",
                                                                            "jdbc:oracle:thin:@//invalid.example:1521/test",
                                                                            "rehearsal/runtime-test",
                                                                            true,
                                                                            NOW,
                                                                            NOW);

            ProjectDataSourceMapping disabledMapping = new ProjectDataSourceMapping(disabledMappingId,
                                                                                    projectId,
                                                                                    environmentId,
                                                                                    Environment.UAT,
                                                                                    disabledDataSourceId,
                                                                                    disabledDataSourceCode,
                                                                                    DatabaseEngine.ORACLE,
                                                                                    "TEST_SCHEMA",
                                                                                    "jdbc:oracle:thin:@//invalid.example:1521/test",
                                                                                    "rehearsal/disabled-runtime-test",
                                                                                    false,
                                                                                    NOW,
                                                                                    NOW);

            transaction.executeWithoutResult(status -> {

                // Never commit repository rehearsal records.
                status.setRollbackOnly();

                verifyIdentity(jdbcClient);

                // =================================================
                // 1. Project Repository
                // =================================================

                projects.insert(project);

                assertEquals(project,
                             projects.findById(projectId)
                                     .orElseThrow());

                assertEquals(project,
                             projects.findByCode(projectCode)
                                     .orElseThrow());

                System.out.println("Oracle project repository: PASS");

                // =================================================
                // 2. Project Membership Repository
                // =================================================

                members.insert(member);

                assertEquals(member,
                             members.findByProjectIdAndUserId(projectId, userId)
                                     .orElseThrow());

                assertEquals(List.of(member), members.findByProjectId(projectId));

                assertEquals(1L, members.countActiveAdministrators(projectId));

                System.out.println("Oracle project membership repository: PASS");

                // =================================================
                // 3. Project Authorization Query
                // =================================================

                assertEquals(List.of(project), projects.findAccessibleByUserId(userId));

                assertTrue(projects.findAccessibleByUserId(newCode("UNKNOWN_USER_"))
                        .isEmpty());

                System.out.println("Oracle project authorization query: PASS");

                // =================================================
                // 4. Pessimistic Row Locking
                // =================================================

                members.lockProject(projectId);

                System.out.println("Oracle pessimistic row locking: PASS");

                // =================================================
                // 5. Operational Environment Eligibility
                // =================================================

                assertTrue(projects.isOperationalEnvironmentAllowed(Environment.UAT));

                System.out.println("Oracle operational environment eligibility: PASS");

                // =================================================
                // 6. Project Environment Mapping
                // =================================================

                projects.insertEnvironment(environment);

                assertEquals(environment,
                             projects.findEnvironment(projectId, Environment.UAT)
                                     .orElseThrow());

                assertEquals(List.of(environment), projects.findEnvironments(projectId));

                System.out.println("Oracle project environment mapping: PASS");

                // =================================================
                // 7. Central Datasource Definition
                // =================================================

                dataSources.insert(definition);

                assertEquals(definition,
                             dataSources.findById(dataSourceId)
                                     .orElseThrow());

                assertEquals(definition,
                             dataSources.findByCode(dataSourceCode)
                                     .orElseThrow());

                System.out.println("Oracle central datasource repository: PASS");

                // =================================================
                // 8. Project Datasource Mapping
                // =================================================

                projects.insertDataSource(mapping);

                assertEquals(mapping,
                             projects.findDataSource(projectId, mappingId)
                                     .orElseThrow());

                assertEquals(List.of(mapping), projects.findDataSources(projectId));

                System.out.println("Oracle project datasource mapping: PASS");

                // =================================================
                // 9. Operational Datasource Projection
                // =================================================

                OperationalDataSource expected = new OperationalDataSource(projectId,
                                                                           projectCode,
                                                                           ProjectStatus.ACTIVE,
                                                                           environmentId,
                                                                           Environment.UAT,
                                                                           true,
                                                                           false,
                                                                           true,
                                                                           mappingId,
                                                                           true,
                                                                           dataSourceId,
                                                                           dataSourceCode,
                                                                           true,
                                                                           DatabaseEngine.ORACLE,
                                                                           mapping.schemaName(),
                                                                           mapping.jdbcUrl(),
                                                                           mapping.secretRef());

                OperationalDataSource actual = operationalDataSources.findByProjectAndMapping(projectId, mappingId)
                        .orElseThrow();

                assertEquals(expected, actual);

                assertEquals(new DataSourceKey(projectCode,
                                               Environment.UAT,
                                               dataSourceCode), actual.key());

                System.out.println("Oracle operational datasource projection: PASS");

                // =================================================
                // 10. Operational Datasource Project Isolation
                // =================================================

                assertTrue(operationalDataSources.findByProjectAndMapping(newId(), mappingId)
                        .isEmpty());

                assertTrue(operationalDataSources.findByProjectAndMapping(projectId, newId())
                        .isEmpty());

                System.out.println("Oracle operational datasource project isolation: PASS");

                // =================================================
                // 11. Membership Role Update
                // =================================================

                assertTrue(members.updateRole(projectId, memberId, ProjectRole.VIEWER));

                assertEquals(ProjectRole.VIEWER,
                             members.findByProjectIdAndMemberId(projectId, memberId)
                                     .orElseThrow()
                                     .role());

                assertEquals(0L, members.countActiveAdministrators(projectId));

                System.out.println("Oracle membership role update: PASS");

                // =================================================
                // 12. Boolean Parameter Binding
                // =================================================

                assertTrue(members.updateEnabled(projectId, memberId, false));

                assertFalse(members.findByProjectIdAndMemberId(projectId, memberId)
                        .orElseThrow()
                        .enabled());

                assertTrue(projects.findAccessibleByUserId(userId)
                        .isEmpty());

                System.out.println("Oracle Boolean parameter binding: PASS");

                // =================================================
                // 13. Timestamp Update
                // =================================================

                Instant updatedAt = NOW.plusSeconds(60);

                projects.touchProject(projectId, updatedAt);

                assertEquals(updatedAt,
                             projects.findById(projectId)
                                     .orElseThrow()
                                     .updatedAt());

                System.out.println("Oracle timestamp persistence: PASS");

                // =================================================
                // 14. Disabled Operational Datasource Mapping
                // =================================================
                //
                // Use the existing INSERT operations.
                // Do not require UPDATE privileges on the mapping
                // table merely for repository rehearsal.
                //

                dataSources.insert(disabledMappingDefinition);

                projects.insertDataSource(disabledMapping);

                assertEquals(disabledMappingDefinition,
                             dataSources.findById(disabledDataSourceId)
                                     .orElseThrow());

                assertEquals(disabledMapping,
                             projects.findDataSource(projectId, disabledMappingId)
                                     .orElseThrow());

                OperationalDataSource expectedDisabledTarget = new OperationalDataSource(projectId,
                                                                                         projectCode,
                                                                                         ProjectStatus.ACTIVE,
                                                                                         environmentId,
                                                                                         Environment.UAT,
                                                                                         true,
                                                                                         false,
                                                                                         true,
                                                                                         disabledMappingId,
                                                                                         false,
                                                                                         disabledDataSourceId,
                                                                                         disabledDataSourceCode,
                                                                                         true,
                                                                                         DatabaseEngine.ORACLE,
                                                                                         disabledMapping.schemaName(),
                                                                                         disabledMapping.jdbcUrl(),
                                                                                         disabledMapping.secretRef());

                OperationalDataSource actualDisabledTarget = operationalDataSources.findByProjectAndMapping(projectId, disabledMappingId)
                        .orElseThrow();

                assertEquals(expectedDisabledTarget, actualDisabledTarget);

                assertFalse(actualDisabledTarget.projectDataSourceEnabled());

                assertTrue(actualDisabledTarget.dataSourceEnabled());

                assertTrue(actualDisabledTarget.environmentEnabled());

                assertTrue(actualDisabledTarget.projectEnvironmentEnabled());

                assertFalse(actualDisabledTarget.productionEnvironment());

                // The original enabled mapping must remain unchanged.

                assertEquals(expected,
                             operationalDataSources.findByProjectAndMapping(projectId, mappingId)
                                     .orElseThrow());

                assertEquals(2,
                             projects.findDataSources(projectId)
                                     .size());

                System.out.println("Oracle disabled operational mapping projection: PASS");
            });

            // =====================================================
            // 15. Transaction Rollback Verification
            // =====================================================

            assertTrue(projects.findById(projectId)
                    .isEmpty());

            assertTrue(projects.findByCode(projectCode)
                    .isEmpty());

            assertTrue(members.findByProjectId(projectId)
                    .isEmpty());

            assertTrue(projects.findEnvironments(projectId)
                    .isEmpty());

            assertTrue(projects.findDataSources(projectId)
                    .isEmpty());

            assertTrue(dataSources.findById(dataSourceId)
                    .isEmpty());

            assertTrue(dataSources.findByCode(dataSourceCode)
                    .isEmpty());

            assertTrue(dataSources.findById(disabledDataSourceId)
                    .isEmpty());

            assertTrue(dataSources.findByCode(disabledDataSourceCode)
                    .isEmpty());

            assertTrue(operationalDataSources.findByProjectAndMapping(projectId, mappingId)
                    .isEmpty());

            assertTrue(operationalDataSources.findByProjectAndMapping(projectId, disabledMappingId)
                    .isEmpty());

            System.out.println("Oracle repository transaction rollback: PASS");

            System.out.println("Oracle metadata repository rehearsal: PASS");
        }
    }

    // =============================================================
    // Oracle Runtime Identity Verification
    // =============================================================

    private static void verifyIdentity(JdbcClient jdbcClient) {

        String sessionUser = jdbcClient.sql("""
                                            SELECT SYS_CONTEXT(
                                                'USERENV',
                                                'SESSION_USER'
                                            )
                                            FROM dual
                                            """)
                .query(String.class)
                .single();

        String currentSchema = jdbcClient.sql("""
                                              SELECT SYS_CONTEXT(
                                                  'USERENV',
                                                  'CURRENT_SCHEMA'
                                              )
                                              FROM dual
                                              """)
                .query(String.class)
                .single();

        String pdbName = jdbcClient.sql("""
                                        SELECT SYS_CONTEXT(
                                            'USERENV',
                                            'CON_NAME'
                                        )
                                        FROM dual
                                        """)
                .query(String.class)
                .single();

        assertEquals(RUNTIME_USER, sessionUser);

        assertEquals(METADATA_SCHEMA, currentSchema);

        assertEquals(PDB_NAME, pdbName);
    }

    // =============================================================
    // Unique Rehearsal Fixture Identifiers
    // =============================================================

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

    // =============================================================
    // Isolated Metadata Configuration
    // =============================================================

    @Configuration(proxyBeanMethods = false)
    @Import(DataSourceAutoConfiguration.class)
    static class MetadataConfiguration {
    }
}
