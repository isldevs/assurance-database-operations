package com.company.assurance.dbops.project.service.impl;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.common.exception.BadRequestException;
import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.DataSourceSecretResolver;
import com.company.assurance.dbops.datasource.DatabaseCredentials;
import com.company.assurance.dbops.datasource.ProjectDataSourceSecretRefFactory;
import com.company.assurance.dbops.datasource.api.entity.DataSource;
import com.company.assurance.dbops.datasource.api.exception.DataSourceNotFoundException;
import com.company.assurance.dbops.datasource.api.repository.DataSourceRepository;
import com.company.assurance.dbops.datasource.connection.DataSourceConnectionTester;
import com.company.assurance.dbops.datasource.operational.OperationalDataSource;
import com.company.assurance.dbops.datasource.operational.OperationalDataSourceResolver;
import com.company.assurance.dbops.datasource.validation.DataSourceJdbcUrlValidator;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;
import com.company.assurance.dbops.environment.Environment;
import com.company.assurance.dbops.project.authorization.ProjectAuthorizationService;
import com.company.assurance.dbops.project.authorization.ProjectPermission;
import com.company.assurance.dbops.project.authorization.ProjectRole;
import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.data.request.MapDataSourceRequest;
import com.company.assurance.dbops.project.data.request.MapEnvironmentRequest;
import com.company.assurance.dbops.project.data.response.ProjectDataSourceConnectionResponse;
import com.company.assurance.dbops.project.data.response.ProjectDataSourceResponse;
import com.company.assurance.dbops.project.data.response.ProjectDetailResponse;
import com.company.assurance.dbops.project.data.response.ProjectEnvironmentResponse;
import com.company.assurance.dbops.project.data.response.ProjectSummaryResponse;
import com.company.assurance.dbops.project.entity.Project;
import com.company.assurance.dbops.project.entity.ProjectDataSourceMapping;
import com.company.assurance.dbops.project.entity.ProjectEnvironmentMapping;
import com.company.assurance.dbops.project.entity.ProjectMember;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.entity.PromotionMode;
import com.company.assurance.dbops.project.exception.ProjectDataSourceDisableException;
import com.company.assurance.dbops.project.exception.ProjectEnvironmentNotMappedException;
import com.company.assurance.dbops.project.exception.ProjectNotFoundException;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;
import com.company.assurance.dbops.project.service.ProjectService;

@Service
public class ProjectServiceImpl implements ProjectService {

    private final ProjectRepository projectRepository;
    private final DataSourceRepository dataSourceRepository;
    private final DataSourceSecretResolver secretResolver;
    private final ProjectDataSourceSecretRefFactory secretRefFactory;
    private final DataSourceConnectionTester connectionTester;
    private final OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator;
    private final Clock clock;
    private final ProjectAuthorizationService authorizationService;
    private final ProjectMemberRepository projectMemberRepository;
    private final OperationalDataSourceResolver operationalDataSourceResolver;
    private final DataSourceJdbcUrlValidator jdbcUrlValidator;

    @Autowired
    public ProjectServiceImpl(ProjectRepository projectRepository,
                              DataSourceRepository dataSourceRepository,
                              DataSourceSecretResolver secretResolver,
                              ProjectDataSourceSecretRefFactory secretRefFactory,
                              DataSourceConnectionTester connectionTester,
                              OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator,
                              Clock clock,
                              ProjectAuthorizationService authorizationService,
                              ProjectMemberRepository projectMemberRepository,
                              OperationalDataSourceResolver operationalDataSourceResolver,
                              DataSourceJdbcUrlValidator jdbcUrlValidator) {

        this.projectRepository = projectRepository;
        this.dataSourceRepository = dataSourceRepository;
        this.secretResolver = secretResolver;
        this.secretRefFactory = secretRefFactory;
        this.connectionTester = connectionTester;
        this.operationalDataSourcePolicyValidator = operationalDataSourcePolicyValidator;
        this.clock = clock;
        this.authorizationService = authorizationService;
        this.projectMemberRepository = projectMemberRepository;
        this.operationalDataSourceResolver = operationalDataSourceResolver;
        this.jdbcUrlValidator = jdbcUrlValidator;
    }

    @Override
    @Transactional
    public ProjectSummaryResponse createProject(CreateProjectRequest request) {

        String userId = authorizationService.requireAuthenticatedUserId();

        String projectCode = normalizeCode(request.projectCode(), "projectCode");

        Instant now = clock.instant();

        String projectId = UUID.randomUUID()
                .toString();

        Project project = new Project(projectId,
                                      projectCode,
                                      request.projectName()
                                              .strip(),
                                      request.ownerName()
                                              .strip(),
                                      ProjectStatus.ACTIVE,
                                      request.promotionMode() == null
                                              ? PromotionMode.SEQUENTIAL
                                              : request.promotionMode(),
                                      userId,
                                      now,
                                      now);

        projectRepository.insert(project);

        ProjectMember creatorMembership = new ProjectMember(UUID.randomUUID()
                .toString(),
                                                            projectId,
                                                            userId,
                                                            ProjectRole.PROJECT_ADMIN,
                                                            true,
                                                            userId,
                                                            now);

        projectMemberRepository.insert(creatorMembership);

        return toSummary(project);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProjectSummaryResponse> listProjects() {

        String userId = authorizationService.requireAuthenticatedUserId();

        return projectRepository.findAccessibleByUserId(userId)
                .stream()
                .map(ProjectServiceImpl::toSummary)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ProjectDetailResponse getProject(String projectId) {

        authorizationService.requirePermission(projectId, ProjectPermission.PROJECT_READ);

        Project project = requireProject(projectId);

        List<ProjectEnvironmentMapping> environments = projectRepository.findEnvironments(project.id());

        List<ProjectDataSourceMapping> dataSources = projectRepository.findDataSources(project.id());

        return toDetail(project, environments, dataSources);
    }

    @Override
    @Transactional
    public ProjectEnvironmentResponse mapEnvironment(String projectId,
                                                     MapEnvironmentRequest request) {

        authorizationService.requirePermission(projectId, ProjectPermission.ENVIRONMENT_MANAGE);

        Project project = requireActiveProject(projectId);

        Environment environment = request.environment();

        requireOperationalEnvironment(environment);

        Instant now = clock.instant();

        ProjectEnvironmentMapping mapping = new ProjectEnvironmentMapping(UUID.randomUUID()
                .toString(),
                                                                          project.id(),
                                                                          environment,
                                                                          request.enabledOrDefault(),
                                                                          now);

        projectRepository.insertEnvironment(mapping);

        projectRepository.touchProject(project.id(), now);

        return new ProjectEnvironmentResponse(mapping.environment(),
                                              mapping.enabled(),
                                              List.of());
    }

    @Override
    @Transactional
    public ProjectDataSourceResponse mapDataSource(String projectId,
                                                   MapDataSourceRequest request) {

        authorizationService.requirePermission(projectId, ProjectPermission.DATASOURCE_MANAGE);

        Project project = requireActiveProject(projectId);

        Environment environment = request.environment();

        String dataSourceCode = normalizeCode(request.dataSourceCode(), "dataSourceCode");

        DataSourceKey key = new DataSourceKey(project.projectCode(),
                                              environment,
                                              dataSourceCode);

        DataSource definition = dataSourceRepository.findByCode(key.dataSourceCode())
                .orElseThrow(() -> new DataSourceNotFoundException(key.dataSourceCode()));

        if (!definition.enabled()) {
            throw new ProjectDataSourceDisableException();
        }

        String jdbcUrl = request.jdbcUrl() == null
                ? null
                : request.jdbcUrl()
                        .strip();

        jdbcUrlValidator.validate(definition.engine(), jdbcUrl);

        operationalDataSourcePolicyValidator.requireAllowed(key, definition.engine(), jdbcUrl);

        ProjectEnvironmentMapping environmentMapping = requireEnabledProjectEnvironment(project.id(), environment);

        requireOperationalEnvironment(environment);

        String secretRef = secretRefFactory.forMapping(key.projectCode(),
                                                       key.environment()
                                                               .name(),
                                                       key.dataSourceCode());

        Instant now = clock.instant();

        ProjectDataSourceMapping mapping = new ProjectDataSourceMapping(UUID.randomUUID()
                .toString(),
                                                                        project.id(),
                                                                        environmentMapping.id(),
                                                                        environment,
                                                                        definition.id(),
                                                                        key.dataSourceCode(),
                                                                        definition.engine(),
                                                                        blankToNull(request.schemaName()),
                                                                        jdbcUrl,
                                                                        secretRef.strip(),
                                                                        request.enabledOrDefault(),
                                                                        now,
                                                                        now);

        projectRepository.insertDataSource(mapping);

        projectRepository.touchProject(project.id(), now);

        return toDataSourceResponse(mapping);
    }

    /**
     * Tests operational database connectivity without retaining an active metadata transaction
     * during Vault and JDBC calls.
     *
     * <p>Invocation must pass through the Spring-managed service proxy.
     */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public ProjectDataSourceConnectionResponse testDataSourceConnection(String projectId,
                                                                        String projectDataSourceId) {

        authorizationService.requirePermission(projectId, ProjectPermission.CONNECTION_TEST);

        // Borrow connection -> Read configuration -> Return connection
        OperationalDataSource operationalDataSource = operationalDataSourceResolver.resolve(projectId, projectDataSourceId);

        long startedAt = System.nanoTime();

        DatabaseCredentials credentials = secretResolver.resolve(operationalDataSource.secretRef());

        try {

            boolean connected = connectionTester.test(operationalDataSource.key(),
                                                      operationalDataSource.engine(),
                                                      operationalDataSource.jdbcUrl(),
                                                      credentials.username(),
                                                      credentials.password());

            return new ProjectDataSourceConnectionResponse(operationalDataSource.projectDataSourceId(),
                                                           connected,
                                                           elapsedMs(startedAt),
                                                           connected
                                                                   ? "Connection successful"
                                                                   : "Connection validation failed");

        } catch (DataAccessException ex) {

            return new ProjectDataSourceConnectionResponse(operationalDataSource.projectDataSourceId(),
                                                           false,
                                                           elapsedMs(startedAt),
                                                           "Connection failed");

        } finally {

            credentials.clearPassword();
        }
    }

    private Project requireProject(String projectId) {

        return projectRepository.findById(projectId)
                .orElseThrow(() -> new ProjectNotFoundException(projectId));
    }

    private Project requireActiveProject(String projectId) {

        Project project = requireProject(projectId);

        if (project.status() != ProjectStatus.ACTIVE) {

            throw new BadRequestException("PROJECT_INACTIVE",
                                          "Project is inactive");
        }

        return project;
    }

    private void requireOperationalEnvironment(Environment environment) {

        if (environment == null || !projectRepository.isOperationalEnvironmentAllowed(environment)) {

            throw new BadRequestException("ENVIRONMENT_NOT_ALLOWED",
                                          "Environment is not available for database operations");
        }
    }

    private ProjectEnvironmentMapping requireEnabledProjectEnvironment(String projectId,
                                                                       Environment environment) {

        ProjectEnvironmentMapping mapping = projectRepository.findEnvironment(projectId, environment)
                .orElseThrow(() -> new ProjectEnvironmentNotMappedException(environment.name()));

        if (!mapping.enabled()) {

            throw new BadRequestException("PROJECT_ENVIRONMENT_DISABLED",
                                          "Project environment is disabled");
        }

        return mapping;
    }

    private static ProjectSummaryResponse toSummary(Project project) {

        return new ProjectSummaryResponse(project.id(),
                                          project.projectCode(),
                                          project.projectName(),
                                          project.ownerName(),
                                          project.status(),
                                          project.promotionMode(),
                                          project.createdBy(),
                                          project.createdAt(),
                                          project.updatedAt());
    }

    private static ProjectDetailResponse toDetail(Project project,
                                                  List<ProjectEnvironmentMapping> environments,
                                                  List<ProjectDataSourceMapping> dataSources) {

        Map<Environment, List<ProjectDataSourceResponse>> byEnvironment = new LinkedHashMap<>();

        for (ProjectEnvironmentMapping environment : environments) {

            byEnvironment.put(environment.environment(), new ArrayList<>());
        }

        for (ProjectDataSourceMapping dataSource : dataSources) {

            byEnvironment.computeIfAbsent(dataSource.environment(), ignored -> new ArrayList<>())
                    .add(toDataSourceResponse(dataSource));
        }

        List<ProjectEnvironmentResponse> environmentResponses = environments.stream()
                .map(environment -> new ProjectEnvironmentResponse(environment.environment(),
                                                                   environment.enabled(),
                                                                   List.copyOf(byEnvironment.getOrDefault(environment.environment(), List.of()))))
                .toList();

        return new ProjectDetailResponse(project.id(),
                                         project.projectCode(),
                                         project.projectName(),
                                         project.ownerName(),
                                         project.status(),
                                         project.promotionMode(),
                                         project.createdBy(),
                                         environmentResponses,
                                         project.createdAt(),
                                         project.updatedAt());
    }

    private static ProjectDataSourceResponse toDataSourceResponse(ProjectDataSourceMapping mapping) {

        return new ProjectDataSourceResponse(mapping.id(),
                                             mapping.dataSourceId(),
                                             mapping.environment(),
                                             mapping.dataSourceCode(),
                                             mapping.engine(),
                                             mapping.schemaName(),
                                             mapping.secretRef(),
                                             mapping.enabled());
    }

    private static long elapsedMs(long startedAt) {
        return (System.nanoTime() - startedAt) / 1_000_000;
    }

    private static String normalizeCode(String value,
                                        String fieldName) {
        if (value == null || value.isBlank()) {
            throw new BadRequestException("INVALID_PROJECT_CODE",
                                          fieldName + " is required");
        }

        return value.strip()
                .toUpperCase(Locale.ROOT);
    }

    private static String blankToNull(String value) {

        if (value == null || value.isBlank()) {
            return null;
        }

        return value.strip();
    }
}
