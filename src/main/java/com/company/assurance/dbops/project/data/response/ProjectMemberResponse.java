package com.company.assurance.dbops.project.data.response;

import com.company.assurance.dbops.project.authorization.ProjectRole;
import java.time.Instant;

public record ProjectMemberResponse(
        String memberId,
        String projectId,
        String userId,
        ProjectRole role,
        boolean enabled,
        String createdBy,
        Instant createdAt) {}
