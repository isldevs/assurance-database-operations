package com.company.assurance.dbops.project.data.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.company.assurance.dbops.project.authorization.ProjectRole;

public record ProjectMemberRequest(@NotBlank @Size(max = 128) String userId,
                                   @NotNull ProjectRole role) {
}
