package com.company.assurance.dbops.project.exception;

public final class ProjectMemberAlreadyExistsException extends RuntimeException {

    public ProjectMemberAlreadyExistsException() {
        super("Project membership already exists");
    }
}
