package com.company.assurance.dbops.datasource.config;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration for optional static operational datasource pools.
 *
 * <p>An empty registration list is valid. Metadata-driven operational connections are managed
 * independently of static registrations.
 *
 * <p>The connection budget applies to enabled static pools per application instance.
 */
@Validated
@ConfigurationProperties(prefix = "db-operations")
public record DatabaseOperationsProperties(@DefaultValue("24") @Min(1) @Max(100) int maximumTotalConnections,
                                           @Valid List<DataSourceRegistrationProperties> registrations) {

    public DatabaseOperationsProperties {

        registrations = registrations == null
                ? List.of()
                : List.copyOf(registrations);
    }

    @AssertTrue(message = "Duplicate project/environment/datasource registration") public boolean isRegistrationKeysUnique() {

        return registrations.stream()
                .collect(Collectors.groupingBy(registration -> List.of(normalize(registration.projectCode()),
                                                                       registration.environment() == null
                                                                               ? ""
                                                                               : registration.environment()
                                                                                       .name(),
                                                                       normalize(registration.dataSourceCode())), Collectors.counting()))
                .values()
                .stream()
                .noneMatch(count -> count > 1);
    }

    @AssertTrue(message = "Enabled pools exceed maximum-total-connections") public boolean isConnectionBudgetValid() {

        long totalConnections = registrations.stream()
                .filter(DataSourceRegistrationProperties::enabled)
                .filter(registration -> registration.pool() != null)
                .mapToLong(registration -> registration.pool()
                        .maximumPoolSize())
                .sum();

        return totalConnections <= maximumTotalConnections;
    }

    private static String normalize(String value) {

        return value == null
                ? ""
                : value.strip()
                        .toUpperCase(Locale.ROOT);
    }
}
