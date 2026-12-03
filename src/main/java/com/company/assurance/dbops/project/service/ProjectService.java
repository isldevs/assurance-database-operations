package com.company.assurance.dbops.project.service;

import java.util.List;

import org.springframework.security.access.prepost.PreAuthorize;

import com.company.assurance.dbops.project.data.request.CreateProjectRequest;
import com.company.assurance.dbops.project.data.request.MapDataSourceRequest;
import com.company.assurance.dbops.project.data.request.MapEnvironmentRequest;
import com.company.assurance.dbops.project.data.response.ProjectDataSourceConnectionResponse;
import com.company.assurance.dbops.project.data.response.ProjectDataSourceResponse;
import com.company.assurance.dbops.project.data.response.ProjectDetailResponse;
import com.company.assurance.dbops.project.data.response.ProjectEnvironmentResponse;
import com.company.assurance.dbops.project.data.response.ProjectSummaryResponse;

@PreAuthorize("isAuthenticated()")
public interface ProjectService {

    @PreAuthorize("hasAuthority('PROJECT_CREATE')")
    ProjectSummaryResponse createProject(CreateProjectRequest request);

    List<ProjectSummaryResponse> listProjects();

    ProjectDetailResponse getProject(String projectId);

    ProjectEnvironmentResponse mapEnvironment(String projectId,
                                              MapEnvironmentRequest request);

    ProjectDataSourceResponse mapDataSource(String projectId,
                                            MapDataSourceRequest request);

    ProjectDataSourceConnectionResponse testDataSourceConnection(String projectId,
                                                                 String projectDataSourceId);
}
