package com.company.assurance.dbops.project.service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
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
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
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
import com.company.assurance.dbops.project.exception.ProjectAccessDeniedException;
import com.company.assurance.dbops.project.exception.ProjectDataSourceDisableException;
import com.company.assurance.dbops.project.exception.ProjectDataSourceNotFoundException;
import com.company.assurance.dbops.project.exception.ProjectEnvironmentNotMappedException;
import com.company.assurance.dbops.project.exception.ProjectNotFoundException;
import com.company.assurance.dbops.project.repository.ProjectMemberRepository;
import com.company.assurance.dbops.project.repository.ProjectRepository;

@Service
public class ProjectService {

    private static final Logger logger = LoggerFactory.getLogger(ProjectService.class);

    private final ProjectRepository projectRepository;
    private final DataSourceRepository dataSourceRepository;
    private final DataSourceSecretResolver secretResolver;
    private final ProjectDataSourceSecretRefFactory secretRefFactory;
    private final DataSourceConnectionTester connectionTester;
    private final OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator;
    private final Clock clock;
    private final ProjectAuthorizationService authorizationService;
    private final ProjectMemberRepository projectMemberRepository;

    public ProjectService(ProjectRepository projectRepository,
                          DataSourceRepository dataSourceRepository,
                          DataSourceSecretResolver secretResolver,
                          ProjectDataSourceSecretRefFactory secretRefFactory,
                          DataSourceConnectionTester connectionTester,
                          OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator,
                          Clock clock,
                          ProjectAuthorizationService authorizationService,
                          ProjectMemberRepository projectMemberRepository) {

        this.projectRepository = projectRepository;
        this.dataSourceRepository = dataSourceRepository;
        this.secretResolver = secretResolver;
        this.secretRefFactory = secretRefFactory;
        this.connectionTester = connectionTester;
        this.operationalDataSourcePolicyValidator = operationalDataSourcePolicyValidator;
        this.clock = clock;
        this.authorizationService = authorizationService;
        this.projectMemberRepository = projectMemberRepository;
    }

    @Transactional
    public ProjectSummaryResponse createProject(CreateProjectRequest request) {
        String userId = authorizationService.requireAuthenticatedUserId();

        Authentication authentication = SecurityContextHolder.getContext()
                .getAuthentication();

        if (authentication == null || authentication.getAuthorities()
                .stream()
                .noneMatch(authority -> "PROJECT_CREATE".equals(authority.getAuthority()))) {
            throw new ProjectAccessDeniedException();
        }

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

    @Transactional(readOnly = true)
    public List<ProjectSummaryResponse> listProjects() {
        String userId = authorizationService.requireAuthenticatedUserId();

        return projectRepository.findAccessibleByUserId(userId)
                .stream()
                .map(ProjectService::toSummary)
                .toList();
    }

    /**
     * The authorization check must run before the project lookup or related queries. This avoids
     * exposing project existence to users who are not members.
     */
    @Transactional(readOnly = true)
    public ProjectDetailResponse getProject(String projectId) {
        authorizationService.requirePermission(projectId, ProjectPermission.PROJECT_READ);

        Project project = requireProject(projectId);

        List<ProjectEnvironmentMapping> environments = projectRepository.findEnvironments(project.id());

        List<ProjectDataSourceMapping> dataSources = projectRepository.findDataSources(project.id());

        return toDetail(project, environments, dataSources);
    }

    @Transactional
    public ProjectEnvironmentResponse mapEnvironment(String projectId,
                                                     MapEnvironmentRequest request) {

        // 1. Authorization must be the first operation.
        authorizationService.requirePermission(projectId, ProjectPermission.ENVIRONMENT_MANAGE);

        // 2. Load project only after authorization succeeds.
        Project project = requireProject(projectId);

        // 3. Read requested environment.
        Environment environment = request.environment();

        // 4. Create environment mapping.
        ProjectEnvironmentMapping mapping = new ProjectEnvironmentMapping(UUID.randomUUID()
                .toString(),
                                                                          project.id(),
                                                                          environment,
                                                                          request.enabledOrDefault(),
                                                                          clock.instant());
        // 5. Persist mapping.
        projectRepository.insertEnvironment(mapping);
        // 6. Update project timestamp.
        projectRepository.touchProject(project.id(), clock.instant());

        return new ProjectEnvironmentResponse(mapping.environment(),
                                              mapping.enabled(),
                                              List.of());
    }

    @Transactional
    public ProjectDataSourceResponse mapDataSource(String projectId,
                                                   MapDataSourceRequest request) {
        // 1. Authorize before reading project or datasource metadata.
        authorizationService.requirePermission(projectId, ProjectPermission.DATASOURCE_MANAGE);

        // 2. Load project.
        Project project = requireProject(projectId);
        Environment environment = request.environment();

        String dataSourceCode = normalizeCode(request.dataSourceCode(), "dataSourceCode");

        // 3. Build the datasource key.
        DataSourceKey key = new DataSourceKey(project.projectCode(),
                                              environment,
                                              dataSourceCode);

        // 4. Load datasource definition.
        DataSource definition = dataSourceRepository.findByCode(key.dataSourceCode())
                .orElseThrow(() -> new DataSourceNotFoundException(key.dataSourceCode()));

        if (!definition.enabled()) {
            logger.warn("Data source with this source code {} is disabled", key.dataSourceCode());
            throw new ProjectDataSourceDisableException();
        }

        // 5. Validate JDBC URL and approved target.
        String jdbcUrl = request.jdbcUrl()
                .strip();

        validateJdbcUrl(dataSourceCode, definition.engine(), jdbcUrl);

        operationalDataSourcePolicyValidator.requireAllowed(key, definition.engine(), jdbcUrl);

        // 6. Verify environment belongs to the project.
        ProjectEnvironmentMapping environmentMapping = projectRepository.findEnvironment(project.id(), environment)
                .orElseThrow(() -> new ProjectEnvironmentNotMappedException(environment.name()));

        // 7. Generate the server-controlled Vault secret reference.
        String secretRef = secretRefFactory.forMapping(key.projectCode(),
                                                       key.environment()
                                                               .name(),
                                                       key.dataSourceCode());

        Instant now = clock.instant();

        // 8. Create mapping.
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

        // 9. Persist mapping.
        projectRepository.insertDataSource(mapping);

        // 10. Update project timestamp.
        projectRepository.touchProject(project.id(), now);

        return toDataSourceResponse(mapping);
    }

    public ProjectDataSourceConnectionResponse testDataSourceConnection(String projectId,
                                                                        String projectDataSourceId) {
        // 1. Authorize before accessing project metadata or Vault.
        authorizationService.requirePermission(projectId, ProjectPermission.CONNECTION_TEST);

        // 2. Load project.
        Project project = requireProject(projectId);

        // 3. Load datasource mapping scoped to this project.
        ProjectDataSourceMapping mapping = projectRepository.findDataSource(projectId, projectDataSourceId)
                .orElseThrow(() -> {
                    logger.warn("Project {} with datasource {} is not found.", projectId, projectDataSourceId);
                    return new ProjectDataSourceNotFoundException();
                });

        // 4. Reject disabled datasource mappings.
        if (!mapping.enabled()) {
            logger.warn("Project {} with  datasource {}  is disabled.", projectId, projectDataSourceId);
            throw new ProjectDataSourceDisableException();
        }

        // 5. Build datasource key.
        DataSourceKey key = new DataSourceKey(project.projectCode(),
                                              mapping.environment(),
                                              mapping.dataSourceCode());

        // 6. Verify the database target is approved.
        operationalDataSourcePolicyValidator.requireAllowed(key, mapping.engine(), mapping.jdbcUrl());

        long startedAt = System.nanoTime();

        // 7. Resolve credentials only after authorization and approval.
        DatabaseCredentials credentials = secretResolver.resolve(mapping.secretRef());

        try {
            // 8. Execute connection test.
            boolean connected = connectionTester.test(key, mapping.engine(), mapping.jdbcUrl(), credentials.username(), credentials.password());

            return new ProjectDataSourceConnectionResponse(mapping.id(),
                                                           connected,
                                                           elapsedMs(startedAt),
                                                           connected
                                                                   ? "Connection successful"
                                                                   : "Connection validation failed");

        } catch (DataAccessException ex) {

            return new ProjectDataSourceConnectionResponse(mapping.id(),
                                                           false,
                                                           elapsedMs(startedAt),
                                                           "Connection failed");

        } finally {
            // 9. Always clear credential material.
            credentials.clearPassword();
        }
    }

    private Project requireProject(String projectId) {
        return projectRepository.findById(projectId)
                .orElseThrow(() -> new ProjectNotFoundException(projectId));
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

    private static void validateJdbcUrl(String dataSourceCode,
                                        DatabaseEngine engine,
                                        String jdbcUrl) {
        boolean compatible = switch (engine) {
            case ORACLE -> jdbcUrl.startsWith("jdbc:oracle:thin:@");
            case POSTGRESQL -> jdbcUrl.startsWith("jdbc:postgresql://");
        };
        if (!compatible) {
            logger.warn("JDBC URL {} is not compatible with engine {}", jdbcUrl, engine.getValue());
            throw new BadRequestException("INVALID_JDBC_URL",
                                          "JDBC URL is not compatible with engine");
        }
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
