package com.company.assurance.dbops.catalog.data.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import com.company.assurance.dbops.catalog.entity.ActivityRiskClass;

public record MainActivityRequest(@NotBlank @Pattern(regexp = "[A-Za-z][A-Za-z0-9_]{0,63}") String code,
                                  @NotBlank @Size(max = 128) String name,
                                  @Size(max = 500) String description,
                                  @NotNull ActivityRiskClass riskClass,
                                  @NotNull Boolean enabled) {
}
