package com.company.assurance.dbops.project;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import com.company.assurance.dbops.common.exception.BadRequestException;
import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.DataSourceSecretResolver;
import com.company.assurance.dbops.datasource.DatabaseCredentials;
import com.company.assurance.dbops.datasource.ProjectDataSourceSecretRefFactory;
import com.company.assurance.dbops.datasource.api.entity.DataSource;
import com.company.assurance.dbops.datasource.api.repository.DataSourceRepository;
import com.company.assurance.dbops.datasource.connection.DataSourceConnectionTester;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.datasource.operational.OperationalDataSource;
import com.company.assurance.dbops.datasource.operational.OperationalDataSourceResolver;
import com.company.assurance.dbops.datasource.validation.DataSourceJdbcUrlValidator;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourceNotAllowedException;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;
import com.company.assurance.dbops.environment.Environment;
import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.authorization.ProjectPermission;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.data.request.MapDataSourceRequest;
import com.company.assurance.dbops.project.data.request.MapEnvironmentRequest;
import com.company.assurance.dbops.project.data.response.ProjectDataSourceResponse;
import com.company.assurance.dbops.project.data.response.ProjectDetailResponse;
import com.company.assurance.dbops.project.entity.Project;
import com.company.assurance.dbops.project.entity.ProjectDataSourceMapping;
import com.company.assurance.dbops.project.entity.ProjectEnvironmentMapping;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.entity.PromotionMode;
import com.company.assurance.dbops.project.exception.ProjectAccessDeniedException;
import com.company.assurance.dbops.project.exception.ProjectDataSourceDisableException;
import com.company.assurance.dbops.project.exception.ProjectDataSourceNotFoundException;
import com.company.assurance.dbops.project.exception.ProjectEnvironmentNotMappedException;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.company.assurance.dbops.project.service.ProjectService;
import com.company.assurance.dbops.project.service.impl.ProjectServiceImpl;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class ProjectServiceTests {

    private static final Instant NOW = Instant.parse("2026-11-18T02:00:00Z");

    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final String USER_ID = "test-user";
    private static final String PROJECT_ID = "project-1";
    private static final String PROJECT_CODE = "WING_CORE";
    private static final String ENVIRONMENT_ID = "env-uat";
    private static final String DATA_SOURCE_ID = "source-1";
    private static final String DATA_SOURCE_CODE = "CORE_DB";
    private static final String MAPPING_ID = "mapping-1";

    private static final String JDBC_URL = "jdbc:postgresql://127.0.0.1:5433/core";

    private static final String SECRET_REF = "projects/WING_CORE/environments/UAT/data-sources/CORE_DB";

    private static final String DATABASE_USERNAME = "app_user";

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private DataSourceRepository dataSourceRepository;

    @Mock
    private DataSourceSecretResolver secretResolver;

    @Mock
    private ProjectDataSourceSecretRefFactory secretRefFactory;

    @Mock
    private DataSourceConnectionTester connectionTester;

    @Mock
    private OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator;

    @Mock
    private ProjectAuthorizationService authorizationService;

    @Mock
    private ProjectMemberRepository projectMemberRepository;

    @Mock
    private OperationalDataSourceResolver operationalDataSourceResolver;

    private final DataSourceJdbcUrlValidator jdbcUrlValidator = new DataSourceJdbcUrlValidator();

    private ProjectService projectService;

    @BeforeEach
    void setUp() {

        authenticate("PROJECT_CREATE");

        projectService = new ProjectServiceImpl(projectRepository,
                                                dataSourceRepository,
                                                secretResolver,
                                                secretRefFactory,
                                                connectionTester,
                                                operationalDataSourcePolicyValidator,
                                                FIXED_CLOCK,
                                                authorizationService,
                                                projectMemberRepository,
                                                operationalDataSourceResolver,
                                                jdbcUrlValidator);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // =========================================================
    // Project Creation
    // =========================================================

    @Test
    void createProjectNormalizesCode() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        var response = projectService.createProject(new CreateProjectRequest("wing_core",
                                                                             "Core Banking",
                                                                             "Core Team"));

        ArgumentCaptor<Project> projectCaptor = ArgumentCaptor.forClass(Project.class);

        verify(projectRepository).insert(projectCaptor.capture());

        Project project = projectCaptor.getValue();

        assertEquals(PROJECT_CODE, project.projectCode());
        assertEquals(USER_ID, project.createdBy());
        assertEquals(PromotionMode.SEQUENTIAL, project.promotionMode());
        assertEquals(ProjectStatus.ACTIVE, project.status());

        assertEquals(PROJECT_CODE, response.projectCode());
        assertEquals(USER_ID, response.createdBy());

        ArgumentCaptor<ProjectMember> memberCaptor = ArgumentCaptor.forClass(ProjectMember.class);

        verify(projectMemberRepository).insert(memberCaptor.capture());

        ProjectMember member = memberCaptor.getValue();

        assertEquals(project.id(), member.projectId());
        assertEquals(USER_ID, member.userId());
        assertEquals(USER_ID, member.createdBy());
        assertEquals(ProjectRole.PROJECT_ADMIN, member.role());
        assertTrue(member.enabled());
    }

    @Test
    void createProjectAcceptsIndependentPromotionMode() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        var response = projectService.createProject(new CreateProjectRequest("wing_core",
                                                                             "Core Banking",
                                                                             "Core Team",
                                                                             PromotionMode.INDEPENDENT));

        ArgumentCaptor<Project> projectCaptor = ArgumentCaptor.forClass(Project.class);

        verify(projectRepository).insert(projectCaptor.capture());

        assertEquals(PromotionMode.INDEPENDENT,
                     projectCaptor.getValue()
                             .promotionMode());

        assertEquals(PromotionMode.INDEPENDENT, response.promotionMode());

        verify(projectMemberRepository).insert(any(ProjectMember.class));
    }

    @Test
    void createProjectInsertsProjectBeforeCreatorMembership() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        projectService.createProject(new CreateProjectRequest("wing_core",
                                                              "Core Banking",
                                                              "Core Team"));

        InOrder ordered = inOrder(projectRepository, projectMemberRepository);

        ordered.verify(projectRepository)
                .insert(any(Project.class));

        ordered.verify(projectMemberRepository)
                .insert(any(ProjectMember.class));
    }

    // =========================================================
    // Project Listing and Detail
    // =========================================================

    @Test
    void listProjectsReturnsOnlyAccessibleProjects() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        when(projectRepository.findAccessibleByUserId(USER_ID)).thenReturn(List.of(activeProject()));

        var response = projectService.listProjects();

        assertEquals(1, response.size());
        assertEquals(PROJECT_CODE,
                     response.getFirst()
                             .projectCode());

        verify(projectRepository).findAccessibleByUserId(USER_ID);
    }

    @Test
    void listProjectsReturnsEmptyWhenNoProjectIsAccessible() {

        when(authorizationService.requireAuthenticatedUserId()).thenReturn(USER_ID);

        when(projectRepository.findAccessibleByUserId(USER_ID)).thenReturn(List.of());

        assertTrue(projectService.listProjects()
                .isEmpty());
    }

    @Test
    void getProjectReturnsMultipleEnvironmentsAndDataSources() {

        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(activeProject()));

        when(projectRepository.findEnvironments(PROJECT_ID)).thenReturn(List.of(enabledEnvironment(),
                                                                                new ProjectEnvironmentMapping("env-stage",
                                                                                                              PROJECT_ID,
                                                                                                              Environment.STAGE,
                                                                                                              true,
                                                                                                              NOW)));

        when(projectRepository.findDataSources(PROJECT_ID)).thenReturn(List.of(dataSourceMapping("ds-1",
                                                                                                 ENVIRONMENT_ID,
                                                                                                 Environment.UAT,
                                                                                                 "source-1",
                                                                                                 "CORE_DB",
                                                                                                 DatabaseEngine.ORACLE),
                                                                               dataSourceMapping("ds-2",
                                                                                                 ENVIRONMENT_ID,
                                                                                                 Environment.UAT,
                                                                                                 "source-2",
                                                                                                 "PERSONA_DB",
                                                                                                 DatabaseEngine.ORACLE),
                                                                               dataSourceMapping("ds-3",
                                                                                                 "env-stage",
                                                                                                 Environment.STAGE,
                                                                                                 "source-1",
                                                                                                 "CORE_DB",
                                                                                                 DatabaseEngine.ORACLE),
                                                                               dataSourceMapping("ds-4",
                                                                                                 "env-stage",
                                                                                                 Environment.STAGE,
                                                                                                 "source-3",
                                                                                                 "REPORTING_DB",
                                                                                                 DatabaseEngine.POSTGRESQL)));

        ProjectDetailResponse detail = projectService.getProject(PROJECT_ID);

        assertEquals(2,
                     detail.environments()
                             .size());

        assertEquals(2,
                     detail.environments()
                             .getFirst()
                             .dataSources()
                             .size());

        assertEquals(2,
                     detail.environments()
                             .get(1)
                             .dataSources()
                             .size());

        assertTrue(detail.environments()
                .getFirst()
                .dataSources()
                .stream()
                .noneMatch(dataSource -> dataSource.secretRef() == null));
    }

    @Test
    void rejectsUnauthorizedProjectDetailBeforeRepositoryAccess() {

        doThrow(new ProjectAccessDeniedException()).when(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.PROJECT_READ);

        assertThrows(ProjectAccessDeniedException.class, () -> projectService.getProject(PROJECT_ID));

        verifyNoInteractions(projectRepository);
    }

    // =========================================================
    // Environment Mapping
    // =========================================================

    @Test
    void mapEnvironmentPersistsMapping() {

        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(activeProject()));

        when(projectRepository.isOperationalEnvironmentAllowed(Environment.UAT)).thenReturn(true);

        var response = projectService.mapEnvironment(PROJECT_ID,
                                                     new MapEnvironmentRequest(Environment.UAT,
                                                                               null));

        ArgumentCaptor<ProjectEnvironmentMapping> captor = ArgumentCaptor.forClass(ProjectEnvironmentMapping.class);

        verify(projectRepository).insertEnvironment(captor.capture());

        ProjectEnvironmentMapping mapping = captor.getValue();

        assertEquals(PROJECT_ID, mapping.projectId());
        assertEquals(Environment.UAT, mapping.environment());
        assertTrue(mapping.enabled());

        assertEquals(Environment.UAT, response.environment());
        assertTrue(response.enabled());

        verify(projectRepository).touchProject(PROJECT_ID, NOW);
    }

    @Test
    void mapEnvironmentRejectsInactiveProject() {

        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(project(ProjectStatus.INACTIVE)));

        var exception = assertThrows(BadRequestException.class,
                                     () -> projectService.mapEnvironment(PROJECT_ID,
                                                                         new MapEnvironmentRequest(Environment.UAT,
                                                                                                   true)));

        assertEquals("PROJECT_INACTIVE", exception.getCode());

        verify(projectRepository, never()).insertEnvironment(any(ProjectEnvironmentMapping.class));

        verify(projectRepository, never()).touchProject(any(), any());
    }

    @Test
    void mapEnvironmentRejectsDisallowedEnvironment() {

        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(activeProject()));

        when(projectRepository.isOperationalEnvironmentAllowed(Environment.UAT)).thenReturn(false);

        var exception = assertThrows(BadRequestException.class,
                                     () -> projectService.mapEnvironment(PROJECT_ID,
                                                                         new MapEnvironmentRequest(Environment.UAT,
                                                                                                   true)));

        assertEquals("ENVIRONMENT_NOT_ALLOWED", exception.getCode());

        verify(projectRepository, never()).insertEnvironment(any(ProjectEnvironmentMapping.class));

        verify(projectRepository, never()).touchProject(any(), any());
    }

    @Test
    void rejectsUnauthorizedEnvironmentMappingBeforeRepositoryAccess() {

        doThrow(new ProjectAccessDeniedException()).when(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.ENVIRONMENT_MANAGE);

        assertThrows(ProjectAccessDeniedException.class, () -> projectService.mapEnvironment(PROJECT_ID, null));

        verifyNoInteractions(projectRepository);
    }

    // =========================================================
    // Datasource Mapping
    // =========================================================

    @Test
    void mapDataSourceRequiresEnvironmentMappingFirst() {

        mockActiveProjectAndDataSourceDefinition();

        when(projectRepository.findEnvironment(PROJECT_ID, Environment.UAT)).thenReturn(Optional.empty());

        assertThrows(ProjectEnvironmentNotMappedException.class, () -> projectService.mapDataSource(PROJECT_ID, mappingRequest(JDBC_URL)));

        verify(projectRepository, never()).insertDataSource(any(ProjectDataSourceMapping.class));

        verifyNoInteractions(secretRefFactory, secretResolver, connectionTester);
    }

    @Test
    void mapDataSourcePersistsLogicalSourceForeignKey() {

        mockValidMappingConfiguration();

        when(secretRefFactory.forMapping(PROJECT_CODE, Environment.UAT.name(), DATA_SOURCE_CODE)).thenReturn(SECRET_REF);

        ProjectDataSourceResponse response = projectService.mapDataSource(PROJECT_ID, mappingRequest(JDBC_URL));

        ArgumentCaptor<ProjectDataSourceMapping> captor = ArgumentCaptor.forClass(ProjectDataSourceMapping.class);

        verify(projectRepository).insertDataSource(captor.capture());

        ProjectDataSourceMapping mapping = captor.getValue();

        assertEquals(DATA_SOURCE_ID, mapping.dataSourceId());
        assertEquals(DATA_SOURCE_CODE, mapping.dataSourceCode());
        assertEquals(ENVIRONMENT_ID, mapping.projectEnvironmentId());
        assertEquals(DatabaseEngine.POSTGRESQL, mapping.engine());
        assertEquals(JDBC_URL, mapping.jdbcUrl());
        assertEquals(SECRET_REF, mapping.secretRef());
        assertTrue(mapping.enabled());

        assertEquals(mapping.id(), response.projectDataSourceId());

        verify(projectRepository).touchProject(PROJECT_ID, NOW);

        verify(operationalDataSourcePolicyValidator).requireAllowed(dataSourceKey(), DatabaseEngine.POSTGRESQL, JDBC_URL);

        verifyNoInteractions(secretResolver, connectionTester);
    }

    @Test
    void mapDataSourceRejectsInactiveProject() {

        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(project(ProjectStatus.INACTIVE)));

        var exception = assertThrows(BadRequestException.class, () -> projectService.mapDataSource(PROJECT_ID, mappingRequest(JDBC_URL)));

        assertEquals("PROJECT_INACTIVE", exception.getCode());

        verifyNoInteractions(dataSourceRepository, operationalDataSourcePolicyValidator, secretRefFactory, secretResolver, connectionTester);

        verify(projectRepository, never()).insertDataSource(any(ProjectDataSourceMapping.class));
    }

    @Test
    void mapDataSourceRejectsDisabledLogicalDataSource() {

        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(activeProject()));

        when(dataSourceRepository.findByCode(DATA_SOURCE_CODE)).thenReturn(Optional.of(dataSourceDefinition(false)));

        assertThrows(ProjectDataSourceDisableException.class, () -> projectService.mapDataSource(PROJECT_ID, mappingRequest(JDBC_URL)));

        verifyNoInteractions(operationalDataSourcePolicyValidator, secretRefFactory, secretResolver, connectionTester);

        verify(projectRepository, never()).insertDataSource(any(ProjectDataSourceMapping.class));
    }

    @Test
    void mapDataSourceRejectsDisabledProjectEnvironment() {

        mockActiveProjectAndDataSourceDefinition();

        when(projectRepository.findEnvironment(PROJECT_ID, Environment.UAT)).thenReturn(Optional.of(new ProjectEnvironmentMapping(ENVIRONMENT_ID,
                                                                                                                                  PROJECT_ID,
                                                                                                                                  Environment.UAT,
                                                                                                                                  false,
                                                                                                                                  NOW)));

        var exception = assertThrows(BadRequestException.class, () -> projectService.mapDataSource(PROJECT_ID, mappingRequest(JDBC_URL)));

        assertEquals("PROJECT_ENVIRONMENT_DISABLED", exception.getCode());

        verify(projectRepository, never()).insertDataSource(any(ProjectDataSourceMapping.class));

        verifyNoInteractions(secretRefFactory, secretResolver, connectionTester);
    }

    @Test
    void mapDataSourceRejectsDisallowedCentralEnvironment() {

        mockActiveProjectAndDataSourceDefinition();

        when(projectRepository.findEnvironment(PROJECT_ID, Environment.UAT)).thenReturn(Optional.of(enabledEnvironment()));

        when(projectRepository.isOperationalEnvironmentAllowed(Environment.UAT)).thenReturn(false);

        var exception = assertThrows(BadRequestException.class, () -> projectService.mapDataSource(PROJECT_ID, mappingRequest(JDBC_URL)));

        assertEquals("ENVIRONMENT_NOT_ALLOWED", exception.getCode());

        verify(projectRepository, never()).insertDataSource(any(ProjectDataSourceMapping.class));

        verifyNoInteractions(secretRefFactory, secretResolver, connectionTester);
    }

    @Test
    void mapDataSourceRejectsIncompatibleJdbcUrl() {

        mockActiveProjectAndDataSourceDefinition();

        String incompatibleUrl = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1";

        var exception = assertThrows(BadRequestException.class, () -> projectService.mapDataSource(PROJECT_ID, mappingRequest(incompatibleUrl)));

        assertEquals("INVALID_JDBC_URL", exception.getCode());

        verifyNoInteractions(operationalDataSourcePolicyValidator, secretRefFactory, secretResolver, connectionTester);

        verify(projectRepository, never()).insertDataSource(any(ProjectDataSourceMapping.class));
    }

    @Test
    void mapDataSourceRejectsUnapprovedTargetBeforePersistence() {

        mockActiveProjectAndDataSourceDefinition();

        String jdbcUrl = "jdbc:postgresql://unapproved.example:5432/core";

        doThrow(new OperationalDataSourceNotAllowedException()).when(operationalDataSourcePolicyValidator)
                .requireAllowed(dataSourceKey(), DatabaseEngine.POSTGRESQL, jdbcUrl);

        assertThrows(OperationalDataSourceNotAllowedException.class, () -> projectService.mapDataSource(PROJECT_ID, mappingRequest(jdbcUrl)));

        verify(projectRepository, never()).insertDataSource(any(ProjectDataSourceMapping.class));

        verify(projectRepository, never()).touchProject(any(), any());

        verifyNoInteractions(secretRefFactory, secretResolver, connectionTester);
    }

    @Test
    void rejectsUnauthorizedDataSourceMappingBeforeRepositoryAccess() {

        doThrow(new ProjectAccessDeniedException()).when(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.DATASOURCE_MANAGE);

        assertThrows(ProjectAccessDeniedException.class, () -> projectService.mapDataSource(PROJECT_ID, null));

        verifyNoInteractions(projectRepository, dataSourceRepository, operationalDataSourcePolicyValidator, secretRefFactory, secretResolver, connectionTester);
    }

    // =========================================================
    // Operational Datasource Connectivity
    // =========================================================

    @Test
    void testConnectionLoadsCredentialsFromVaultSecretReference() {

        OperationalDataSource operationalDataSource = operationalDataSource();

        char[] password = "secret".toCharArray();

        when(operationalDataSourceResolver.resolve(PROJECT_ID, MAPPING_ID)).thenReturn(operationalDataSource);

        when(secretResolver.resolve(SECRET_REF)).thenReturn(new DatabaseCredentials(DATABASE_USERNAME,
                                                                                    password));

        when(connectionTester.test(dataSourceKey(), DatabaseEngine.POSTGRESQL, JDBC_URL, DATABASE_USERNAME, password)).thenReturn(true);

        var response = projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID);

        InOrder ordered = inOrder(authorizationService, operationalDataSourceResolver, secretResolver, connectionTester);

        ordered.verify(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.CONNECTION_TEST);

        ordered.verify(operationalDataSourceResolver)
                .resolve(PROJECT_ID, MAPPING_ID);

        ordered.verify(secretResolver)
                .resolve(SECRET_REF);

        ordered.verify(connectionTester)
                .test(dataSourceKey(), DatabaseEngine.POSTGRESQL, JDBC_URL, DATABASE_USERNAME, password);

        assertTrue(response.connected());
        assertEquals(MAPPING_ID, response.projectDataSourceId());
        assertArrayEquals(new char[password.length], password);

        verifyNoInteractions(projectRepository, dataSourceRepository, operationalDataSourcePolicyValidator);
    }

    @Test
    void testConnectionReturnsFalseWhenConnectionIsInvalid() {

        char[] password = "secret".toCharArray();

        when(operationalDataSourceResolver.resolve(PROJECT_ID, MAPPING_ID)).thenReturn(operationalDataSource());

        when(secretResolver.resolve(SECRET_REF)).thenReturn(new DatabaseCredentials(DATABASE_USERNAME,
                                                                                    password));

        when(connectionTester.test(dataSourceKey(), DatabaseEngine.POSTGRESQL, JDBC_URL, DATABASE_USERNAME, password)).thenReturn(false);

        var response = projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID);

        assertFalse(response.connected());
        assertEquals(MAPPING_ID, response.projectDataSourceId());
        assertArrayEquals(new char[password.length], password);
    }

    @Test
    void testConnectionClearsCredentialsWhenDatabaseAccessFails() {

        char[] password = "secret".toCharArray();

        when(operationalDataSourceResolver.resolve(PROJECT_ID, MAPPING_ID)).thenReturn(operationalDataSource());

        when(secretResolver.resolve(SECRET_REF)).thenReturn(new DatabaseCredentials(DATABASE_USERNAME,
                                                                                    password));

        when(connectionTester.test(dataSourceKey(), DatabaseEngine.POSTGRESQL, JDBC_URL, DATABASE_USERNAME, password)).thenThrow(
                                                                                                                                 new DataAccessResourceFailureException("Simulated database connection failure"));

        var response = projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID);

        assertFalse(response.connected());
        assertEquals(MAPPING_ID, response.projectDataSourceId());
        assertArrayEquals(new char[password.length], password);
    }

    @Test
    void testConnectionClearsCredentialsWhenUnexpectedFailureOccurs() {

        char[] password = "secret".toCharArray();

        when(operationalDataSourceResolver.resolve(PROJECT_ID, MAPPING_ID)).thenReturn(operationalDataSource());

        when(secretResolver.resolve(SECRET_REF)).thenReturn(new DatabaseCredentials(DATABASE_USERNAME,
                                                                                    password));

        when(connectionTester.test(dataSourceKey(), DatabaseEngine.POSTGRESQL, JDBC_URL, DATABASE_USERNAME, password)).thenThrow(new IllegalStateException(
                                                                                                                                                           "Simulated unexpected failure"));

        assertThrows(IllegalStateException.class, () -> projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID));

        assertArrayEquals(new char[password.length], password);
    }

    @Test
    void testConnectionRejectsUnapprovedTargetBeforeResolvingCredentials() {

        when(operationalDataSourceResolver.resolve(PROJECT_ID, MAPPING_ID)).thenThrow(new OperationalDataSourceNotAllowedException());

        assertThrows(OperationalDataSourceNotAllowedException.class, () -> projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    @Test
    void testConnectionRejectsDisabledDataSourceBeforeVaultAccess() {

        when(operationalDataSourceResolver.resolve(PROJECT_ID, MAPPING_ID)).thenThrow(new ProjectDataSourceDisableException());

        assertThrows(ProjectDataSourceDisableException.class, () -> projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    @Test
    void testConnectionRejectsUnknownMappingBeforeVaultAccess() {

        when(operationalDataSourceResolver.resolve(PROJECT_ID, MAPPING_ID)).thenThrow(new ProjectDataSourceNotFoundException());

        assertThrows(ProjectDataSourceNotFoundException.class, () -> projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID));

        verifyNoInteractions(secretResolver, connectionTester);
    }

    @Test
    void testConnectionDoesNotOpenConnectionWhenVaultAccessFails() {

        when(operationalDataSourceResolver.resolve(PROJECT_ID, MAPPING_ID)).thenReturn(operationalDataSource());

        when(secretResolver.resolve(SECRET_REF)).thenThrow(new IllegalStateException("Simulated credential resolution failure"));

        assertThrows(IllegalStateException.class, () -> projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID));

        verifyNoInteractions(connectionTester);
    }

    @Test
    void rejectsUnauthorizedConnectionTestBeforeVaultAccess() {

        doThrow(new ProjectAccessDeniedException()).when(authorizationService)
                .requirePermission(PROJECT_ID, ProjectPermission.CONNECTION_TEST);

        assertThrows(ProjectAccessDeniedException.class, () -> projectService.testDataSourceConnection(PROJECT_ID, MAPPING_ID));

        verifyNoInteractions(projectRepository,
                             dataSourceRepository,
                             operationalDataSourceResolver,
                             operationalDataSourcePolicyValidator,
                             secretResolver,
                             connectionTester);
    }

    // =========================================================
    // Test Fixture Configuration
    // =========================================================

    private void mockActiveProjectAndDataSourceDefinition() {

        when(projectRepository.findById(PROJECT_ID)).thenReturn(Optional.of(activeProject()));

        when(dataSourceRepository.findByCode(DATA_SOURCE_CODE)).thenReturn(Optional.of(dataSourceDefinition(true)));
    }

    private void mockValidMappingConfiguration() {

        mockActiveProjectAndDataSourceDefinition();

        when(projectRepository.findEnvironment(PROJECT_ID, Environment.UAT)).thenReturn(Optional.of(enabledEnvironment()));

        when(projectRepository.isOperationalEnvironmentAllowed(Environment.UAT)).thenReturn(true);
    }

    // =========================================================
    // Test Data Builders
    // =========================================================

    private static Project activeProject() {
        return project(ProjectStatus.ACTIVE);
    }

    private static Project project(ProjectStatus status) {

        return new Project(PROJECT_ID,
                           PROJECT_CODE,
                           "Core Banking",
                           "Core Team",
                           status,
                           PromotionMode.SEQUENTIAL,
                           USER_ID,
                           NOW,
                           NOW);
    }

    private static ProjectEnvironmentMapping enabledEnvironment() {

        return new ProjectEnvironmentMapping(ENVIRONMENT_ID,
                                             PROJECT_ID,
                                             Environment.UAT,
                                             true,
                                             NOW);
    }

    private static DataSource dataSourceDefinition(boolean enabled) {

        return new DataSource(DATA_SOURCE_ID,
                              DATA_SOURCE_CODE,
                              "Core Database",
                              DatabaseEngine.POSTGRESQL,
                              null,
                              enabled,
                              USER_ID,
                              NOW,
                              NOW);
    }

    private static DataSourceKey dataSourceKey() {

        return new DataSourceKey(PROJECT_CODE,
                                 Environment.UAT,
                                 DATA_SOURCE_CODE);
    }

    private static MapDataSourceRequest mappingRequest(String jdbcUrl) {

        return new MapDataSourceRequest(Environment.UAT,
                                        DATA_SOURCE_CODE,
                                        "public",
                                        jdbcUrl,
                                        true);
    }

    private static OperationalDataSource operationalDataSource() {

        return new OperationalDataSource(PROJECT_ID,
                                         PROJECT_CODE,
                                         ProjectStatus.ACTIVE,
                                         ENVIRONMENT_ID,
                                         Environment.UAT,
                                         true,
                                         false,
                                         true,
                                         MAPPING_ID,
                                         true,
                                         DATA_SOURCE_ID,
                                         DATA_SOURCE_CODE,
                                         true,
                                         DatabaseEngine.POSTGRESQL,
                                         "public",
                                         JDBC_URL,
                                         SECRET_REF);
    }

    private static ProjectDataSourceMapping dataSourceMapping(String id,
                                                              String environmentId,
                                                              Environment environment,
                                                              String dataSourceId,
                                                              String dataSourceCode,
                                                              DatabaseEngine engine) {

        String jdbcUrl = switch (engine) {
            case ORACLE -> "jdbc:oracle:thin:@//127.0.0.1:1523/FREEPDB1";

            case POSTGRESQL -> JDBC_URL;
        };

        return new ProjectDataSourceMapping(id,
                                            PROJECT_ID,
                                            environmentId,
                                            environment,
                                            dataSourceId,
                                            dataSourceCode,
                                            engine,
                                            "TEST_SCHEMA",
                                            jdbcUrl,
                                            SECRET_REF,
                                            true,
                                            NOW,
                                            NOW);
    }

    private static void authenticate(String authority) {

        var authentication = UsernamePasswordAuthenticationToken.authenticated(USER_ID, null, List.of(new SimpleGrantedAuthority(authority)));

        SecurityContextHolder.getContext()
                .setAuthentication(authentication);
    }
}
