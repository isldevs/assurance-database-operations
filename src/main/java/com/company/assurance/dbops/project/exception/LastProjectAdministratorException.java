package com.company.assurance.dbops.project.exception;

public class LastProjectAdministratorException extends RuntimeException {

    public LastProjectAdministratorException() {
        super("At least one enabled project administrator is required");
    }
}
