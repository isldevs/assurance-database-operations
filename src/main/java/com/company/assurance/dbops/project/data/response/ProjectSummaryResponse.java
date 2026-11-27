package com.company.assurance.dbops.project.data.response;

import java.time.Instant;

import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.entity.PromotionMode;

public record ProjectSummaryResponse(String projectId,
                                     String projectCode,
                                     String projectName,
                                     String ownerName,
                                     ProjectStatus status,
                                     PromotionMode promotionMode,
                                     String createdBy,
                                     Instant createdAt,
                                     Instant updatedAt) {
}
