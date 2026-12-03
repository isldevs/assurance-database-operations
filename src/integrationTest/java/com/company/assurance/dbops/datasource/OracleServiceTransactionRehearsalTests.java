package com.company.assurance.dbops.datasource;

import java.io.Serial;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.company.assurance.dbops.datasource.api.repository.DataSourceRepository;
import com.company.assurance.dbops.datasource.connection.DataSourceConnectionTester;
import com.company.assurance.dbops.datasource.operational.OperationalDataSourceResolver;
import com.company.assurance.dbops.datasource.validation.DataSourceJdbcUrlValidator;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;
import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.company.assurance.dbops.project.service.ProjectService;
import com.company.assurance.dbops.project.service.impl.ProjectServiceImpl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verifyNoInteractions;

@SpringBootTest(classes = OracleServiceTransactionRehearsalTests.RehearsalConfiguration.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "DBOPS_METADATA_REHEARSAL", matches = "true")
public class OracleServiceTransactionRehearsalTests {

    private static final String RUNTIME_USER = "DBOPS_APP_RH";

    private static final String METADATA_SCHEMA = "DBOPS_META_RH";

    private static final String PDB_NAME = "FREEPDB1";

    private static final String ACTOR = "ORACLE_TX_REHEARSAL";

    @Autowired
    private ProjectService projectService;

    @Autowired
    private ProjectRepository projectRepository;

    @MockitoSpyBean
    private ProjectMemberRepository projectMemberRepository;

    @Autowired
    private JdbcClient jdbcClient;

    @Autowired
    private DataSource dataSource;

    @MockitoBean
    private DataSourceSecretResolver secretResolver;

    @MockitoBean
    private ProjectDataSourceSecretRefFactory secretRefFactory;

    @MockitoBean
    private DataSourceConnectionTester connectionTester;

    @MockitoBean
    private OperationalDataSourcePolicyValidator policyValidator;

    @MockitoBean
    private OperationalDataSourceResolver operationalDataSourceResolver;

    @MockitoBean
    private DataSourceJdbcUrlValidator jdbcUrlValidator;

    @BeforeEach
    void setUp() throws Exception {

        assertNoTransaction();

        verifyOracleIdentity();

        assertTrue(AopUtils.isAopProxy(projectService), "ProjectService must be a Spring AOP proxy");

        authenticate();
    }

    @AfterEach
    void tearDown() {

        SecurityContextHolder.clearContext();
    }

    @Test
    void createProjectFailureAfterMembershipInsertionRollsBackBothRows() {

        String projectCode = newProjectCode();

        AtomicReference<ProjectMember> attemptedMembership = new AtomicReference<>();

        AtomicInteger completionStatus = new AtomicInteger(-1);

        assertEquals(0L, countProjects(projectCode));

        doAnswer(invocation -> {
            ProjectMember membership = invocation.getArgument(0);

            attemptedMembership.set(membership);

            // Verify the actual service transaction.
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());

            assertTrue(TransactionSynchronizationManager.isSynchronizationActive());

            assertFalse(TransactionSynchronizationManager.isCurrentTransactionReadOnly());

            assertTrue(TransactionSynchronizationManager.hasResource(dataSource));

            // Record the actual transaction completion status.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {

                @Override
                public void afterCompletion(int status) {

                    completionStatus.set(status);
                }
            });

            // The project INSERT must already have executed.
            assertEquals(1L, countProjects(projectCode));

            assertTrue(projectRepository.findById(membership.projectId())
                    .isPresent());

            // Execute the real Oracle membership INSERT.
            invocation.callRealMethod();

            // Both records must exist inside the transaction.
            assertEquals(1L, countProjects(projectCode));

            assertEquals(1L, countMemberships(membership.projectId()));

            ProjectMember inserted = projectMemberRepository.findByProjectIdAndUserId(membership.projectId(), ACTOR)
                    .orElseThrow();

            assertEquals(ProjectRole.PROJECT_ADMIN, inserted.role());

            assertEquals(ACTOR, inserted.userId());

            assertEquals(ACTOR, inserted.createdBy());

            assertTrue(inserted.enabled());

            // Force rollback after both actual INSERT operations.
            throw new InjectedTransactionFailure();
        }).when(projectMemberRepository)
                .insert(any(ProjectMember.class));

        CreateProjectRequest request = new CreateProjectRequest(projectCode,
                                                                "Oracle Service Transaction Rehearsal",
                                                                "Database Operations");

        assertThrows(InjectedTransactionFailure.class, () -> projectService.createProject(request));

        ProjectMember attempted = attemptedMembership.get();

        assertNotNull(attempted, "The actual membership operation must have executed");

        // Spring transaction completion must report rollback.
        assertEquals(TransactionSynchronization.STATUS_ROLLED_BACK, completionStatus.get());

        // Verification must occur outside the service transaction.
        assertNoTransaction();

        // Both database records must be absent.
        assertEquals(0L, countProjects(projectCode));

        assertEquals(0L, countMemberships(attempted.projectId()));

        assertTrue(projectRepository.findByCode(projectCode)
                .isEmpty());

        assertTrue(projectRepository.findById(attempted.projectId())
                .isEmpty());

        assertTrue(projectMemberRepository.findByProjectIdAndUserId(attempted.projectId(), ACTOR)
                .isEmpty());

        // Project creation must not trigger operational I/O.
        verifyNoInteractions(secretResolver, connectionTester, operationalDataSourceResolver);

        System.out.println("Oracle service transaction rollback: PASS");
    }

    private void verifyOracleIdentity() throws Exception {

        try (var connection = dataSource.getConnection()) {

            assertEquals("Oracle",
                         connection.getMetaData()
                                 .getDatabaseProductName());
        }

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

    private long countProjects(String projectCode) {

        return jdbcClient.sql("""
                              SELECT COUNT(*)
                              FROM db_project
                              WHERE project_code = :projectCode
                              """)
                .param("projectCode", projectCode)
                .query(Long.class)
                .single();
    }

    private long countMemberships(String projectId) {

        return jdbcClient.sql("""
                              SELECT COUNT(*)
                              FROM db_project_member
                              WHERE project_id = :projectId
                              """)
                .param("projectId", projectId)
                .query(Long.class)
                .single();
    }

    private void assertNoTransaction() {

        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());

        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());

        assertFalse(TransactionSynchronizationManager.hasResource(dataSource));
    }

    private static void authenticate() {

        var authentication = UsernamePasswordAuthenticationToken.authenticated(ACTOR, null, List.of(new SimpleGrantedAuthority("PROJECT_CREATE")));

        var context = SecurityContextHolder.createEmptyContext();

        context.setAuthentication(authentication);

        SecurityContextHolder.setContext(context);
    }

    private static String newProjectCode() {

        return "RH_TX_" + UUID.randomUUID()
                .toString()
                .replace("-", "")
                .toUpperCase(Locale.ROOT);
    }

    private static final class InjectedTransactionFailure extends RuntimeException {

        @Serial
        private static final long serialVersionUID = 1L;

        private InjectedTransactionFailure() {

            super("Controlled failure after Oracle membership insertion");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, JdbcTemplateAutoConfiguration.class, JdbcClientAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class, TransactionAutoConfiguration.class})
    @Import({ProjectServiceImpl.class, ProjectRepository.class, ProjectMemberRepository.class, ProjectAuthorizationService.class, DataSourceRepository.class})
    static class RehearsalConfiguration {

        @Bean
        Clock clock() {

            return Clock.systemUTC();
        }
    }
}
