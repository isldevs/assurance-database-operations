package com.company.assurance.dbops.datasource.validation;

import java.util.Objects;

public final class DBTargetPolicyNotApprovedException extends RuntimeException {

    private final TargetApprovalRejectionReason reason;

    public DBTargetPolicyNotApprovedException() {
        this(TargetApprovalRejectionReason.UNSPECIFIED);
    }

    public DBTargetPolicyNotApprovedException(TargetApprovalRejectionReason reason) {
        super("Data source target policy mismatches with this JDBC URL");

        this.reason = Objects.requireNonNull(reason, "reason must not be null");
    }

    public TargetApprovalRejectionReason getReason() {
        return reason;
    }
}
