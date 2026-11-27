package com.company.assurance.dbops.project.service;

import java.util.List;

import com.company.assurance.dbops.project.data.request.ProjectMemberRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberRoleRequest;
import com.company.assurance.dbops.project.data.request.ProjectMemberStatusRequest;
import com.company.assurance.dbops.project.data.response.ProjectMemberResponse;

public interface ProjectMemberService {
    List<ProjectMemberResponse> listMembers(String projectId);

    ProjectMemberResponse addMember(String projectId,
                                    ProjectMemberRequest request);

    ProjectMemberResponse updateRole(String projectId,
                                     String memberId,
                                     ProjectMemberRoleRequest request);

    ProjectMemberResponse updateStatus(String projectId,
                                       String memberId,
                                       ProjectMemberStatusRequest request);
}
