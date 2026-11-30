package com.company.assurance.dbops.project.exception;

public class ProjectDataSourceDisableException extends RuntimeException {
    public ProjectDataSourceDisableException() {
        super("Data source is disabled");
    }
}
