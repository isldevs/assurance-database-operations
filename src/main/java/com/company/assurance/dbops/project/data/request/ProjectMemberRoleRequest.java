package com.company.assurance.dbops.project.data.request;

import jakarta.validation.constraints.NotNull;

import com.company.assurance.dbops.project.authorization.ProjectRole;

public record ProjectMemberRoleRequest(@NotNull ProjectRole role) {
}
