package com.company.assurance.dbops.catalog.data.response;

import java.time.Instant;

import com.company.assurance.dbops.catalog.entity.ActivityRiskClass;
import com.company.assurance.dbops.catalog.entity.MainActivity;

public record MainActivityResponse(String mainActivityId,
                                   String code,
                                   String name,
                                   String description,
                                   ActivityRiskClass riskClass,
                                   boolean enabled,
                                   Instant createdAt,
                                   Instant updatedAt) {

    public static MainActivityResponse from(MainActivity value) {
        return new MainActivityResponse(value.id(),
                                        value.code(),
                                        value.name(),
                                        value.description(),
                                        value.riskClass(),
                                        value.enabled(),
                                        value.createdAt(),
                                        value.updatedAt());
    }
}
