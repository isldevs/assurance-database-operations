package com.company.assurance.dbops.datasource.validation;

import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.config.DataSourceRegistrationProperties;
import com.company.assurance.dbops.datasource.config.DatabaseOperationsProperties;
import com.company.assurance.dbops.datasource.config.OperationalDataSourcePolicyProperties;
import com.company.assurance.dbops.datasource.config.OperationalDataSourcePolicyProperties.AllowedOperationalDataSource;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;

@Component
public final class OperationalDataSourcePolicyValidator {

    private final Map<DataSourceKey, AllowedOperationalDataSource> approvedTargets;

    public OperationalDataSourcePolicyValidator(OperationalDataSourcePolicyProperties policy,
                                                DatabaseOperationsProperties operations) {

        Map<DataSourceKey, AllowedOperationalDataSource> targets = new HashMap<>();

        for (AllowedOperationalDataSource target : policy.approvedTargets()) {

            if (!target.nonProductionConfirmed()) {
                throw new IllegalStateException("Target approval requires non-production confirmation");
            }

            AllowedOperationalDataSource existing = targets.putIfAbsent(target.key(), target);

            if (existing != null) {
                throw new IllegalStateException("Duplicate database target approval");
            }
        }

        approvedTargets = Map.copyOf(targets);

        // Reject unapproved enabled registrations during startup.
        operations.registrations()
                .stream()
                .filter(DataSourceRegistrationProperties::enabled)
                .forEach(this::requireAllowed);
    }

    public void requireAllowed(DataSourceRegistrationProperties registration) {

        requireAllowed(registration.key(), registration.engine(), registration.jdbcUrl());
    }

    public void requireAllowed(DataSourceKey key,
                               DatabaseEngine engine,
                               String jdbcUrl) {

        AllowedOperationalDataSource approved = approvedTargets.get(key);

        if (approved == null) {
            throw new OperationalDataSourceNotAllowedException(OperationalDataSourcePolicyRejectionReason.TARGET_NOT_REGISTERED);
        }

        if (approved.engine() != engine) {
            throw new OperationalDataSourceNotAllowedException(OperationalDataSourcePolicyRejectionReason.ENGINE_MISMATCH);
        }

        if (!approved.jdbcUrl()
                .equals(jdbcUrl)) {
            throw new OperationalDataSourceNotAllowedException(OperationalDataSourcePolicyRejectionReason.JDBC_URL_MISMATCH);
        }
    }
}
