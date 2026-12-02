package com.company.assurance.dbops.datasource.validation;

import java.util.Objects;

public final class OperationalDataSourceNotAllowedException extends RuntimeException {

    private final OperationalDataSourcePolicyRejectionReason reason;

    public OperationalDataSourceNotAllowedException() {
        this(OperationalDataSourcePolicyRejectionReason.UNSPECIFIED);
    }

    public OperationalDataSourceNotAllowedException(OperationalDataSourcePolicyRejectionReason reason) {
        super("Data source target policy mismatches with this JDBC URL");

        this.reason = Objects.requireNonNull(reason, "reason must not be null");
    }

    public OperationalDataSourcePolicyRejectionReason getReason() {
        return reason;
    }
}
