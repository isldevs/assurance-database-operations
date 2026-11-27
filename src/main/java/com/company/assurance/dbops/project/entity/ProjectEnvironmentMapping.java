package com.company.assurance.dbops.project.entity;

import java.time.Instant;

import com.company.assurance.dbops.environment.Environment;

public record ProjectEnvironmentMapping(String id,
                                        String projectId,
                                        Environment environment,
                                        boolean enabled,
                                        Instant createdAt) {
}
