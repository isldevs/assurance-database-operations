package com.company.assurance.dbops.project.data.request;

import jakarta.validation.constraints.NotNull;

public record ProjectMemberStatusRequest(@NotNull Boolean enabled) {
}
