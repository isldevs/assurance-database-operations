package com.company.assurance.dbops.catalog.entity;

import java.time.Instant;

public record MainActivity(String id,
                           String code,
                           String name,
                           String description,
                           ActivityRiskClass riskClass,
                           boolean enabled,
                           Instant createdAt,
                           Instant updatedAt) {
}
