package com.company.assurance.dbops.project.data.response;

import java.time.Instant;
import java.util.List;

import com.company.assurance.dbops.project.entity.ProjectStatus;
import com.company.assurance.dbops.project.entity.PromotionMode;

public record ProjectDetailResponse(String projectId,
                                    String projectCode,
                                    String projectName,
                                    String ownerName,
                                    ProjectStatus status,
                                    PromotionMode promotionMode,
                                    String createdBy,
                                    List<ProjectEnvironmentResponse> environments,
                                    Instant createdAt,
                                    Instant updatedAt) {
}
