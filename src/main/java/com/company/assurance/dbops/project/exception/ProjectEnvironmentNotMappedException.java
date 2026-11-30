package com.company.assurance.dbops.project.exception;

public final class ProjectEnvironmentNotMappedException extends RuntimeException {

    public ProjectEnvironmentNotMappedException(String environment) {
        super("Environment %s is not mapped to this project".formatted(environment));
    }
}
