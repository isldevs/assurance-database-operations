package com.company.assurance.dbops.project.data.request;

import jakarta.validation.constraints.NotNull;

import com.company.assurance.dbops.environment.Environment;

public record MapEnvironmentRequest(@NotNull Environment environment,
                                    Boolean enabled) {
    public boolean enabledOrDefault() {
        return enabled == null || enabled;
    }
}
