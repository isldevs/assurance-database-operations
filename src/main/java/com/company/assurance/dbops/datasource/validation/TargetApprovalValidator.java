package com.company.assurance.dbops.datasource.validation;

import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.company.assurance.dbops.datasource.DataSourceKey;
import com.company.assurance.dbops.datasource.config.DataSourceRegistrationProperties;
import com.company.assurance.dbops.datasource.config.DatabaseOperationsProperties;
import com.company.assurance.dbops.datasource.config.TargetApprovalProperties;
import com.company.assurance.dbops.datasource.config.TargetApprovalProperties.ApprovedTarget;
import com.company.assurance.dbops.datasource.engine.DatabaseEngine;

@Component
public final class TargetApprovalValidator {

    private final Map<DataSourceKey, ApprovedTarget> approvedTargets;

    public TargetApprovalValidator(TargetApprovalProperties policy,
                                   DatabaseOperationsProperties operations) {

        Map<DataSourceKey, ApprovedTarget> targets = new HashMap<>();

        for (ApprovedTarget target : policy.approvedTargets()) {

            if (!target.nonProductionConfirmed()) {
                throw new IllegalStateException("Target approval requires non-production confirmation");
            }

            ApprovedTarget existing = targets.putIfAbsent(target.key(), target);

            if (existing != null) {
                throw new IllegalStateException("Duplicate database target approval");
            }
        }

        approvedTargets = Map.copyOf(targets);

        // Reject unapproved enabled registrations during startup.
        operations.registrations()
                .stream()
                .filter(DataSourceRegistrationProperties::enabled)
                .forEach(this::assertApproved);
    }

    public void assertApproved(DataSourceRegistrationProperties registration) {

        assertApproved(registration.key(), registration.engine(), registration.jdbcUrl());
    }

    public void assertApproved(DataSourceKey key,
                               DatabaseEngine engine,
                               String jdbcUrl) {

        ApprovedTarget approved = approvedTargets.get(key);

        if (approved == null) {
            throw new DBTargetPolicyNotApprovedException(TargetApprovalRejectionReason.TARGET_NOT_REGISTERED);
        }

        if (approved.engine() != engine) {
            throw new DBTargetPolicyNotApprovedException(TargetApprovalRejectionReason.ENGINE_MISMATCH);
        }

        if (!approved.jdbcUrl()
                .equals(jdbcUrl)) {
            throw new DBTargetPolicyNotApprovedException(TargetApprovalRejectionReason.JDBC_URL_MISMATCH);
        }
    }
}
