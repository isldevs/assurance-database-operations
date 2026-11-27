package com.company.assurance.dbops.project.data.response;

import java.time.Instant;

import com.company.assurance.dbops.project.authorization.ProjectRole;

public record ProjectMemberResponse(String memberId,
                                    String projectId,
                                    String userId,
                                    ProjectRole role,
                                    boolean enabled,
                                    String createdBy,
                                    Instant createdAt) {
}
