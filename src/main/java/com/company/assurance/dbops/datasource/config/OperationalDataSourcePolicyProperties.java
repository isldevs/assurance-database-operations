package com.company.assurance.dbops.datasource.config;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.jspecify.annotations.NonNull;
import org.springframework.boot.context.properties.ConfigurationProperties;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;
import com.company.assurance.dbops.environment.Environment;

@ConfigurationProperties(prefix = "db-target-policy")
public record OperationalDataSourcePolicyProperties(@Valid List<AllowedOperationalDataSource> approvedTargets) {

    public OperationalDataSourcePolicyProperties {
        approvedTargets = approvedTargets == null
                ? List.of()
                : List.copyOf(approvedTargets);
    }

    public record AllowedOperationalDataSource(@NotBlank String projectCode,
                                               @NotNull Environment environment,
                                               @NotBlank String dataSourceCode,
                                               @NotNull DatabaseEngine engine,
                                               @NotBlank String jdbcUrl,
                                               boolean nonProductionConfirmed) {

        public DataSourceKey key() {
            return new DataSourceKey(projectCode,
                                     environment,
                                     dataSourceCode);
        }

        @Override
        @NonNull public String toString() {
            // Keep internal connection details out of logs.
            return "AllowedOperationalDataSource[key=" + key() + ", engine=" + engine + ", nonProductionConfirmed=" + nonProductionConfirmed + "]";
        }
    }
}
