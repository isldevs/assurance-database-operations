package com.company.assurance.dbops.datasource.operational;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.company.assurance.dbops.common.exception.BadRequestException;
import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.ProjectDataSourceSecretRefFactory;
import com.company.assurance.dbops.datasource.validation.DataSourceJdbcUrlValidator;
import com.company.assurance.dbops.datasource.validation.OperationalDataSourcePolicyValidator;
import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.exception.ProjectDataSourceDisableException;
import com.company.assurance.dbops.project.exception.ProjectDataSourceNotFoundException;

@Component
public class OperationalDataSourceResolver {

    private final OperationalDataSourceRepository repository;
    private final OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator;
    private final DataSourceJdbcUrlValidator jdbcUrlValidator;
    private final ProjectDataSourceSecretRefFactory secretRefFactory;

    public OperationalDataSourceResolver(OperationalDataSourceRepository repository,
                                         OperationalDataSourcePolicyValidator operationalDataSourcePolicyValidator,
                                         DataSourceJdbcUrlValidator jdbcUrlValidator,
                                         ProjectDataSourceSecretRefFactory secretRefFactory) {

        this.repository = repository;
        this.operationalDataSourcePolicyValidator = operationalDataSourcePolicyValidator;
        this.jdbcUrlValidator = jdbcUrlValidator;
        this.secretRefFactory = secretRefFactory;
    }

    /**
     * Resolves and validates operational datasource metadata.
     *
     * <p>Caller authorization must be established before invocation. Does not retrieve credentials
     * or open operational connections.
     */
    @Transactional(readOnly = true)
    public OperationalDataSource resolve(String projectId,
                                         String projectDataSourceId) {

        OperationalDataSource operationalDataSource = repository.findByProjectAndMapping(projectId, projectDataSourceId)
                .orElseThrow(ProjectDataSourceNotFoundException::new);

        validateOperationalState(operationalDataSource);

        jdbcUrlValidator.validate(operationalDataSource.engine(), operationalDataSource.jdbcUrl());

        operationalDataSourcePolicyValidator.requireAllowed(operationalDataSource.key(), operationalDataSource.engine(), operationalDataSource.jdbcUrl());

        validateSecretReference(operationalDataSource);

        return operationalDataSource;
    }

    private static void validateOperationalState(OperationalDataSource operationalDataSource) {

        if (operationalDataSource.projectStatus() != ProjectStatus.ACTIVE) {

            throw new BadRequestException("PROJECT_INACTIVE",
                                          "Project is inactive");
        }

        if (operationalDataSource.productionEnvironment()) {

            throw new BadRequestException("PRODUCTION_TARGET_NOT_ALLOWED",
                                          "Production database targets are not allowed");
        }

        if (!operationalDataSource.environmentEnabled()) {

            throw new BadRequestException("ENVIRONMENT_DISABLED",
                                          "Environment is disabled");
        }

        if (!operationalDataSource.projectEnvironmentEnabled()) {

            throw new BadRequestException("PROJECT_ENVIRONMENT_DISABLED",
                                          "Project environment is disabled");
        }

        if (!operationalDataSource.dataSourceEnabled() || !operationalDataSource.projectDataSourceEnabled()) {

            throw new ProjectDataSourceDisableException();
        }
    }

    private void validateSecretReference(OperationalDataSource operationalDataSource) {

        DataSourceKey key = operationalDataSource.key();

        String expectedSecretRef = secretRefFactory.forMapping(key.projectCode(),
                                                               key.environment()
                                                                       .name(),
                                                               key.dataSourceCode());

        if (!expectedSecretRef.equals(operationalDataSource.secretRef())) {

            throw new BadRequestException("INVALID_TARGET_SECRET_REFERENCE",
                                          "Invalid operational datasource credential reference");
        }
    }
}
