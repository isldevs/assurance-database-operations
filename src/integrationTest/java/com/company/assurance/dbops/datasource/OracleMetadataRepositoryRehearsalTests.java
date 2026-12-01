package com.company.assurance.dbops.datasource;

import java.time.Instant;
import java.util.List;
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

            TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(pool));

            String projectId = newId();
            String memberId = newId();
            String environmentId = newId();
            String dataSourceId = newId();
            String mappingId = newId();

            String projectCode = newCode("RH_PROJECT_");
            String dataSourceCode = newCode("RH_SOURCE_");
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

            transaction.executeWithoutResult(status -> {

                // Never commit rehearsal records.
                status.setRollbackOnly();

                verifyIdentity(jdbcClient);

                // 1. Project repository
                projects.insert(project);

                assertEquals(project,
                             projects.findById(projectId)
                                     .orElseThrow());

                assertEquals(project,
                             projects.findByCode(projectCode)
                                     .orElseThrow());

                // 2. Project membership repository
                members.insert(member);

                assertEquals(member,
                             members.findByProjectIdAndUserId(projectId, userId)
                                     .orElseThrow());

                assertEquals(List.of(member), members.findByProjectId(projectId));

                assertEquals(1L, members.countActiveAdministrators(projectId));

                // 3. Project authorization query
                assertEquals(List.of(project), projects.findAccessibleByUserId(userId));

                // 4. Pessimistic row locking
                members.lockProject(projectId);

                // 5. Environment mapping
                projects.insertEnvironment(environment);

                assertEquals(environment,
                             projects.findEnvironment(projectId, Environment.UAT)
                                     .orElseThrow());

                assertEquals(List.of(environment), projects.findEnvironments(projectId));

                // 6. Central datasource definition
                dataSources.insert(definition);

                assertEquals(definition,
                             dataSources.findById(dataSourceId)
                                     .orElseThrow());

                assertEquals(definition,
                             dataSources.findByCode(dataSourceCode)
                                     .orElseThrow());

                // 7. Project datasource mapping
                projects.insertDataSource(mapping);

                assertEquals(mapping,
                             projects.findDataSource(projectId, mappingId)
                                     .orElseThrow());

                assertEquals(List.of(mapping), projects.findDataSources(projectId));

                // 8. Membership role update
                assertTrue(members.updateRole(projectId, memberId, ProjectRole.VIEWER));

                assertEquals(ProjectRole.VIEWER,
                             members.findByProjectIdAndMemberId(projectId, memberId)
                                     .orElseThrow()
                                     .role());

                assertEquals(0L, members.countActiveAdministrators(projectId));

                // 9. Boolean parameter binding
                assertTrue(members.updateEnabled(projectId, memberId, false));

                assertFalse(members.findByProjectIdAndMemberId(projectId, memberId)
                        .orElseThrow()
                        .enabled());

                assertTrue(projects.findAccessibleByUserId(userId)
                        .isEmpty());

                // 10. Timestamp update
                Instant updatedAt = NOW.plusSeconds(60);

                projects.touchProject(projectId, updatedAt);

                assertEquals(updatedAt,
                             projects.findById(projectId)
                                     .orElseThrow()
                                     .updatedAt());
            });

            // 11. Verify rollback outside the transaction.
            assertTrue(projects.findById(projectId)
                    .isEmpty());
            assertTrue(members.findByProjectId(projectId)
                    .isEmpty());
            assertTrue(projects.findEnvironments(projectId)
                    .isEmpty());
            assertTrue(projects.findDataSources(projectId)
                    .isEmpty());
            assertTrue(dataSources.findById(dataSourceId)
                    .isEmpty());

            System.out.println("Oracle metadata repository rehearsal: PASS");
        }
    }

    private static void verifyIdentity(JdbcClient jdbcClient) {

        String sessionUser = jdbcClient.sql("""
                                            SELECT SYS_CONTEXT('USERENV', 'SESSION_USER')
                                            FROM dual
                                            """)
                .query(String.class)
                .single();

        String currentSchema = jdbcClient.sql("""
                                              SELECT SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA')
                                              FROM dual
                                              """)
                .query(String.class)
                .single();

        String pdbName = jdbcClient.sql("""
                                        SELECT SYS_CONTEXT('USERENV', 'CON_NAME')
                                        FROM dual
                                        """)
                .query(String.class)
                .single();

        assertEquals("DBOPS_APP_RH", sessionUser);
        assertEquals("DBOPS_META_RH", currentSchema);
        assertEquals("FREEPDB1", pdbName);
    }

    private static String newId() {
        return UUID.randomUUID()
                .toString();
    }

    private static String newCode(String prefix) {
        return prefix + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(java.util.Locale.ROOT);
    }

    @Configuration(proxyBeanMethods = false)
    @Import(DataSourceAutoConfiguration.class)
    static class MetadataConfiguration {
    }
}
