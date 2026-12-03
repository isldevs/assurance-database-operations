package com.company.assurance.dbops.catalog.data.response;

import java.time.Instant;

import com.company.assurance.dbops.catalog.entity.ActivityRiskClass;
import com.company.assurance.dbops.catalog.entity.SubActivity;

public record SubActivityResponse(String subActivityId,
                                  String mainActivityId,
                                  String code,
                                  String name,
                                  String description,
                                  ActivityRiskClass riskClass,
                                  boolean enabled,
                                  Instant createdAt,
                                  Instant updatedAt) {

    public static SubActivityResponse from(SubActivity value) {
        return new SubActivityResponse(value.id(),
                                       value.mainActivityId(),
                                       value.code(),
                                       value.name(),
                                       value.description(),
                                       value.riskClass(),
                                       value.enabled(),
                                       value.createdAt(),
                                       value.updatedAt());
    }
}
