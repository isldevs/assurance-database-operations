package com.company.assurance.dbops.datasource.operational;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.environment.Environment;
import com.company.assurance.dbops.project.entity.ProjectStatus;

public record OperationalDataSource(String projectId,
                                    String projectCode,
                                    ProjectStatus projectStatus,
                                    String projectEnvironmentId,
                                    Environment environment,
                                    boolean environmentEnabled,
                                    boolean productionEnvironment,
                                    boolean projectEnvironmentEnabled,
                                    String projectDataSourceId,
                                    boolean projectDataSourceEnabled,
                                    String dataSourceId,
                                    String dataSourceCode,
                                    boolean dataSourceEnabled,
                                    DatabaseEngine engine,
                                    String schemaName,
                                    String jdbcUrl,
                                    String secretRef) {

    public DataSourceKey key() {

        return new DataSourceKey(projectCode,
                                 environment,
                                 dataSourceCode);
    }

    @Override
    public String toString() {

        return "OperationalDataSource[projectId=%s, projectDataSourceId=%s, environment=%s, engine=%s]".formatted(projectId,
                                                                                                                  projectDataSourceId,
                                                                                                                  environment,
                                                                                                                  engine);
    }
}
