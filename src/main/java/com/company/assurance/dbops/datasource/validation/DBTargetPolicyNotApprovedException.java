package com.company.assurance.dbops.datasource.validation;

public final class DBTargetPolicyNotApprovedException extends RuntimeException {

    public DBTargetPolicyNotApprovedException() {
        super("Data source target policy mismatches with this JDBC URL");
    }
}
