package com.company.assurance.dbops.datasource.api.entity;

import java.time.Instant;

import com.company.assurance.dbops.datasource.engine.DatabaseEngine;

public record DataSource(String id,
                         String dataSourceCode,
                         String dataSourceName,
                         DatabaseEngine engine,
                         String description,
                         boolean enabled,
                         String createdBy,
                         Instant createdAt,
                         Instant updatedAt) {
}
