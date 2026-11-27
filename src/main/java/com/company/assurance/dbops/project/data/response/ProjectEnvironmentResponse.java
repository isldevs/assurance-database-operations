package com.company.assurance.dbops.project.data.response;

import java.util.List;

import com.company.assurance.dbops.environment.Environment;

public record ProjectEnvironmentResponse(Environment environment,
                                         boolean enabled,
                                         List<ProjectDataSourceResponse> dataSources) {
}
