package com.company.assurance.dbops.project.data.request;

import com.company.assurance.dbops.project.authorization.ProjectRole;
import jakarta.validation.constraints.NotNull;

public record ProjectMemberRoleRequest(@NotNull ProjectRole role) {}
